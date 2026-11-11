package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.LitexCatalog;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Annotation;
import com.vhdllearn.ufbr.mapping.Mapper;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code ufbr map <top.vhd> --board <id> [--allow-unverified] [--no-ghdl]}:
 * muestra a qué pin de la tarjeta va cada bit de la entidad superior.
 */
final class MapCommand {

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Optional<String>, BoardRepository> boards;
    private final Function<Boolean, HdlAnalyzer> analyzers;
    private final Function<Boolean, BoardService> services;

    MapCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
               Function<Boolean, HdlAnalyzer> analyzers, Function<Boolean, BoardService> services) {
        this.out = out;
        this.err = err;
        this.boards = boards;
        this.analyzers = analyzers;
        this.services = services;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("board", "b", "boards-dir"), Set.of("allow-unverified", "no-ghdl", "offline"));
        if (a.positional.size() != 1) {
            throw new Args.UsageException(
                    "uso: ufbr map <top.vhd> --board <id> [--allow-unverified] [--no-ghdl]");
        }
        String boardId = a.option("board").or(() -> a.option("b"))
                .orElseThrow(() -> new Args.UsageException("falta --board <id> (ufbr boards list)"));
        Path file = Path.of(a.positional.getFirst());
        String src;
        try {
            src = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            err.println("ufbr: no se pudo leer " + file + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }

        BoardRepository repo = boards.apply(a.option("boards-dir"));
        Optional<BoardRepository.Entry> entry = repo.find(boardId);
        if (entry.isEmpty() && a.option("boards-dir").isEmpty()) {
            entry = fromCatalog(boardId, a.flag("offline"), repo);
        }
        if (entry.isEmpty()) {
            err.println("ufbr: no existe la tarjeta '" + boardId + "'. Disponibles: " + String.join(", ", repo.ids())
                    + " (ufbr boards search <texto> busca en el catálogo de internet)");
            return UfbrCli.EXIT_FAILURE;
        }
        if (a.option("boards-dir").isEmpty()) {
            try {
                List<String> removed = services.apply(true).use(boardId);
                if (!removed.isEmpty()) {
                    out.println("Desinstaladas las tarjetas descargadas que ya no se usan: " + String.join(", ", removed)
                            + " (ufbr boards keep <id> las conserva).");
                }
            } catch (IOException ex) {
                err.println("ufbr: aviso: no se pudo actualizar " + BoardService.dataDir() + ": " + ex.getMessage());
            }
        }
        if (entry.get().result().board().isEmpty() || !entry.get().result().ok()) {
            err.println("ufbr: la descripción de '" + boardId + "' tiene errores (ufbr boards check " + boardId + "):");
            entry.get().result().errors().forEach(p -> err.println("  " + p));
            return UfbrCli.EXIT_FAILURE;
        }
        Board board = entry.get().result().board().get();

        String loc = file.toString();
        HdlAnalyzer.Analysis hdl = analyzers.apply(a.flag("no-ghdl")).analyze(src, loc);
        List<Problem> problems = new ArrayList<>(hdl.problems());
        Annotation.Parsed ann = Annotation.parse(src, loc);
        problems.addAll(ann.problems());

        Mapping mapping = null;
        if (hdl.top().isPresent()) {
            mapping = Mapper.map(hdl.top().get(), board, ann.annotations(), loc,
                    new Mapper.Options(a.flag("allow-unverified")));
            problems.addAll(mapping.problems());
        }
        long errors = problems.stream().filter(Problem::isError).count();
        if (mapping != null && errors == 0) {
            print(board, hdl.top().get(), mapping, file);
        }

        for (Problem p : problems) {
            err.println(p);
        }
        if (mapping != null && mapping.unverified()) {
            err.println("⚠ ATENCIÓN: el mapeo usa datos de la tarjeta no verificados (--allow-unverified). "
                    + "Compruébalos antes de programar.");
        }
        if (errors == 0) {
            err.println("✔ " + mapping.assignments().size() + " bit(s) asignados a pines de " + board.id());
            return UfbrCli.EXIT_OK;
        }
        err.println("✘ " + errors + " error(es); no se puede generar el mapeo completo");
        return UfbrCli.EXIT_FAILURE;
    }

    private void print(Board b, TopLevel top, Mapping m, Path file) {
        String name = b.board().name().value() != null ? b.board().name().value() : b.id();
        out.println("Tarjeta: " + name + " (" + b.id() + "), FPGA " + Optional.ofNullable(b.fpga().part().value())
                .orElse("?"));
        out.println("Entidad: " + top.entity() + " (" + file + ")");
        out.println();
        if (m.assignments().isEmpty()) {
            out.println("Ningún bit asignado.");
            return;
        }
        int wb = Math.max(3, m.assignments().stream().mapToInt(x -> x.bit().length()).max().orElse(0));
        int wr = Math.max(7, m.assignments().stream().mapToInt(x -> x.resource().length()).max().orElse(0));
        String fmt = "  %-" + wb + "s  %-5s → %-" + wr + "s  %-5s %-9s %-10s %s%n";
        out.printf(fmt, "BIT", "DIR", "RECURSO", "PIN", "ESTÁNDAR", "CONFIANZA", "ORIGEN");
        for (Mapping.Assignment x : m.assignments()) {
            out.printf(fmt, x.bit(), x.port().direction(), x.resource(), x.pin().pin(), x.pin().ioStandard(),
                    x.pin().confidence().yaml(), x.origin().label + " (" + x.why() + ")");
        }
        for (Clock c : m.clocks()) {
            out.println();
            Long hz = c.frequencyHz().value();
            out.println("Reloj " + c.id() + ": " + (hz == null ? "frecuencia desconocida" : mhz(hz) + " MHz")
                    + " (" + c.frequencyHz().confidence().yaml()
                    + (c.frequencyHz().source() == null ? "" : ", " + c.frequencyHz().source()) + ")");
        }
    }

    private static String mhz(long hz) {
        String s = String.format(java.util.Locale.ROOT, "%.6f", hz / 1e6);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "").replace('.', ',');
    }

    /**
     * Si la tarjeta está en el catálogo ya descargado, la instala. No descarga el
     * catálogo: eso se hace con {@code detect} o {@code boards search}.
     */
    private Optional<BoardRepository.Entry> fromCatalog(String id, boolean offline, BoardRepository repo) {
        BoardService svc = services.apply(offline);
        Optional<LitexCatalog.Entry> e = svc.catalog().flatMap(c -> c.find(id));
        if (e.isEmpty() || offline) {
            return Optional.empty();
        }
        try {
            out.println("Descargando la tarjeta " + id + " de " + LitexCatalog.REPOSITORY + "...");
            svc.install(id, false);
        } catch (IOException ex) {
            err.println("ufbr: no se pudo instalar " + id + ": " + ex.getMessage());
            return Optional.empty();
        }
        return repo.find(id);
    }
}
