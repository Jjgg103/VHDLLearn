package com.vhdllearn.ufbr.importer;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.model.Board;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * Convierte un documento de una tarjeta (XDC, board file, PDF, plataforma
 * LiteX...) en un borrador del modelo neutral {@link Board}.
 *
 * <p>Un importador nunca inventa: lo que el documento no dice queda como
 * {@code unknown}, y cada dato que sí extrae lleva {@code source} apuntando
 * al documento ({@code archivo:línea}, {@code documento p. N}). El resultado
 * es un borrador que una persona revisa antes de guardarlo en {@code boards/}.
 */
public interface Importer {

    /** Identificador corto ({@code xdc}, {@code vivado-board}, {@code pdf}...). */
    String id();

    /** Descripción para la ayuda del CLI. */
    String description();

    /** Si este importador reconoce el archivo (por extensión o contenido). */
    boolean accepts(Path file);

    /** Si ya está implementado (los stubs devuelven {@code false}). */
    default boolean available() {
        return true;
    }

    Result importFrom(Request request) throws IOException;

    /**
     * @param file    documento de entrada
     * @param boardId identificador de la tarjeta que se crea ({@code pynq-z2})
     * @param citeAs  ruta con la que se cita el documento en {@code source}, relativa a
     *                {@code boards/} ({@code sources/pynq-z2/PYNQ-Z2_v1.0.xdc})
     * @param url     de dónde se obtuvo el documento, o {@code null}
     */
    record Request(Path file, String boardId, String citeAs, String url) {
    }

    /** Borrador de tarjeta y avisos (cada {@code <???>}, cada línea que no se entendió...). */
    record Result(Board board, List<Problem> issues) {
    }
}
