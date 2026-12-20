package com.vhdllearn.ufbr.adapt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deshace los puertos {@code <nombre>_placa} que escribió una adaptación anterior,
 * para que adaptar a otra tarjeta parta del diseño original y no de uno recortado
 * para la tarjeta anterior.
 *
 * <p>Solo reconoce lo que escribe {@link Adapter}, por sus comentarios:
 * <pre>
 *   -- Añadido por «Adaptar» (pynq-z2)
 *   signal leds : std_logic_vector(11 downto 0);  -- antes era el puerto; ahora va a la tarjeta por leds_placa
 *   ...
 *   -- Añadido por «Adaptar»: conexión con los pines de pynq-z2
 *   leds_placa <= leds(9 downto 0);
 * </pre>
 * El puerto vuelve a llamarse como la señal y a tener su tipo, y se quitan la
 * señal, las asignaciones de conexión, los comentarios marcados y las anotaciones
 * del puerto {@code _placa}. Lo demás no se toca.
 */
final class Reverter {

    /**
     * @param text     el texto sin los puertos {@code _placa}
     * @param origLine para cada línea del texto (desde 1), la del original
     * @param undone   puertos devueltos a su forma original
     */
    record Reverted(String text, int[] origLine, List<String> undone) {

        boolean changed() {
            return !undone.isEmpty();
        }
    }

    private static final Pattern SIGNAL = Pattern.compile(
            "^\\s*signal\\s+(\\w+)\\s*:\\s*(.+?)\\s*;\\s*--\\s*antes era el puerto; ahora va a la tarjeta por\\s+(\\w+)\\s*$");
    private static final Pattern MARK_DECLS = Pattern.compile("^\\s*--\\s*Añadido por «Adaptar» \\(.*\\)\\s*$");
    private static final Pattern MARK_BODY = Pattern.compile("^\\s*--\\s*Añadido por «Adaptar»: conexión con los pines de .*$");
    private static final Pattern ASSIGN = Pattern.compile("^\\s*(\\w+)\\s*(\\([^)]*\\))?\\s*<=\\s*(.+);\\s*$");

    private Reverter() {
    }

    static Reverted revert(String text) {
        String[] lines = text.split("\n", -1);
        Map<String, String[]> wrappers = new HashMap<>();   // _placa → {nombre, tipo}
        Set<Integer> drop = new HashSet<>();
        for (int i = 0; i < lines.length; i++) {
            Matcher m = SIGNAL.matcher(lines[i]);
            if (m.matches()) {
                wrappers.put(m.group(3).toLowerCase(Locale.ROOT), new String[]{m.group(1), m.group(2), String.valueOf(i)});
            }
        }
        List<String> undone = new ArrayList<>();
        for (Map.Entry<String, String[]> w : wrappers.entrySet()) {
            String placa = w.getKey();
            String name = w.getValue()[0];
            String type = w.getValue()[1];
            Pattern decl = Pattern.compile("(?i)(?<![\\w])" + Pattern.quote(placa)
                    + "(?![\\w])(\\s*:\\s*(?:in|out|inout|buffer)\\s+)([a-z_]\\w*(?:\\s*\\([^()]*\\))?)");
            boolean found = false;
            for (int i = 0; i < lines.length && !found; i++) {
                String code = Adapter.code(lines[i]);
                Matcher m = decl.matcher(code);
                if (!m.find()) {
                    continue;
                }
                String newCode = code.substring(0, m.start()) + name + m.group(1) + type + code.substring(m.end());
                String comment = lines[i].substring(code.length());
                // la anotación de la misma línea era para el puerto _placa
                comment = comment.replaceFirst("(?i)\\s*--\\s*ufbr\\s*:.*$", "");
                lines[i] = (newCode + comment).replaceAll("\\s+$", "");
                found = true;
            }
            if (!found) {
                continue;   // no es nuestro, o ya se tocó a mano: se deja
            }
            undone.add(name);
            drop.add(Integer.parseInt(w.getValue()[2]));
            Pattern ann = Pattern.compile("(?i)^\\s*--\\s*ufbr\\s*:.*\\bport\\s*=\\s*" + Pattern.quote(placa) + "\\b.*$");
            for (int i = 0; i < lines.length; i++) {
                if (ann.matcher(lines[i]).matches()) {
                    drop.add(i);
                }
            }
        }
        if (undone.isEmpty()) {
            int[] id = new int[lines.length + 1];
            for (int i = 1; i <= lines.length; i++) {
                id[i] = i;
            }
            return new Reverted(text, id, List.of());
        }
        Set<String> names = new HashSet<>();
        wrappers.forEach((placa, v) -> {
            names.add(placa);
            names.add(v[0].toLowerCase(Locale.ROOT));
        });
        for (int i = 0; i < lines.length; i++) {
            if (MARK_DECLS.matcher(lines[i]).matches()) {
                drop.add(i);
            } else if (MARK_BODY.matcher(lines[i]).matches()) {
                drop.add(i);
                if (i > 0 && lines[i - 1].isBlank()) {
                    drop.add(i - 1);
                }
                for (int j = i + 1; j < lines.length; j++) {
                    Matcher a = ASSIGN.matcher(lines[j]);
                    if (!a.matches() || !names.contains(a.group(1).toLowerCase(Locale.ROOT))) {
                        break;
                    }
                    drop.add(j);
                }
            }
        }
        List<String> out = new ArrayList<>();
        List<Integer> orig = new ArrayList<>();
        orig.add(0);
        for (int i = 0; i < lines.length; i++) {
            if (!drop.contains(i)) {
                out.add(lines[i]);
                orig.add(i + 1);
            }
        }
        return new Reverted(String.join("\n", out), orig.stream().mapToInt(Integer::intValue).toArray(),
                List.copyOf(undone));
    }
}
