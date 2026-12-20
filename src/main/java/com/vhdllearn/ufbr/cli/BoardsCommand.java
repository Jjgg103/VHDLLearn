package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.BoardStore;
import com.vhdllearn.ufbr.store.LitexCatalog;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.io.IOException;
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

/**
 * {@code ufbr boards [list|show|check|search|install|remove|keep|unkeep|prune|update]}.
 */
final class BoardsCommand {

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Optional<String>, BoardRepository> repoFactory;
    private final Function<Boolean, BoardService> services;

    BoardsCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> repoFactory,
                  Function<Boolean, BoardService> services) {
        this.out = out;
        this.err = err;
        this.repoFactory = repoFactory;
        this.services = services;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("boards-dir"), Set.of("verbose", "v", "offline"));
        BoardRepository repo = repoFactory.apply(a.option("boards-dir"));
        boolean offline = a.flag("offline");
        List<String> pos = a.positional;
        String sub = pos.isEmpty() ? "list" : pos.getFirst();
        List<String> rest = pos.isEmpty() ? List.of() : pos.subList(1, pos.size());
        boolean verbose = a.flag("verbose") || a.flag("v");
        return switch (sub) {
            case "list" -> {
                if (!rest.isEmpty()) {
                    throw new Args.UsageException("'boards list' no admite argumentos");
                }
                yield list(repo, services.apply(true));
            }
            case "show" -> {
                if (rest.size() != 1) {
                    throw new Args.UsageException("uso: ufbr boards show <id>");
                }
                yield show(repo, rest.getFirst());
            }
            case "check" -> check(repo, rest, verbose);
            case "search" -> {
                if (rest.isEmpty()) {
                    throw new Args.UsageException("uso: ufbr boards search <texto> (nombre, fabricante o chip)");
                }
                yield search(services.apply(offline), String.join(" ", rest));
            }
            case "install" -> {
                if (rest.isEmpty()) {
                    throw new Args.UsageException("uso: ufbr boards install <id>... (ufbr boards search los muestra)");
                }
                yield install(services.apply(offline), rest);
            }
            case "remove", "uninstall" -> {
                if (rest.isEmpty()) {
                    throw new Args.UsageException("uso: ufbr boards remove <id>...");
                }
                yield remove(services.apply(true), rest);
            }
            case "keep", "unkeep" -> {
                if (rest.isEmpty()) {
                    throw new Args.UsageException("uso: ufbr boards " + sub + " <id>...");
                }
                yield keep(services.apply(true), rest, sub.equals("keep"));
            }
            case "prune" -> {
                if (!rest.isEmpty()) {
                    throw new Args.UsageException("'boards prune' no admite argumentos");
                }
                yield prune(services.apply(true));
            }
            case "update" -> {
                if (!rest.isEmpty()) {
                    throw new Args.UsageException("'boards update' no admite argumentos");
                }
                yield update(services.apply(offline));
            }
            default -> throw new Args.UsageException("subcomando desconocido 'boards " + sub
                    + "' (usa list, show, check, search, install, remove, keep, unkeep, prune o update)");
        };
    }

    // ------------------------------------------------------------------ instaladas y catálogo

    private int search(BoardService svc, String query) {
        LitexCatalog c;
        try {
            c = catalog(svc);
        } catch (IOException ex) {
            err.println("ufbr: no se pudo obtener el catálogo: " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        List<LitexCatalog.Entry> found = c.search(query);
        if (found.isEmpty()) {
            out.println("Ninguna tarjeta del catálogo coincide con '" + query + "'.");
            return UfbrCli.EXIT_FAILURE;
        }
        int w = Math.max(4, found.stream().mapToInt(e -> e.id().length()).max().orElse(4));
        out.printf("  %-" + w + "s  %-22s %-11s %s%n", "ID", "PART", "ESTADO", "RECURSOS");
        for (LitexCatalog.Entry e : found) {
            String state = !e.installable() ? "no import." : svc.store().isInstalled(e.id()) ? "instalada" : "";
            out.printf("  %-" + w + "s  %-22s %-11s %s%n", e.id(), e.part(), state, e.summary());
        }
        out.println();
        out.println(found.size() + " tarjeta(s). Instala una con: ufbr boards install <id>");
        return UfbrCli.EXIT_OK;
    }

    private LitexCatalog catalog(BoardService svc) throws IOException {
        if (svc.catalog().isEmpty()) {
            out.println("Descargando el catálogo de " + LitexCatalog.REPOSITORY + " (≈1,3 MB, una sola vez)...");
        }
        return svc.catalogOrDownload();
    }

    private int install(BoardService svc, List<String> ids) {
        int failed = 0;
        for (String id : ids) {
            try {
                catalog(svc);
                BoardStore.Installed i = svc.install(id, true);
                out.println("✔ " + id + " instalada (LiteX-boards " + i.commit().substring(0, 7) + "); se mantiene.");
            } catch (IOException ex) {
                err.println("ufbr: " + id + ": " + ex.getMessage());
                failed++;
            }
        }
        return failed == 0 ? UfbrCli.EXIT_OK : UfbrCli.EXIT_FAILURE;
    }

    private int remove(BoardService svc, List<String> ids) {
        int failed = 0;
        for (String id : ids) {
            try {
                boolean rem = svc.remembered().contains(id);
                if (svc.store().remove(id)) {
                    // si UFBR incluye una tarjeta con ese id, es la que se usará a partir de ahora
                    boolean bundled = BoardRepository.bundled().find(id).isPresent();
                    out.println("✔ " + id + " desinstalada." + (bundled ? " Se usará la incluida en UFBR."
                            : rem ? " Estaba recordada para un adaptador: se volverá a descargar la próxima vez"
                                    + " que se use." : ""));
                } else {
                    err.println("ufbr: '" + id + "' no es una tarjeta descargada (las incluidas en UFBR no se desinstalan).");
                    failed++;
                }
            } catch (IOException ex) {
                err.println("ufbr: " + id + ": " + ex.getMessage());
                failed++;
            }
        }
        return failed == 0 ? UfbrCli.EXIT_OK : UfbrCli.EXIT_FAILURE;
    }

    private int keep(BoardService svc, List<String> ids, boolean keep) {
        int failed = 0;
        for (String id : ids) {
            try {
                svc.store().setKeep(id, keep);
                out.println("✔ " + id + (keep ? " se mantiene." : " se borrará cuando se use otra tarjeta."));
            } catch (IOException ex) {
                err.println("ufbr: " + ex.getMessage());
                failed++;
            }
        }
        return failed == 0 ? UfbrCli.EXIT_OK : UfbrCli.EXIT_FAILURE;
    }

    private int prune(BoardService svc) {
        try {
            List<String> removed = svc.prune();
            out.println(removed.isEmpty()
                    ? "No hay tarjetas que borrar: todas las instaladas se mantienen o están recordadas."
                    : "Desinstaladas: " + String.join(", ", removed));
            return UfbrCli.EXIT_OK;
        } catch (IOException ex) {
            err.println("ufbr: " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
    }

    private int update(BoardService svc) {
        try {
            out.println("Descargando el catálogo de " + LitexCatalog.REPOSITORY + "...");
            LitexCatalog c = svc.refreshCatalog();
            out.println("✔ Catálogo actualizado: " + c.installableCount() + " tarjetas instalables de "
                    + c.boards().size() + " (commit " + c.commit().substring(0, 7) + ").");
            return UfbrCli.EXIT_OK;
        } catch (IOException ex) {
            err.println("ufbr: " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
    }

    private int list(BoardRepository repo, BoardService svc) {
        List<BoardRepository.Entry> all = repo.all();
        out.println("Base de tarjetas: " + repo.label());
        if (all.isEmpty()) {
            out.println("  (vacía)");
        } else {
            int w = Math.max(4, all.stream().mapToInt(e -> e.id().length()).max().orElse(4));
            int nw = Math.max(7, all.stream().map(e -> e.result().board().map(b -> value(b.board().name())).orElse(""))
                    .mapToInt(String::length).max().orElse(7));
            String fmt = "  %-" + w + "s  %-" + nw + "s  %-12s %-18s %-9s %s%n";
            out.printf(fmt, "ID", "TARJETA", "FABRICANTE", "PART", "PINES", "ORIGEN");
            for (BoardRepository.Entry e : all) {
                String origin = origin(repo, svc, e.id());
                if (!e.result().ok()) {
                    out.printf("  %-" + w + "s  ✘ no válida: %d error(es); usa 'ufbr boards check %s'%n",
                            e.id(), e.result().errors().size(), e.id());
                    continue;
                }
                Board b = e.result().board().orElseThrow();
                long total = b.allPins().count();
                long trusted = b.allPins().filter(PinSpec::trusted).count();
                out.printf(fmt, b.id(), value(b.board().name()), value(b.board().manufacturer()), value(b.fpga().part()),
                        trusted + "/" + total, origin);
            }
        }
        if (repo.label().contains(svc.store().boardsDir().toString())) {
            out.println();
            out.println("Descargadas: " + svc.store().list().size() + " (" + (svc.store().diskBytes() + 1023) / 1024
                    + " KB). " + svc.catalog().map(c -> "Catálogo: " + c.installableCount() + " tarjetas de "
                    + LitexCatalog.REPOSITORY + " (" + c.fetched() + ").")
                    .orElse("Catálogo: sin descargar (ufbr boards search lo descarga)."));
        }
        return UfbrCli.EXIT_OK;
    }

    private static String origin(BoardRepository repo, BoardService svc, String id) {
        if (!repo.isIn(id, svc.store().boardsDir())) {
            return repo.label().contains("jar") ? "incluida" : "";
        }
        boolean rem = svc.remembered().contains(id);
        String base = svc.store().get(id).map(i -> i.keep() ? "descargada, se mantiene" : "descargada")
                .orElse("descargada");
        return rem ? base + ", recordada" : base;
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
