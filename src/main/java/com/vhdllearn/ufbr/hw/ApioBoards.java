package com.vhdllearn.ufbr.hw;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Tabla USB → tarjeta de apio ({@code boards.jsonc} del paquete
 * {@code FPGAwars/apio-definitions}): para cada tarjeta, el VID:PID de su
 * adaptador USB y, en algunas, una expresión regular que debe cumplir la cadena
 * de producto. Es la fuente citada del segundo paso del reconocimiento.
 *
 * <p>Se lee tal cual, sin ejecutar nada: es JSON con comentarios {@code //}.
 * Cada entrada guarda la línea en la que empieza, para citarla junto con el
 * SHA-256 del archivo.
 *
 * @param origin de dónde se leyó (ruta local o URL)
 * @param sha256 huella del archivo leído
 */
public record ApioBoards(String origin, String sha256, List<Entry> boards) {

    /** Repositorio de las definiciones de apio. */
    public static final String REPOSITORY = "FPGAwars/apio-definitions";
    /** Commit con el que se comprobó (release 2026-09-17). */
    public static final String COMMIT = "2fd2c66575c775810aacfa1e174b377ec711f6a4";
    /** SHA-256 de {@code definitions/boards.jsonc} en {@link #COMMIT}. */
    public static final String SHA256 = "92992165dd5a8bb6e4f45247ad063f962e7746d7aa204c2431bd92c2e8d36720";

    /** URL de {@code boards.jsonc} en el commit comprobado. */
    public static URI url() {
        return URI.create("https://raw.githubusercontent.com/" + REPOSITORY + "/" + COMMIT + "/definitions/boards.jsonc");
    }

    /**
     * Una tarjeta de apio.
     *
     * @param id           id en apio ({@code pynq-z1})
     * @param description  nombre legible
     * @param fpgaId       FPGA en la forma de apio ({@code xc7z020clg400-1}), o {@code null}
     * @param vid          VID en minúsculas, o {@code null} si no declara USB
     * @param pid          PID en minúsculas, o {@code null}
     * @param productRegex regex (de Python) que debe encontrarse en la cadena de producto, o {@code null}
     * @param oflBoard     nombre de la tarjeta en openFPGALoader ({@code --board pynq_z1}), o {@code null}
     * @param line         línea de {@code boards.jsonc} donde empieza la entrada
     */
    public record Entry(String id, String description, String fpgaId, String vid, String pid, String productRegex,
                        String oflBoard, int line) {

        public boolean hasUsb() {
            return vid != null && pid != null;
        }

        public String vidPid() {
            return vid + ":" + pid;
        }

        /**
         * Si la cadena de producto cumple la regex, con la semántica de
         * {@code re.search} de Python (en cualquier posición, salvo {@code ^}).
         * Una regex que Java no entiende no casa con nada.
         */
        public boolean productMatches(String product) {
            if (productRegex == null || product == null) {
                return false;
            }
            try {
                return Pattern.compile(productRegex).matcher(product).find();
            } catch (PatternSyntaxException ex) {
                return false;
            }
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern OFL_BOARD = Pattern.compile("(?:^|\\s)(?:--board|-b)\\s+(\\S+)");

    /** Lee el contenido de un {@code boards.jsonc}. */
    public static ApioBoards parse(byte[] data, String origin) throws IOException {
        String text = new String(data, StandardCharsets.UTF_8);
        String json = stripComments(text);
        JsonNode root = JSON.readTree(json);
        if (root == null || !root.isObject()) {
            throw new IOException(origin + " no es una tabla de tarjetas de apio");
        }
        List<Entry> out = new ArrayList<>();
        int from = 0;
        for (Iterator<Map.Entry<String, JsonNode>> it = root.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode b = e.getValue();
            // las claves de primer nivel aparecen en orden: se busca la línea a partir de la anterior
            int at = json.indexOf("\"" + e.getKey() + "\"", from);
            int line = at < 0 ? 0 : lineOf(text, at);
            if (at >= 0) {
                from = at + 1;
            }
            JsonNode usb = b.path("usb");
            String vid = lower(usb.path("vid").asText(null));
            String pid = lower(usb.path("pid").asText(null));
            String regex = usb.path("product-regex").asText(null);
            String ofl = null;
            JsonNode prog = b.path("programmer");
            if ("openfpgaloader".equals(prog.path("id").asText(null))) {
                Matcher m = OFL_BOARD.matcher(prog.path("extra-args").asText(""));
                if (m.find()) {
                    ofl = m.group(1);
                }
            }
            out.add(new Entry(e.getKey(), b.path("description").asText(e.getKey()), b.path("fpga-id").asText(null),
                    vid, pid, regex, ofl, line));
        }
        return new ApioBoards(origin, sha256(data), List.copyOf(out));
    }

    /** Si es exactamente el archivo comprobado. */
    public boolean verified() {
        return SHA256.equals(sha256);
    }

    /** Cita de una entrada: {@code boards.jsonc:1221 (FPGAwars/apio-definitions@2fd2c66, sha256 92992165…)}. */
    public String cite(Entry e) {
        return "apio boards.jsonc:" + e.line() + " (" + (verified() ? REPOSITORY + "@" + COMMIT.substring(0, 7)
                : origin) + ", sha256 " + sha256.substring(0, 8) + "…)";
    }

    /**
     * Tarjetas que el USB identifica por sí solo: mismo VID:PID y una regex de
     * producto que casa. El VID:PID solo no basta (el mismo FT2232 está en decenas).
     */
    public List<Entry> byProduct(UsbDevice d) {
        return boards.stream().filter(e -> e.hasUsb() && e.vidPid().equals(d.vidPid()) && e.productMatches(d.product()))
                .toList();
    }

    /**
     * Quita los comentarios {@code //} y {@code /* *}{@code /} que no están dentro de
     * una cadena, sin mover las líneas (los saltos de línea se conservan).
     */
    static String stripComments(String s) {
        StringBuilder b = new StringBuilder(s.length());
        boolean str = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (str) {
                b.append(c);
                if (c == '\\' && i + 1 < s.length()) {
                    b.append(s.charAt(++i));
                } else if (c == '"') {
                    str = false;
                }
            } else if (c == '"') {
                str = true;
                b.append(c);
            } else if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '/') {
                while (i < s.length() && s.charAt(i) != '\n') {
                    b.append(' ');
                    i++;
                }
                if (i < s.length()) {
                    b.append('\n');
                }
            } else if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                end = end < 0 ? s.length() : end + 2;
                for (; i < end; i++) {
                    b.append(s.charAt(i) == '\n' ? '\n' : ' ');
                }
                i--;
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static int lineOf(String s, int pos) {
        int n = 1;
        for (int i = 0; i < pos; i++) {
            if (s.charAt(i) == '\n') {
                n++;
            }
        }
        return n;
    }

    private static String lower(String s) {
        return s == null || s.isBlank() ? null : s.strip().toLowerCase(Locale.ROOT);
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
