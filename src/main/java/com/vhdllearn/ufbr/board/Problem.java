package com.vhdllearn.ufbr.board;

/**
 * Un problema encontrado al cargar, validar o importar una tarjeta.
 *
 * @param location dónde: {@code archivo:línea}, una ruta dentro del YAML o un recurso
 */
public record Problem(Severity severity, String location, String message) {

    public enum Severity { ERROR, WARNING, NOTE }

    public static Problem error(String location, String message) {
        return new Problem(Severity.ERROR, location, message);
    }

    public static Problem warning(String location, String message) {
        return new Problem(Severity.WARNING, location, message);
    }

    public static Problem note(String location, String message) {
        return new Problem(Severity.NOTE, location, message);
    }

    public boolean isError() {
        return severity == Severity.ERROR;
    }

    @Override
    public String toString() {
        String tag = switch (severity) {
            case ERROR -> "error";
            case WARNING -> "aviso";
            case NOTE -> "nota";
        };
        return (location == null || location.isEmpty() ? "" : location + ": ") + tag + ": " + message;
    }
}
