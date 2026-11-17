package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.backend.BuildPlan;
import com.vhdllearn.ufbr.backend.BuildRunner;
import com.vhdllearn.ufbr.backend.ChipSynth;
import com.vhdllearn.ufbr.backend.LogDiagnostics;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code ufbr synth <top.vhd> --part <chip> [-o <dir>] [--dry-run] [--no-ghdl]}:
 * síntesis para un chip, sin tarjeta. Es lo que se puede hacer cuando el
 * reconocimiento solo sabe el chip: comprobar que el diseño se sintetiza y
 * cuánto ocupa. Sin pines no hay bitstream.
 */
final class SynthCommand {

    static final String USAGE = "uso: ufbr synth <top.vhd> --part <chip> [-o <dir>] [--dry-run] [--no-ghdl]";

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Boolean, HdlAnalyzer> analyzers;
    private final Function<String, Optional<Path>> tools;

    SynthCommand(PrintStream out, PrintStream err, Function<Boolean, HdlAnalyzer> analyzers,
                 Function<String, Optional<Path>> tools) {
        this.out = out;
        this.err = err;
        this.analyzers = analyzers;
        this.tools = tools;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("part", "o", "out"), Set.of("dry-run", "no-ghdl"));
        if (a.positional.size() != 1) {
            throw new Args.UsageException(USAGE);
        }
        String part = a.option("part").map(String::strip).filter(s -> !s.isEmpty())
                .orElseThrow(() -> new Args.UsageException("falta --part <chip> (el que da ufbr detect, p. ej. xc7z020)"));
        if (!part.matches("[A-Za-z0-9._:/-]+")) {
            throw new Args.UsageException("chip no válido: '" + part + "'");
        }
        Path file = Path.of(a.positional.getFirst());
        String src;
        try {
            src = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            err.println("ufbr: no se pudo leer " + file + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        HdlAnalyzer.Analysis hdl = analyzers.apply(a.flag("no-ghdl")).analyze(src, file.toString());
        if (hdl.top().isEmpty() || hdl.problems().stream().anyMatch(Problem::isError)) {
            hdl.problems().forEach(err::println);
            err.println("✘ el diseño tiene errores o no tiene entidad superior (ufbr ports " + file + "); no se sintetiza");
            return UfbrCli.EXIT_FAILURE;
        }
        String entity = hdl.top().get().entity();
        Path outDir = a.option("o").or(() -> a.option("out")).map(Path::of)
                .orElseGet(() -> BuildCommand.defaultOutDir(file, "chip-" + part.toLowerCase(Locale.ROOT)
                        .replaceAll("[^a-z0-9._-]", "_"))).toAbsolutePath().normalize();
        BuildPlan plan = ChipSynth.plan(part, entity, file, src, outDir, tools);

        ChipSynth.Family f = ChipSynth.family(part);
        out.println("Chip:       " + part + " (" + f.label() + "), sin tarjeta");
        out.println("Entidad:    " + entity + " (" + file + ")");
        out.println("Directorio: " + outDir);
        BuildPlan.Step step = plan.steps().getFirst();
        out.println((a.flag("dry-run") ? "Se ejecutaría: " : "Paso: ") + BuildCommand.shell(step.env(), step.command()));
        if (a.flag("dry-run")) {
            out.println();
            out.println("──── synth.ys ────");
            out.print(plan.files().get(1).content());
        }
        plan.problems().forEach(err::println);
        if (!plan.ok()) {
            err.println("✘ no se puede sintetizar");
            return UfbrCli.EXIT_FAILURE;
        }
        if (a.flag("dry-run")) {
            err.println("✔ Plan listo (--dry-run: no se ha escrito ni ejecutado nada)");
            return UfbrCli.EXIT_OK;
        }
        BuildRunner.Result r;
        try {
            r = BuildRunner.run(plan, new BuildRunner.Listener() {
                @Override
                public void stepStarted(int index, int total, BuildPlan.Step s) {
                    out.print(s.name() + "... ");
                    out.flush();
                }

                @Override
                public void stepFinished(int index, int total, BuildPlan.Step s, BuildRunner.StepResult res) {
                    out.println((res.ok() ? "✔ " : "✘ ") + String.format(Locale.ROOT, "%.1f s", res.seconds())
                            .replace('.', ','));
                }
            });
        } catch (IOException ex) {
            err.println("ufbr: no se pudo escribir en " + outDir + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        if (!r.ok()) {
            Path log = outDir.resolve(step.log());
            List<Problem> found = r.failed() == null ? List.of()
                    : LogDiagnostics.read(log, r.failed().name(), plan.sourceCopies(), true);
            if (found.isEmpty()) {
                err.println("✘ " + r.message() + ". Últimas líneas de " + log + ":");
                BuildRunner.tail(log, 15).forEach(l -> err.println("  │ " + l));
            } else {
                found.forEach(err::println);
                err.println("✘ " + r.message() + " (log completo: " + log + ")");
            }
            return UfbrCli.EXIT_FAILURE;
        }
        Optional<ChipSynth.Cells> cells = ChipSynth.readStat(outDir.resolve(ChipSynth.STAT));
        out.println();
        if (cells.isPresent()) {
            out.println("Ocupación (celdas tras la síntesis, antes de colocar):");
            int w = cells.get().byType().stream().mapToInt(t -> t[0].length()).max().orElse(5);
            for (String[] t : cells.get().byType()) {
                out.printf("  %-" + w + "s  %s%n", t[0], t[1]);
            }
            out.printf("  %-" + w + "s  %d%n", "total", cells.get().total());
        } else {
            out.println("No se pudo leer la ocupación (" + outDir.resolve(ChipSynth.STAT) + ").");
        }
        out.println();
        err.println("✔ El diseño se sintetiza para " + part + ". Para un bitstream hace falta la tarjeta"
                + " (sus pines): ufbr boards search " + part);
        return UfbrCli.EXIT_OK;
    }
}
