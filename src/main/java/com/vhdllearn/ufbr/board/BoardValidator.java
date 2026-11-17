package com.vhdllearn.ufbr.board;

import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reglas que el esquema no puede expresar: unicidad de identificadores,
 * índices de vectores y coherencia entre pines que se repiten.
 */
public final class BoardValidator {

    private BoardValidator() {
    }

    public static List<Problem> validate(Board b, String origin) {
        List<Problem> out = new ArrayList<>();

        Set<String> ids = new HashSet<>();
        for (Clock c : b.clocks()) {
            if (!ids.add(c.id())) {
                out.add(Problem.error(origin, "identificador repetido: '" + c.id() + "'"));
            }
        }
        for (Resource r : b.resources()) {
            if (!ids.add(r.id())) {
                out.add(Problem.error(origin, "identificador repetido: '" + r.id() + "'"));
            }
            checkResourceShape(r, origin, out);
        }

        // Un mismo pin físico puede aparecer en varios recursos (p. ej. un Pmod
        // que comparte pines con el conector de Raspberry Pi), pero sin contradicciones.
        Map<String, List<String>> users = new LinkedHashMap<>();
        Map<String, String> standard = new HashMap<>();
        for (Clock c : b.clocks()) {
            track(c.pin(), c.id(), users, standard, origin, out);
        }
        for (Resource r : b.resources()) {
            for (PinSpec p : r.pins()) {
                track(p, p.label(r.id()), users, standard, origin, out);
            }
        }
        users.forEach((pin, who) -> {
            if (who.size() > 1) {
                out.add(Problem.note(origin, "el pin " + pin + " es compartido por " + String.join(", ", who)
                        + "; no se pueden usar a la vez"));
            }
        });
        return out;
    }

    private static void checkResourceShape(Resource r, String origin, List<Problem> out) {
        long withIndex = r.pins().stream().filter(p -> p.index() != null).count();
        long withSignal = r.pins().stream().filter(p -> p.signal() != null).count();
        int n = r.pins().size();
        String where = origin + " [" + r.id() + "]";
        if (withIndex > 0 && withIndex != n) {
            out.add(Problem.error(where, "o todos los pines llevan 'index' o ninguno"));
        }
        if (withSignal > 0 && withSignal != n) {
            out.add(Problem.error(where, "o todos los pines llevan 'signal' o ninguno"));
        }
        if (withIndex == 0 && withSignal == 0 && n > 1) {
            out.add(Problem.error(where, "un recurso con varios pines necesita 'index' o 'signal' en cada uno"));
        }
        if (withIndex == n) {
            Set<Integer> seen = new HashSet<>();
            for (PinSpec p : r.pins()) {
                if (!seen.add(p.index())) {
                    out.add(Problem.error(where, "índice repetido: " + p.index()));
                }
            }
            // consecutivos; pueden empezar en 1 si así numera el fabricante (Pmod JA1..JA4 de
            // la Arty Z7): el bit i del puerto va al pin de índice i, así que no hay ambigüedad
            int min = seen.stream().min(Integer::compare).orElse(0);
            for (int i = min; i < min + n; i++) {
                if (!seen.contains(i)) {
                    out.add(Problem.error(where, "los índices deben ser consecutivos, de " + min + " a "
                            + (min + n - 1) + "; falta el " + i));
                }
            }
        }
        if (withSignal == n) {
            Set<String> seen = new HashSet<>();
            for (PinSpec p : r.pins()) {
                if (!seen.add(p.signal())) {
                    out.add(Problem.error(where, "señal repetida: " + p.signal()));
                }
            }
        }
    }

    private static void track(PinSpec p, String who, Map<String, List<String>> users, Map<String, String> standard,
                              String origin, List<Problem> out) {
        if (p.pin() == null) {
            return;
        }
        String key = p.pin().toUpperCase(Locale.ROOT);
        users.computeIfAbsent(key, k -> new ArrayList<>()).add(who);
        if (p.ioStandard() != null) {
            String prev = standard.putIfAbsent(key, p.ioStandard());
            if (prev != null && !prev.equalsIgnoreCase(p.ioStandard())) {
                out.add(Problem.error(origin, "el pin " + key + " aparece con estándares distintos: "
                        + prev + " y " + p.ioStandard() + " (" + who + ")"));
            }
        }
    }
}
