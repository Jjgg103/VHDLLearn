package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.backend.Backend;
import com.vhdllearn.ufbr.backend.Backends;
import com.vhdllearn.ufbr.backend.BuildPlan;
import com.vhdllearn.ufbr.backend.BuildReport;
import com.vhdllearn.ufbr.backend.BuildRequest;
import com.vhdllearn.ufbr.backend.BuildRunner;
import com.vhdllearn.ufbr.backend.LogDiagnostics;
import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.store.BoardService;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * {@code ufbr build <top.vhd> --board <id> [--backend <id>] [-o <dir>] [--dry-run]
 * [--allow-unverified] [--no-ghdl] [--offline]}: genera las restricciones y los
 * scripts del backend y, salvo con {@code --dry-run}, ejecuta el flujo hasta el
 * bitstream.
 */
final class BuildCommand {

    static final String USAGE = "uso: ufbr build <top.vhd> --board <id> [--backend <id>] [-o <dir>] [--dry-run]"
            + " [--allow-unverified] [--allow-timing-fail] [--no-ghdl] [--program [--busdev <bus:dev>] [--cable <c>]]";

    private final PrintStream out;
    private final PrintStream err;
    private final DesignLoader loader;
    private final Backends backends;
    private final Programmer programmer;

    BuildCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
                 Function<Boolean, HdlAnalyzer> analyzers, Function<Boolean, BoardService> services,
                 Backends backends, Hardware hw) {
        this.out = out;
        this.err = err;
        this.loader = new DesignLoader(out, err, boards, analyzers, services);
        this.backends = backends;
        this.programmer = new Programmer(out, err, hw);
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("board", "b", "boards-dir", "backend", "o", "out", "busdev", "cable", "c"),
                Set.of("allow-unverified", "allow-timing-fail", "no-ghdl", "offline", "dry-run", "program"));
        if (!a.flag("program") && (a.option("busdev").isPresent() || a.option("cable").isPresent()
                || a.option("c").isPresent())) {
            throw new Args.UsageException("--busdev y --cable van con --program");
        }
        if (a.positional.size() != 1) {
            throw new Args.UsageException(USAGE);
        }
        String boardId = a.option("board").or(() -> a.option("b"))
                .orElseThrow(() -> new Args.UsageException("falta --board <id> (ufbr boards list)"));
        Optional<Backend> requested = Optional.empty();
        if (a.option("backend").isPresent()) {
            requested = backends.byId(a.option("backend").get());
            if (requested.isEmpty()) {
                throw new Args.UsageException("backend desconocido '" + a.option("backend").get() + "'; hay: "
                        + backends.all().stream().map(Backend::id).collect(Collectors.joining(", ")));
            }
        }
        boolean dryRun = a.flag("dry-run");

        Optional<DesignLoader.Loaded> loaded = loader.load(Path.of(a.positional.getFirst()), boardId,
                DesignLoader.Options.of(a));
        if (loaded.isEmpty()) {
            return UfbrCli.EXIT_FAILURE;
        }
        DesignLoader.Loaded d = loaded.get();
        if (d.mapping() == null || d.errors() > 0) {
            d.problems().forEach(err::println);
            err.println("✘ " + d.errors() + " error(es) en el diseño o en el mapeo (ufbr map " + d.file()
                    + " --board " + boardId + " da los detalles); no se compila");
            return UfbrCli.EXIT_FAILURE;
        }
        Board board = d.board();

        Backend backend;
        if (requested.isPresent()) {
            backend = requested.get();
            Optional<String> why = backend.unsupported(board);
            if (why.isPresent()) {
                err.println("ufbr: el backend " + backend.id() + " no sirve para " + board.id() + ": " + why.get());
                return UfbrCli.EXIT_FAILURE;
            }
        } else {
            Optional<Backend> chosen = backends.choose(board);
            if (chosen.isEmpty()) {
                err.println("ufbr: ningún backend sirve para " + board.id() + " (FPGA "
                        + Optional.ofNullable(board.fpga().part().value()).orElse("desconocida") + "):");
                for (Backend b : backends.all()) {
                    err.println("  " + b.id() + ": " + b.unsupported(board).orElse("?"));
                }
                return UfbrCli.EXIT_FAILURE;
            }
            backend = chosen.get();
        }

        Path outDir = a.option("o").or(() -> a.option("out")).map(Path::of)
                .orElseGet(() -> defaultOutDir(d.file(), board.id())).toAbsolutePath().normalize();
        BuildRequest request = new BuildRequest(board, d.top(), d.mapping(), d.file(), d.source(), outDir,
                a.flag("allow-unverified"));
        BuildPlan plan = backend.plan(request);

        printPlan(board, d, backend, plan, dryRun);
        d.problems().forEach(err::println);
        plan.problems().forEach(err::println);
        if (d.mapping().unverified()) {
            err.println("⚠ ATENCIÓN: el mapeo usa datos de la tarjeta no verificados (--allow-unverified). "
                    + "Compruébalos antes de programar.");
        }
        long errors = plan.problems().stream().filter(Problem::isError).count();
        if (errors > 0) {
            err.println("✘ " + errors + " error(es); " + (dryRun ? "la compilación no se podría hacer"
                    : "no se compila"));
            return UfbrCli.EXIT_FAILURE;
        }
        if (dryRun) {
            if (a.flag("program")) {
                out.println();
                out.println("Después se cargaría " + plan.bitstreamPath().getFileName() + " en la tarjeta"
                        + " (ufbr program ... --dry-run comprueba la conexión sin cargar).");
            }
            err.println("✔ Plan listo (--dry-run: no se ha escrito ni ejecutado nada)");
            return UfbrCli.EXIT_OK;
        }
        int built = execute(backend, request, plan, a.flag("allow-timing-fail"));
        if (built != UfbrCli.EXIT_OK || !a.flag("program")) {
            if (built != UfbrCli.EXIT_OK && a.flag("program")) {
                err.println("No se carga en la tarjeta: la compilación no terminó bien.");
            }
            return built;
        }
        out.println();
        return programmer.program(board, plan.bitstreamPath(), Programmer.Options.of(a));
    }

    /** {@code <carpeta del VHDL>/build/<tarjeta>}. */
    static Path defaultOutDir(Path source, String boardId) {
        Path parent = source.toAbsolutePath().getParent();
        return (parent == null ? Path.of(".") : parent).resolve("build").resolve(boardId);
    }

    private void printPlan(Board b, DesignLoader.Loaded d, Backend backend, BuildPlan plan, boolean dryRun) {
        String name = b.board().name().value() != null ? b.board().name().value() : b.id();
        out.println("Tarjeta:    " + name + " (" + b.id() + "), FPGA " + plan.part());
        out.println("Entidad:    " + d.top().entity() + " (" + d.file() + "), "
                + d.mapping().assignments().size() + " bit(s) asignados a pines");
        out.println("Backend:    " + backend.id() + " — " + backend.description());
        out.println("Directorio: " + plan.outDir());
        out.println();
        out.println(dryRun ? "Se escribirían:" : "Archivos:");
        int w = plan.files().stream().mapToInt(f -> f.path().length()).max().orElse(0);
        for (BuildPlan.GeneratedFile f : plan.files()) {
            out.printf("  %-" + w + "s  %s%n", f.path(), f.description());
        }
        out.println();
        out.println(dryRun ? "Se ejecutaría, en el directorio de compilación:" : "Pasos:");
        int i = 1;
        for (BuildPlan.Step s : plan.steps()) {
            out.println("  " + i++ + ". " + s.name() + "  → " + s.log());
            out.println("     " + shell(s.env(), s.command()));
        }
        out.println();
        out.println("Bitstream:  " + plan.bitstreamPath());
        if (dryRun) {
            for (BuildPlan.GeneratedFile f : plan.files()) {
                if (f.generated()) {
                    out.println();
                    out.println("──── " + f.path() + " ────");
                    out.print(f.content().endsWith("\n") ? f.content() : f.content() + "\n");
                }
            }
        }
    }

    private int execute(Backend backend, BuildRequest request, BuildPlan plan, boolean allowTimingFail) {
        out.println();
        BuildRunner.Result r;
        try {
            r = BuildRunner.run(plan, new BuildRunner.Listener() {
                @Override
                public void stepStarted(int index, int total, BuildPlan.Step step) {
                    out.print("[" + index + "/" + total + "] " + step.name() + "... ");
                    out.flush();
                }

                @Override
                public void stepFinished(int index, int total, BuildPlan.Step step, BuildRunner.StepResult res) {
                    out.println((res.ok() ? "✔ " : "✘ ") + seconds(res.seconds()));
                }
            });
        } catch (IOException ex) {
            err.println("ufbr: no se pudo escribir en " + plan.outDir() + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        if (!r.ok()) {
            if (r.failed() != null) {
                Path log = plan.outDir().resolve(r.failed().log());
                List<Problem> found = LogDiagnostics.read(log, r.failed().name(), plan.sourceCopies(), true);
                if (found.isEmpty()) {
                    err.println("✘ " + r.failed().name() + ": " + r.message() + ". Últimas líneas de " + log + ":");
                    BuildRunner.tail(log, 15).forEach(l -> err.println("  │ " + l));
                } else {
                    found.forEach(err::println);
                    err.println("✘ " + r.failed().name() + ": " + r.message() + " (log completo: " + log + ")");
                }
                backend.knownIssues(plan, r.failed()).forEach(err::println);
            } else {
                err.println("✘ " + r.message());
            }
            return UfbrCli.EXIT_FAILURE;
        }

        BuildReport report = backend.report(plan, request);
        List<Problem> problems = new ArrayList<>(report.problems());
        problems.addAll(timingProblems(report, request.mapping(), allowTimingFail));
        if (!report.available()) {
            problems.add(Problem.note(backend.id(), "este backend todavía no lee sus informes: no se han comprobado"
                    + " los tiempos ni la ocupación"));
        }
        printReport(report, request.mapping());
        problems.forEach(err::println);

        double total = r.results().stream().mapToDouble(BuildRunner.StepResult::seconds).sum();
        if (problems.stream().anyMatch(Problem::isError)) {
            err.println("✘ Bitstream generado en " + seconds(total) + ", pero NO cumple tiempos: puede fallar en"
                    + " la placa (--allow-timing-fail lo acepta): " + plan.bitstreamPath());
            return UfbrCli.EXIT_FAILURE;
        }
        err.println("✔ Bitstream listo en " + seconds(total) + ": " + plan.bitstreamPath());
        return UfbrCli.EXIT_OK;
    }

    private void printReport(BuildReport report, Mapping mapping) {
        if (!report.clocks().isEmpty()) {
            out.println();
            out.println("Tiempos (tras el rutado):");
            int w = report.clocks().stream().mapToInt(c -> clockLabel(c, mapping).length()).max().orElse(0);
            for (BuildReport.ClockTiming c : report.clocks()) {
                String what = c.constrained()
                        ? "necesita " + mhz(c.requiredMhz()) + ", llega a " + mhz(c.achievedMhz())
                        + (c.meets() ? "  ✔" : "  ✘")
                        : "sin restricción, llega a " + mhz(c.achievedMhz()) + "  ⚠";
                out.printf("  %-" + w + "s  %s%n", clockLabel(c, mapping), what);
            }
        }
        if (!report.usage().isEmpty()) {
            out.println();
            out.println("Ocupación:");
            int w = report.usage().stream().mapToInt(u -> u.label().length()).max().orElse(0);
            for (BuildReport.Usage u : report.usage()) {
                String n = u.available() > 0
                        ? u.used() + " de " + u.available() + String.format(Locale.ROOT, " (%.1f %%)", u.percent())
                        .replace('.', ',')
                        : String.valueOf(u.used());
                out.printf("  %-" + w + "s  %s%n", u.label(), n);
            }
        }
        out.println();
    }

    /** {@code sysclk (clk)} para un reloj de la tarjeta; la red tal cual para los demás. */
    private static String clockLabel(BuildReport.ClockTiming c, Mapping mapping) {
        if (c.port() == null) {
            return c.net();
        }
        return mapping.assignments().stream().filter(a -> a.bit().equals(c.port()) && a.clock() != null)
                .findFirst().map(a -> a.clock().id() + " (" + c.port() + ")").orElse(c.port());
    }

    /**
     * Un reloj de la tarjeta que no cumple es un error (o un aviso con
     * {@code --allow-timing-fail}); un reloj que sale de la lógica, un aviso que explica
     * por qué no conviene.
     */
    static List<Problem> timingProblems(BuildReport report, Mapping mapping, boolean allowTimingFail) {
        List<Problem> out = new ArrayList<>();
        for (BuildReport.ClockTiming c : report.clocks()) {
            if (c.constrained() && !c.meets()) {
                String msg = "el reloj " + clockLabel(c, mapping) + " no cumple tiempos: el diseño llega a "
                        + mhz(c.achievedMhz()) + " y el reloj va a " + mhz(c.requiredMhz())
                        + ". Hay demasiada lógica entre dos registros: divídela con registros intermedios"
                        + " (segmentación) o simplifícala";
                out.add(allowTimingFail ? Problem.warning(c.port(), msg + " (aceptado con --allow-timing-fail)")
                        : Problem.error(c.port(), msg));
            } else if (!c.constrained()) {
                out.add(Problem.warning(c.net(), "'" + c.net() + "' se usa como reloj pero no sale de un pin de reloj"
                        + " de la tarjeta (¿un contador o una señal de la lógica?). La herramienta no sabe su"
                        + " frecuencia ni comprueba su desfase con el resto del diseño. En una FPGA es mejor un solo"
                        + " reloj y una señal de habilitación: if rising_edge(clk) then if tic = '1' then ..."));
            }
        }
        return out;
    }

    private static String mhz(double v) {
        return String.format(Locale.ROOT, "%.1f MHz", v).replace('.', ',').replace(",0 MHz", " MHz");
    }

    private static String seconds(double s) {
        return String.format(Locale.ROOT, "%.1f s", s).replace('.', ',');
    }

    /** La orden lista para copiar en una terminal: comillas simples donde haga falta. */
    static String shell(java.util.Map<String, String> env, List<String> cmd) {
        String vars = env.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey())
                .map(e -> e.getKey() + "=" + quote(e.getValue()) + " ").collect(Collectors.joining());
        return vars + cmd.stream().map(BuildCommand::quote).collect(Collectors.joining(" "));
    }

    private static String quote(String s) {
        if (!s.isEmpty() && s.matches("[A-Za-z0-9_./=:,+@%-]+")) {
            return s;
        }
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
