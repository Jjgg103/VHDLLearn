package com.vhdllearn.ghdl;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un mensaje de GHDL asociado a una posición del código: error o aviso de
 * análisis, o un {@code report}/{@code assert} emitido durante la simulación.
 *
 * @param line     línea (desde 1)
 * @param column   columna tal como la da GHDL (desde 1, tabulador = 8 columnas)
 * @param severity gravedad normalizada
 * @param time     instante de simulación ("10ns") o {@code null} si es de análisis
 * @param message  texto del mensaje
 */
public record GhdlDiagnostic(int line, int column, Severity severity, String time, String message) {

    public enum Severity {
        ERROR, WARNING, NOTE;

        /** Errores de análisis y {@code severity error/failure} de simulación. */
        static Severity of(String s) {
            return switch (s.toLowerCase()) {
                case "error", "failure", "fatal" -> ERROR;
                case "warning" -> WARNING;
                default -> NOTE;
            };
        }
    }

    // archivo:línea:columna:[@tiempo:](report note): mensaje
    // archivo:línea:columna:error: mensaje
    private static final Pattern LINE = Pattern.compile(
            "^(?<file>[^:\\n]+):(?<line>\\d+):(?<col>\\d+):"
            + "(?:@(?<time>[^:]+):)?\\s*"
            + "(?:\\((?:report|assertion)\\s+(?<sev>\\w+)\\)|(?<sev2>error|warning|note))\\s*:?\\s*"
            + "(?<msg>.*)$");

    /** Interpreta una línea de salida de GHDL si se refiere al archivo indicado. */
    public static Optional<GhdlDiagnostic> parse(String text, String fileName) {
        Matcher m = LINE.matcher(text);
        if (!m.matches() || !m.group("file").endsWith(fileName)) {
            return Optional.empty();
        }
        String sev = m.group("sev") != null ? m.group("sev") : m.group("sev2");
        return Optional.of(new GhdlDiagnostic(
                Integer.parseInt(m.group("line")), Integer.parseInt(m.group("col")),
                Severity.of(sev), m.group("time"), m.group("msg").trim()));
    }

    public boolean isError() {
        return severity == Severity.ERROR;
    }

    @Override
    public String toString() {
        String where = "línea " + line + ", col " + column + (time != null ? " @" + time : "");
        return where + ": " + message;
    }
}
