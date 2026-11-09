package com.vhdllearn.ufbr.importer;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Importadores previstos pero fuera del alcance de v0.1. Existen para fijar
 * la interfaz: cuando se implementen producirán el mismo {@code Board}.
 */
public final class PendingImporter implements Importer {

    /** Extracción desde PDF (manual de referencia) o esquemáticos. */
    public static final PendingImporter PDF = new PendingImporter("pdf",
            "manual de referencia o esquemático en PDF", List.of(".pdf"));
    /** Board files de Vivado ({@code board.xml} + {@code part0_pins.xml}). */
    public static final PendingImporter VIVADO_BOARD = new PendingImporter("vivado-board",
            "board files de Vivado (board.xml + part0_pins.xml)", List.of("board.xml"));
    /** Plataformas de LiteX-boards ({@code litex_boards/platforms/*.py}). */
    public static final PendingImporter LITEX = new PendingImporter("litex",
            "plataforma de LiteX-boards (.py)", List.of(".py"));

    private final String id;
    private final String description;
    private final List<String> suffixes;

    private PendingImporter(String id, String description, List<String> suffixes) {
        this.id = id;
        this.description = description;
        this.suffixes = suffixes;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String description() {
        return description + " (pendiente)";
    }

    @Override
    public boolean accepts(Path file) {
        String n = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return suffixes.stream().anyMatch(n::endsWith);
    }

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public Result importFrom(Request request) {
        throw new UnsupportedOperationException("El importador '" + id + "' (" + description
                + ") todavía no está implementado.");
    }
}
