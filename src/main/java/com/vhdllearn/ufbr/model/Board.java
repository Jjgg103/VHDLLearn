package com.vhdllearn.ufbr.model;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Descripción completa de una tarjeta, neutral al fabricante: nada de este
 * modelo es propio de Vivado, Quartus ni de ninguna herramienta concreta.
 *
 * @param schemaVersion versión del formato ({@link #SCHEMA_VERSION})
 * @param id            identificador corto ({@code pynq-z2}); es el valor de {@code --board}
 * @param sources       documentos citados por los {@code source} de esta tarjeta
 */
public record Board(
        int schemaVersion,
        String id,
        Info board,
        Fpga fpga,
        List<Clock> clocks,
        List<Resource> resources,
        List<SourceDocument> sources) {

    public static final int SCHEMA_VERSION = 1;

    /** Datos de la tarjeta en sí. */
    public record Info(Fact<String> name, Fact<String> manufacturer, Fact<String> revision) {
    }

    /**
     * Documento del que salen datos.
     *
     * @param file   ruta relativa a {@code boards/}
     * @param url    de dónde se obtuvo
     * @param sha256 huella del archivo guardado, para detectar cambios
     * @param external si el archivo no se distribuye con UFBR (su autor no publica una licencia que
     *               lo permita): puede faltar, y entonces sus citas no se comprueban
     */
    public record SourceDocument(String file, String url, String sha256, String description,
            @com.fasterxml.jackson.annotation.JsonInclude(
                    com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT) boolean external) {

        public SourceDocument(String file, String url, String sha256, String description) {
            this(file, url, sha256, description, false);
        }
    }

    public Optional<Resource> resource(String id) {
        return resources.stream().filter(r -> r.id().equals(id)).findFirst();
    }

    public Optional<Clock> clock(String id) {
        return clocks.stream().filter(c -> c.id().equals(id)).findFirst();
    }

    /** Todos los pines (relojes y recursos). */
    public Stream<PinSpec> allPins() {
        return Stream.concat(clocks.stream().map(Clock::pin), resources.stream().flatMap(r -> r.pins().stream()));
    }
}
