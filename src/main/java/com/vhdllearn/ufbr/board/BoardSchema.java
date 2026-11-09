package com.vhdllearn.ufbr.board;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.PathType;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;

/** Validación formal contra {@code ufbr/board.schema.json} (JSON Schema 2020-12). */
public final class BoardSchema {

    public static final String RESOURCE = "/ufbr/board.schema.json";

    private static final JsonSchema SCHEMA = load();

    private BoardSchema() {
    }

    private static JsonSchema load() {
        SchemaValidatorsConfig config = SchemaValidatorsConfig.builder()
                .pathType(PathType.JSON_POINTER)
                .build();
        try (InputStream in = BoardSchema.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Falta el recurso " + RESOURCE);
            }
            return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(in, config);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** Valida el árbol; {@code origin} es el nombre del archivo para los mensajes. */
    static List<Problem> validate(JsonNode tree, YamlLines lines, String origin) {
        return SCHEMA.validate(tree).stream()
                .sorted(Comparator.comparing((ValidationMessage m) -> m.getInstanceLocation().toString())
                        .thenComparing(ValidationMessage::getMessage))
                .map(m -> {
                    String ptr = m.getInstanceLocation().toString();
                    int line = lines.lineOf(ptr);
                    String where = origin + (line > 0 ? ":" + line : "");
                    return Problem.error(where, "esquema: " + m.getMessage());
                })
                .distinct()
                .toList();
    }
}
