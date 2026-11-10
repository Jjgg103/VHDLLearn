package com.vhdllearn.ufbr.mapping;

import com.vhdllearn.ufbr.board.Problem;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Anotación de mapeo escrita en un comentario del VHDL:
 *
 * <pre>
 * -- ufbr: port=leds resource=led
 * -- ufbr: port=rgb(0) resource=led4.r
 * led_rojo : out std_logic;   -- ufbr: resource=led4.r
 * </pre>
 *
 * <p>Sin {@code port=}, se aplica al puerto declarado en la misma línea. No
 * existe {@code pin=}: los pines solo salen de la descripción de la tarjeta,
 * que está citada y comprobada.
 *
 * @param port      nombre del puerto, o {@code null} si es el de la misma línea
 * @param portIndex bit del puerto ({@code rgb(0)}), o {@code null} si es el puerto entero
 * @param resource  recurso o reloj: {@code led}, {@code led[2]}, {@code led4.r}, {@code sysclk}
 * @param line      línea del comentario
 */
public record Annotation(String port, Long portIndex, String resource, int line) {

    private static final Pattern COMMENT = Pattern.compile("--\\s*ufbr\\s*:(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PORT = Pattern.compile("([A-Za-z]\\w*)(?:[(\\[]\\s*(\\d+)\\s*[)\\]])?");
    private static final Pattern RESOURCE = Pattern.compile("[A-Za-z]\\w*(?:\\[\\d+]|\\.\\w+)?");

    /** Anotaciones encontradas y errores de sintaxis. */
    public record Parsed(List<Annotation> annotations, List<Problem> problems) {
    }

    /** Busca las anotaciones {@code -- ufbr:} del código. */
    public static Parsed parse(String source, String location) {
        List<Annotation> out = new ArrayList<>();
        List<Problem> problems = new ArrayList<>();
        String[] lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            Matcher m = COMMENT.matcher(lines[i]);
            if (!m.find()) {
                continue;
            }
            int line = i + 1;
            String where = location + ":" + line;
            String port = null;
            Long index = null;
            String resource = null;
            boolean bad = false;
            for (String item : m.group(1).trim().split("[\\s,;]+")) {
                if (item.isEmpty()) {
                    continue;
                }
                int eq = item.indexOf('=');
                if (eq <= 0) {
                    problems.add(Problem.error(where, "anotación ufbr: se esperaba clave=valor y se encontró '"
                            + item + "' (p. ej. -- ufbr: port=leds resource=led)"));
                    bad = true;
                    continue;
                }
                String key = item.substring(0, eq).toLowerCase(Locale.ROOT);
                String value = item.substring(eq + 1);
                switch (key) {
                    case "port" -> {
                        Matcher pm = PORT.matcher(value);
                        if (!pm.matches()) {
                            problems.add(Problem.error(where, "anotación ufbr: puerto no válido '" + value
                                    + "' (usa nombre o nombre(i))"));
                            bad = true;
                        } else {
                            port = pm.group(1);
                            index = pm.group(2) == null ? null : Long.parseLong(pm.group(2));
                        }
                    }
                    case "resource" -> {
                        if (!RESOURCE.matcher(value).matches()) {
                            problems.add(Problem.error(where, "anotación ufbr: recurso no válido '" + value
                                    + "' (usa id, id[i] o id.señal)"));
                            bad = true;
                        } else {
                            resource = value.toLowerCase(Locale.ROOT);
                        }
                    }
                    case "pin" -> {
                        problems.add(Problem.error(where, "anotación ufbr: no se admite pin=; los pines salen "
                                + "solo de la descripción de la tarjeta (usa resource=...)"));
                        bad = true;
                    }
                    default -> {
                        problems.add(Problem.error(where, "anotación ufbr: clave desconocida '" + key
                                + "' (se admiten port y resource)"));
                        bad = true;
                    }
                }
            }
            if (!bad && resource == null) {
                problems.add(Problem.error(where, "anotación ufbr sin resource=..."));
                bad = true;
            }
            if (!bad) {
                out.add(new Annotation(port, index, resource, line));
            }
        }
        return new Parsed(out, problems);
    }
}
