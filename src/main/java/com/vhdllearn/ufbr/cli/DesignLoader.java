package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Annotation;
import com.vhdllearn.ufbr.mapping.Mapper;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.LitexCatalog;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Lo común a {@code map} y {@code build}: leer el VHDL, encontrar la tarjeta
 * (descargándola del catálogo si hace falta), analizar la entidad superior y
 * asignar sus bits a pines.
 */
final class DesignLoader {

    /**
     * @param top      entidad superior, o {@code null} si el análisis no la encontró
     * @param mapping  el mapeo, o {@code null} si no hay entidad
     * @param problems del análisis, las anotaciones y el mapeo
     */
    record Loaded(Path file, String source, Board board, TopLevel top, Mapping mapping, List<Problem> problems) {

        long errors() {
            return problems.stream().filter(Problem::isError).count();
        }
    }

    /**
     * @param boardsDir       {@code --boards-dir}, o vacío para la base estándar
     * @param offline         {@code --offline}
     * @param noGhdl          {@code --no-ghdl}
     * @param allowUnverified {@code --allow-unverified}
     */
    record Options(Optional<String> boardsDir, boolean offline, boolean noGhdl, boolean allowUnverified) {

        static Options of(Args a) {
            return new Options(a.option("boards-dir"), a.flag("offline"), a.flag("no-ghdl"),
                    a.flag("allow-unverified"));
        }
    }

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Optional<String>, BoardRepository> boards;
    private final Function<Boolean, HdlAnalyzer> analyzers;
    private final Function<Boolean, BoardService> services;

    DesignLoader(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
                 Function<Boolean, HdlAnalyzer> analyzers, Function<Boolean, BoardService> services) {
        this.out = out;
        this.err = err;
        this.boards = boards;
        this.analyzers = analyzers;
        this.services = services;
    }

    /**
     * Carga el diseño. Devuelve vacío si no se puede seguir (archivo ilegible,
     * tarjeta inexistente o con errores), después de explicarlo en {@code err}.
     */
    Optional<Loaded> load(Path file, String boardId, Options o) {
        String src;
        try {
            src = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            err.println("ufbr: no se pudo leer " + file + ": " + ex.getMessage());
            return Optional.empty();
        }

        Optional<Board> found = board(boardId, o);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Board board = found.get();

        String loc = file.toString();
        HdlAnalyzer.Analysis hdl = analyzers.apply(o.noGhdl()).analyze(src, loc);
        List<Problem> problems = new ArrayList<>(hdl.problems());
        Annotation.Parsed ann = Annotation.parse(src, loc);
        problems.addAll(ann.problems());

        TopLevel top = hdl.top().orElse(null);
        Mapping mapping = null;
        if (top != null) {
            mapping = Mapper.map(top, board, ann.annotations(), loc, new Mapper.Options(o.allowUnverified()));
            problems.addAll(mapping.problems());
        }
        return Optional.of(new Loaded(file, src, board, top, mapping, problems));
    }

    /**
     * Encuentra la tarjeta: en la base, o en el catálogo de internet ya descargado
     * (la instala), y la marca como usada. Vacío si no existe o tiene errores,
     * después de explicarlo en {@code err}.
     */
    Optional<Board> board(String boardId, Options o) {
        BoardRepository repo = boards.apply(o.boardsDir());
        Optional<BoardRepository.Entry> entry = repo.find(boardId);
        if (entry.isEmpty() && o.boardsDir().isEmpty()) {
            entry = fromCatalog(boardId, o.offline(), repo);
        }
        if (entry.isEmpty()) {
            err.println("ufbr: no existe la tarjeta '" + boardId + "'. Disponibles: " + String.join(", ", repo.ids())
                    + " (ufbr boards search <texto> busca en el catálogo de internet)");
            return Optional.empty();
        }
        if (o.boardsDir().isEmpty()) {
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
            return Optional.empty();
        }
        return Optional.of(entry.get().result().board().get());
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
