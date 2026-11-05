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

    /** Puerto de la entidad o señal de la arquitectura. {@code key} va en minúsculas. */
    public record Decl(String key, String name, Mode mode, boolean bus, int line) {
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
    public final List<Decl> ports = new ArrayList<>();
    public final List<Decl> signals = new ArrayList<>();
    public final Map<String, Expr> constants = new LinkedHashMap<>();
    public final List<Assignment> assignments = new ArrayList<>();
    public final List<Message> messages = new ArrayList<>();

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
