package com.vhdllearn.vhdl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resultado del análisis: lo que el dibujo del circuito necesita saber del
 * código VHDL (puertos, señales y asignaciones concurrentes).
 */
public final class Design {

    public enum Mode { IN, OUT, INOUT, BUFFER }

    /**
     * Rango de índices de un vector: {@code left downto right} o {@code left to right}.
     * El elemento de más a la izquierda es el más significativo, así que
     * {@code msb() == left} en los dos sentidos.
     */
    public record Range(long left, long right, boolean descending) {

        public long msb() {
            return left;
        }

        public long lsb() {
            return right;
        }

        /** Número de elementos; 0 si es un rango nulo ({@code 0 downto 1}). */
        public long width() {
            long w = descending ? left - right + 1 : right - left + 1;
            return Math.max(0, w);
        }

        /** Índices de izquierda a derecha (de MSB a LSB). */
        public long[] indices() {
            long[] out = new long[(int) Math.min(width(), Integer.MAX_VALUE)];
            for (int i = 0; i < out.length; i++) {
                out[i] = descending ? left - i : left + i;
            }
            return out;
        }

        @Override
        public String toString() {
            return left + (descending ? " downto " : " to ") + right;
        }
    }

    /**
     * Puerto de la entidad o señal de la arquitectura. {@code key} va en minúsculas.
     *
     * @param bus       si se dibuja como bus (todo lo que no es un tipo de un bit)
     * @param type      tipo base en minúsculas, sin restricción: {@code std_logic_vector},
     *                  {@code unsigned}, {@code integer}...; puede ser {@code null}
     * @param range     rango de índices si es un vector con restricción calculable;
     *                  {@code null} si es escalar o no se pudo calcular
     * @param rangeText la restricción tal como está escrita ({@code WIDTH-1 downto 0}), o
     *                  {@code null} si no tiene
     * @param rangeProblem por qué no se pudo calcular la restricción, o {@code null}. No se
     *                  añade a {@link #messages}: la GUI no lo necesita y el código puede ser
     *                  VHDL válido (constantes de un paquete...); lo usa quien necesite el ancho.
     */
    public record Decl(String key, String name, Mode mode, boolean bus, int line,
                       String type, Range range, String rangeText, String rangeProblem) {

        public Decl(String key, String name, Mode mode, boolean bus, int line) {
            this(key, name, mode, bus, line, null, null, null, null);
        }
    }

    /**
     * Genérico de la entidad.
     *
     * @param type  tipo en minúsculas ({@code integer}, {@code natural}, {@code boolean}...)
     * @param value valor por defecto si es un entero calculable; {@code null} si no
     * @param defaultText el valor por defecto tal como está escrito, o {@code null} si no tiene
     * @param problem     por qué un genérico entero no tiene valor calculable, o {@code null}
     */
    public record Generic(String key, String name, String type, Long value, String defaultText,
                          String problem, int line) {
    }

    /** {@code target <= expr;} */
    public record Assignment(String targetKey, String targetName, boolean indexed, Expr expr, int line) {
    }

    public record Message(int line, String text, boolean error) {
        @Override
        public String toString() {
            return (line > 0 ? "Línea " + line + ": " : "") + text;
        }
    }

    public String entityName;
    public String architectureName;
    /** Líneas de {@code entity} y de su {@code end}; 0 si no hay entidad. */
    public int entityLine;
    public int entityEndLine;
    public final Map<String, Generic> generics = new LinkedHashMap<>();
    public final List<Decl> ports = new ArrayList<>();
    public final List<Decl> signals = new ArrayList<>();
    public final Map<String, Expr> constants = new LinkedHashMap<>();
    public final List<Assignment> assignments = new ArrayList<>();
    public final List<Message> messages = new ArrayList<>();
    /**
     * Señales y puertos que reciben un valor dentro de un {@code process},
     * {@code block} o {@code generate}, que el dibujo todavía omite: clave → línea
     * de la primera asignación. Sirve para no decir «nunca se le asigna un valor».
     */
    public final Map<String, Integer> assignedInSkipped = new LinkedHashMap<>();
    /**
     * Observaciones del análisis de la entidad (genéricos y rangos) que no se
     * muestran en la GUI; las usa UFBR.
     */
    public final List<Message> notes = new ArrayList<>();

    public boolean hasErrors() {
        return messages.stream().anyMatch(Message::error);
    }

    void error(int line, String text) {
        messages.add(new Message(line, text, true));
    }

    void warning(int line, String text) {
        if (messages.stream().noneMatch(m -> m.text().equals(text))) {
            messages.add(new Message(line, text, false));
        }
    }
}
