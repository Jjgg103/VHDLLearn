package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import java.io.PrintStream;
import java.nio.file.Path;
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
        Optional<DesignLoader.Loaded> loaded = new DesignLoader(out, err, boards, analyzers, services)
                .load(Path.of(a.positional.getFirst()), boardId, DesignLoader.Options.of(a));
        if (loaded.isEmpty()) {
            return UfbrCli.EXIT_FAILURE;
        }
        Board board = loaded.get().board();
        Path file = loaded.get().file();
        Mapping mapping = loaded.get().mapping();
        List<Problem> problems = loaded.get().problems();
        long errors = problems.stream().filter(Problem::isError).count();
        if (mapping != null && errors == 0) {
            print(board, loaded.get().top(), mapping, file);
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
}
