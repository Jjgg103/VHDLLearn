package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/** {@code ufbr boards [list|show <id>|check [<id>|<archivo.yaml>...]]}. */
final class BoardsCommand {

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Optional<String>, BoardRepository> repoFactory;

    BoardsCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> repoFactory) {
        this.out = out;
        this.err = err;
        this.repoFactory = repoFactory;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("boards-dir"), Set.of("verbose", "v"));
        BoardRepository repo = repoFactory.apply(a.option("boards-dir"));
        List<String> pos = a.positional;
        String sub = pos.isEmpty() ? "list" : pos.getFirst();
        List<String> rest = pos.isEmpty() ? List.of() : pos.subList(1, pos.size());
        boolean verbose = a.flag("verbose") || a.flag("v");
        return switch (sub) {
            case "list" -> {
                if (!rest.isEmpty()) {
                    throw new Args.UsageException("'boards list' no admite argumentos");
                }
                yield list(repo);
            }
            case "show" -> {
                if (rest.size() != 1) {
                    throw new Args.UsageException("uso: ufbr boards show <id>");
                }
                yield show(repo, rest.getFirst());
            }
            case "check" -> check(repo, rest, verbose);
            default -> throw new Args.UsageException("subcomando desconocido 'boards " + sub
                    + "' (usa list, show o check)");
        };
    }

    private int list(BoardRepository repo) {
        List<BoardRepository.Entry> all = repo.all();
        out.println("Base de tarjetas: " + repo.label());
        if (all.isEmpty()) {
            out.println("  (vacía)");
            return UfbrCli.EXIT_OK;
        }
        out.printf("  %-12s %-14s %-12s %-18s %s%n", "ID", "TARJETA", "FABRICANTE", "PART", "PINES CONFIABLES");
        for (BoardRepository.Entry e : all) {
            if (!e.result().ok()) {
                out.printf("  %-12s ✘ no válida: %d error(es); usa 'ufbr boards check %s'%n",
                        e.id(), e.result().errors().size(), e.id());
                continue;
            }
            Board b = e.result().board().orElseThrow();
            long total = b.allPins().count();
            long trusted = b.allPins().filter(PinSpec::trusted).count();
            out.printf("  %-12s %-14s %-12s %-18s %d/%d%n", b.id(), value(b.board().name()),
                    value(b.board().manufacturer()), value(b.fpga().part()), trusted, total);
        }
        return UfbrCli.EXIT_OK;
    }

    private int show(BoardRepository repo, String id) {
        Optional<BoardRepository.Entry> e = repo.find(id);
        if (e.isEmpty()) {
            err.println("ufbr: no existe la tarjeta '" + id + "'. Disponibles: " + String.join(", ", repo.ids()));
            return UfbrCli.EXIT_FAILURE;
        }
        if (e.get().result().board().isEmpty()) {
            printProblems(e.get().result().problems(), false);
            return UfbrCli.EXIT_FAILURE;
        }
        Board b = e.get().result().board().get();
        out.println(value(b.board().name()) + " (" + b.id() + ")");
        fact("Fabricante", b.board().manufacturer());
        fact("Revisión", b.board().revision());
        fact("FPGA", b.fpga().part());
        fact("  fabricante", b.fpga().vendor());
        fact("  familia", b.fpga().family());
        fact("  dispositivo", b.fpga().device());
        fact("  encapsulado", b.fpga().pkg());
        fact("  velocidad", b.fpga().speedGrade());
        out.println();
        out.println("Relojes:");
        for (Clock c : b.clocks()) {
            out.printf("  %-12s %-8s %-10s %s  [%s]%n", c.id(), c.pin().pin(), c.pin().ioStandard(),
                    c.frequencyHz().known() ? mhz(c.frequencyHz().value()) : "frecuencia ?",
                    c.frequencyHz().confidence().yaml());
        }
        out.println();
        out.println("Recursos:");
        out.printf("  %-16s %-14s %-8s %-6s %-11s %s%n", "ID", "CLASE", "DIR", "ANCHO", "ACTIVO", "PINES");
        for (Resource r : b.resources()) {
            out.printf("  %-16s %-14s %-8s %-6d %-11s %s%n", r.id(), r.kind().yaml(),
                    r.direction().known() ? r.direction().value().yaml() : "?", r.width(),
                    r.activeLevel().known() ? r.activeLevel().value().yaml() : "?", pins(r));
        }
        Map<Confidence, Long> byConf = b.allPins().collect(Collectors.groupingBy(
                p -> p.confidence(), () -> new TreeMap<>(), Collectors.counting()));
        out.println();
        out.println("Confianza de los pines: " + byConf.entrySet().stream()
                .map(x -> x.getKey().yaml() + " " + x.getValue()).collect(Collectors.joining(", ")));
        return UfbrCli.EXIT_OK;
    }

    private int check(BoardRepository repo, List<String> targets, boolean verbose) {
        List<BoardRepository.Entry> entries = new ArrayList<>();
        if (targets.isEmpty()) {
            entries.addAll(repo.all());
        }
        for (String t : targets) {
            Path p = Path.of(t);
            if (t.endsWith(".yaml") && Files.isRegularFile(p)) {
                String name = p.getFileName().toString();
                entries.add(repo.load(p, name.substring(0, name.length() - ".yaml".length())));
            } else {
                Optional<BoardRepository.Entry> e = repo.find(t);
                if (e.isEmpty()) {
                    err.println("ufbr: no existe la tarjeta ni el archivo '" + t + "'");
                    return UfbrCli.EXIT_FAILURE;
                }
                entries.add(e.get());
            }
        }
        int failed = 0;
        for (BoardRepository.Entry e : entries) {
            List<Problem> ps = e.result().problems();
            long errors = ps.stream().filter(Problem::isError).count();
            long warnings = ps.stream().filter(p -> p.severity() == Problem.Severity.WARNING).count();
            boolean ok = e.result().ok();
            out.printf("%s %s: %d error(es), %d aviso(s)%n", ok ? "✔" : "✘", e.origin(), errors, warnings);
            printProblems(ps, verbose);
            if (!ok) {
                failed++;
            }
        }
        return failed == 0 ? UfbrCli.EXIT_OK : UfbrCli.EXIT_FAILURE;
    }

    private void printProblems(List<Problem> ps, boolean verbose) {
        ps.stream().filter(p -> verbose || p.severity() != Problem.Severity.NOTE)
                .forEach(p -> out.println("    " + p));
        long notes = ps.stream().filter(p -> p.severity() == Problem.Severity.NOTE).count();
        if (!verbose && notes > 0) {
            out.println("    (" + notes + " nota(s); usa --verbose para verlas)");
        }
    }

    private void fact(String label, Fact<?> f) {
        out.printf("  %-14s %-20s [%s%s]%n", label, f.known() ? f.value() : "?", f.confidence().yaml(),
                f.source() != null ? " · " + f.source() : "");
    }

    private static String value(Fact<?> f) {
        return f.known() ? String.valueOf(f.value()) : "?";
    }

    private static String mhz(long hz) {
        double m = hz / 1e6;
        return (m == Math.rint(m) ? String.valueOf((long) m) : String.valueOf(m)) + " MHz";
    }

    private static String pins(Resource r) {
        String s = r.pins().stream().map(p -> (p.pin() != null ? p.pin() : "?")
                        + (p.signal() != null ? "(" + p.signal() + ")" : ""))
                .collect(Collectors.joining(" "));
        return s.length() > 60 ? s.substring(0, 57) + "..." : s;
    }
}
