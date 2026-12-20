package com.vhdllearn.ufbr.board;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.vhdllearn.ufbr.model.Board;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Carga una descripción de tarjeta en tres pasos: sintaxis YAML, esquema
 * formal y reglas semánticas. Opcionalmente, comprueba las citas.
 */
public final class BoardLoader {

    /** Resultado: la tarjeta (si se pudo construir) y todos los problemas encontrados. */
    public record Result(Optional<Board> board, List<Problem> problems) {

        public boolean ok() {
            return board.isPresent() && problems.stream().noneMatch(Problem::isError);
        }

        public List<Problem> errors() {
            return problems.stream().filter(Problem::isError).toList();
        }
    }

    private BoardLoader() {
    }

    /**
     * @param yaml   contenido del archivo
     * @param origin nombre para los mensajes ({@code boards/pynq-z2.yaml})
     * @param files  lector de fuentes relativas a {@code boards/} para comprobar las citas,
     *               o {@code null} para no comprobarlas
     */
    public static Result parse(String yaml, String origin, Function<String, Optional<byte[]>> files) {
        List<Problem> problems = new ArrayList<>();
        JsonNode tree;
        try {
            tree = BoardYaml.tree(yaml);
        } catch (JsonProcessingException ex) {
            int line = ex.getLocation() != null ? ex.getLocation().getLineNr() : 0;
            problems.add(Problem.error(origin + (line > 0 ? ":" + line : ""),
                    "YAML no válido: " + ex.getOriginalMessage()));
            return new Result(Optional.empty(), problems);
        }
        if (tree == null || tree.isMissingNode() || tree.isNull()) {
            problems.add(Problem.error(origin, "el archivo está vacío"));
            return new Result(Optional.empty(), problems);
        }

        problems.addAll(BoardSchema.validate(tree, YamlLines.index(yaml), origin));
        if (!problems.isEmpty()) {
            return new Result(Optional.empty(), problems);
        }

        Board board;
        try {
            board = BoardYaml.bind(tree);
        } catch (JsonProcessingException ex) {
            problems.add(Problem.error(origin, "no se pudo interpretar: " + ex.getOriginalMessage()));
            return new Result(Optional.empty(), problems);
        }

        problems.addAll(BoardValidator.validate(board, origin));
        if (files != null) {
            problems.addAll(SourceCitations.check(board, files, origin));
        }
        return new Result(Optional.of(board), problems);
    }
}
