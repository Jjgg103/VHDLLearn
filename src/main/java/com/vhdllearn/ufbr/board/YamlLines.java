package com.vhdllearn.ufbr.board;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Índice "JSON Pointer → línea" de un documento YAML, para que los errores de
 * validación digan en qué línea del archivo están.
 */
final class YamlLines {

    private final Map<String, Integer> lines = new HashMap<>();

    private YamlLines() {
    }

    static YamlLines index(String yaml) {
        YamlLines y = new YamlLines();
        try (JsonParser p = BoardYaml.MAPPER.getFactory().createParser(yaml)) {
            JsonToken t;
            while ((t = p.nextToken()) != null) {
                if (t == JsonToken.FIELD_NAME) {
                    continue;
                }
                String ptr = p.getParsingContext().pathAsPointer().toString();
                if (t == JsonToken.END_OBJECT || t == JsonToken.END_ARRAY) {
                    continue;
                }
                // Para objetos y arrays el puntero apunta al propio contenedor
                if (t == JsonToken.START_OBJECT || t == JsonToken.START_ARRAY) {
                    ptr = p.getParsingContext().getParent() == null ? ""
                            : p.getParsingContext().getParent().pathAsPointer().toString();
                }
                y.lines.putIfAbsent(ptr, p.currentTokenLocation().getLineNr());
            }
        } catch (IOException ignored) {
            // si el YAML no se puede leer, el error de sintaxis se informa aparte
        }
        return y;
    }

    /** Línea del nodo, o del ancestro más cercano que tenga línea; 0 si ninguno. */
    int lineOf(String pointer) {
        String p = pointer == null ? "" : pointer;
        while (true) {
            Integer l = lines.get(p);
            if (l != null) {
                return l;
            }
            if (p.isEmpty()) {
                return 0;
            }
            int cut = p.lastIndexOf('/');
            p = cut <= 0 ? "" : p.substring(0, cut);
        }
    }
}
