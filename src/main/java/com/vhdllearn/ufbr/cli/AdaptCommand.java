package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.adapt.Adaptation;
import com.vhdllearn.ufbr.adapt.Adapter;
import com.vhdllearn.ufbr.adapt.LineDiff;
import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.store.BoardService;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code ufbr adapt <top.vhd> --board <id> [--write | -o <salida.vhd>] [--no-ghdl]}:
 * reescribe el VHDL para que se pueda cargar en la tarjeta (lo mismo que el
 * botón «Adaptar» de la ventana Conexiones FPGA). Sin {@code --write} ni
 * {@code -o} solo muestra los cambios.
 */
final class AdaptCommand {

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Optional<String>, BoardRepository> boards;
    private final Function<Boolean, HdlAnalyzer> analyzers;
    private final Function<Boolean, BoardService> services;

    AdaptCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
                 Function<Boolean, HdlAnalyzer> analyzers, Function<Boolean, BoardService> services) {
        this.out = out;
        this.err = err;
        this.boards = boards;
        this.analyzers = analyzers;
        this.services = services;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("board", "b", "boards-dir", "o", "output"),
                Set.of("write", "no-ghdl", "offline"));
        if (a.positional.size() != 1) {
            throw new Args.UsageException(
                    "uso: ufbr adapt <top.vhd> --board <id> [--write | -o <salida.vhd>] [--no-ghdl]");
        }
        String boardId = a.option("board").or(() -> a.option("b"))
                .orElseThrow(() -> new Args.UsageException("falta --board <id> (ufbr boards list)"));
        Optional<String> output = a.option("o").or(() -> a.option("output"));
        if (output.isPresent() && a.flag("write")) {
            throw new Args.UsageException("usa --write o -o, no los dos");
        }
        Path file = Path.of(a.positional.getFirst());
        String src;
        try {
            src = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            err.println("ufbr: no se pudo leer " + file + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        DesignLoader.Options o = new DesignLoader.Options(a.option("boards-dir"), a.flag("offline"),
                a.flag("no-ghdl"), false);
        Optional<Board> board = new DesignLoader(out, err, boards, analyzers, services).board(boardId, o);
        if (board.isEmpty()) {
            return UfbrCli.EXIT_FAILURE;
        }

        Adaptation ad = Adaptation.run(src, board.get(), file.toString(), analyzers.apply(a.flag("no-ghdl")));
        Adapter.Result r = ad.result();
        if (r.changes().isEmpty()) {
            out.println("No hay nada que adaptar para " + boardId + ".");
        } else {
            out.println("Cambios para " + boardId + ":");
            for (Adapter.Change c : r.changes()) {
                out.println("  línea " + c.line() + "  [" + c.kind().label + "] " + c.text());
            }
            out.println();
            out.print(LineDiff.unified(LineDiff.of(r.original(), r.adapted()), 2));
        }
        for (Problem p : ad.problems()) {
            err.println(p);
        }

        if (r.changed() && (a.flag("write") || output.isPresent())) {
            Path target = output.map(Path::of).orElse(file);
            try {
                Files.writeString(target, r.adapted(), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                err.println("ufbr: no se pudo escribir " + target + ": " + ex.getMessage());
                return UfbrCli.EXIT_FAILURE;
            }
            out.println();
            out.println("Escrito en " + target + ".");
        } else if (r.changed()) {
            out.println();
            out.println("(No se ha escrito nada: --write lo guarda en " + file + ", -o en otro archivo.)");
        }
        if (ad.ready()) {
            err.println("✔ Con estos cambios todos los puertos se conectan a " + boardId);
            return UfbrCli.EXIT_OK;
        }
        err.println("✘ Aun adaptado quedan errores; lo que no se pudo hacer solo está arriba");
        return UfbrCli.EXIT_FAILURE;
    }
}
