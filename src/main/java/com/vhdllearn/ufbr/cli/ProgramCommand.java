package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.store.BoardService;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code ufbr program <bitstream> --board <id> [--busdev <bus:dev>] [--cable <cable>]
 * [--dry-run]}: carga un bitstream en la SRAM de la FPGA (ver {@link Programmer}).
 */
final class ProgramCommand {

    static final String USAGE = "uso: ufbr program <bitstream> --board <id> [--busdev <bus:dev>] [--cable <cable>]"
            + " [--dry-run]";

    private final DesignLoader loader;
    private final Programmer programmer;

    ProgramCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
                   Function<Boolean, HdlAnalyzer> analyzers, Function<Boolean, BoardService> services, Hardware hw) {
        this.loader = new DesignLoader(out, err, boards, analyzers, services);
        this.programmer = new Programmer(out, err, hw);
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("board", "b", "boards-dir", "busdev", "cable", "c"),
                Set.of("dry-run", "offline"));
        if (a.positional.size() != 1) {
            throw new Args.UsageException(USAGE);
        }
        String boardId = a.option("board").or(() -> a.option("b"))
                .orElseThrow(() -> new Args.UsageException("falta --board <id>: UFBR comprueba que el bitstream y la"
                        + " tarjeta conectada sean de esa tarjeta"));
        Optional<Board> board = loader.board(boardId, DesignLoader.Options.of(a));
        if (board.isEmpty()) {
            return UfbrCli.EXIT_FAILURE;
        }
        return programmer.program(board.get(), Path.of(a.positional.getFirst()).toAbsolutePath(),
                Programmer.Options.of(a));
    }
}
