package com.vhdllearn.ufbr.board;

import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Board.SourceDocument;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Comprueba que las citas {@code source} de una tarjeta son reales: el
 * archivo está declarado en {@code sources}, su SHA-256 coincide con el
 * guardado y la línea citada contiene de verdad el dato.
 *
 * <p>Es la defensa contra pines escritos "de memoria": un pin documentado
 * cuya línea no contiene ese pin y ese estándar es un error.
 */
public final class SourceCitations {

    /** {@code ruta/archivo.ext:12} o {@code ruta/archivo.ext:12,13}. */
    static final Pattern CITATION = Pattern.compile("^(?<file>[^\\s:]+\\.[A-Za-z0-9]+):(?<lines>\\d+(?:,\\d+)*)$");
    private static final Pattern PERIOD = Pattern.compile("-period\\s+([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern FREQ_ATTR = Pattern.compile("(?i)frequency\"?\\s+value=\"(\\d+)\"");
    /**
     * Periodo en ns de una plataforma LiteX: {@code default_clk_period = 1e9/125e6} o
     * {@code add_period_constraint(..., 1e9/12e6)}.
     */
    private static final Pattern LITEX_PERIOD = Pattern.compile(
            "(?:default_clk_period\\s*=|add_period_constraint\\(.*,)\\s*([0-9][0-9_.]*(?:[eE][+-]?\\d+)?)"
                    + "(?:\\s*/\\s*([0-9][0-9_.]*(?:[eE][+-]?\\d+)?))?\\s*\\)?\\s*(?:#.*)?$", Pattern.MULTILINE);

    private final Function<String, Optional<byte[]>> files;
    private final Map<String, List<String>> cache = new HashMap<>();
    private final List<Problem> out = new ArrayList<>();
    private final String origin;

    private SourceCitations(Function<String, Optional<byte[]>> files, String origin) {
        this.files = files;
        this.origin = origin;
    }

    /**
     * @param files lector de archivos relativos a {@code boards/}
     */
    public static List<Problem> check(Board b, Function<String, Optional<byte[]>> files, String origin) {
        SourceCitations c = new SourceCitations(files, origin);
        c.run(b);
        return c.out;
    }

    private void run(Board b) {
        Map<String, SourceDocument> declared = new HashMap<>();
        for (SourceDocument d : b.sources()) {
            declared.put(d.file(), d);
            Optional<byte[]> data = files.apply(d.file());
            if (data.isEmpty() && d.external()) {
                out.add(Problem.note(origin, "fuente externa no incluida: " + d.file()
                        + "; sus citas no se comprueban (cómo obtenerla: boards/sources/SOURCES.md)"));
                continue;
            }
            if (data.isEmpty()) {
                out.add(Problem.error(origin, "fuente declarada pero no encontrada: " + d.file()));
                continue;
            }
            String sha = sha256(data.get());
            if (!sha.equalsIgnoreCase(d.sha256())) {
                out.add(Problem.error(origin, "el SHA-256 de " + d.file() + " no coincide (es " + sha
                        + "); la fuente cambió desde que se citó"));
            }
        }

        fact(b.board().name(), "board.name", declared, true);
        fact(b.board().manufacturer(), "board.manufacturer", declared, true);
        fact(b.board().revision(), "board.revision", declared, true);
        fact(b.fpga().vendor(), "fpga.vendor", declared, true);
        fact(b.fpga().family(), "fpga.family", declared, true);
        fact(b.fpga().device(), "fpga.device", declared, true);
        fact(b.fpga().pkg(), "fpga.package", declared, true);
        fact(b.fpga().speedGrade(), "fpga.speed_grade", declared, true);
        fact(b.fpga().part(), "fpga.part", declared, true);

        for (Clock c : b.clocks()) {
            pin(c.pin(), c.id(), declared);
            frequency(c, declared);
        }
        for (Resource r : b.resources()) {
            // dirección, polaridad y pull se citan por la sección del documento;
            // su valor no aparece literalmente, así que solo se comprueba que la cita exista
            fact(r.direction(), r.id() + ".direction", declared, false);
            fact(r.activeLevel(), r.id() + ".active_level", declared, false);
            fact(r.pull(), r.id() + ".pull", declared, false);
            for (PinSpec p : r.pins()) {
                pin(p, p.label(r.id()), declared);
            }
        }
    }

    private void fact(Fact<?> f, String what, Map<String, SourceDocument> declared, boolean valueMustAppear) {
        if (f == null || !f.trusted()) {
            return;
        }
        Optional<String> text = cited(f.source(), what, declared);
        if (text.isPresent() && valueMustAppear) {
            String v = String.valueOf(f.value()).toLowerCase(Locale.ROOT);
            if (!text.get().toLowerCase(Locale.ROOT).contains(v)) {
                out.add(Problem.error(origin, what + ": la línea citada (" + f.source() + ") no contiene '"
                        + f.value() + "'"));
            }
        }
    }

    private void pin(PinSpec p, String what, Map<String, SourceDocument> declared) {
        if (p == null || !p.trusted()) {
            return;
        }
        Optional<String> text = cited(p.source(), what, declared);
        if (text.isEmpty()) {
            return;
        }
        String t = text.get();
        if (!containsToken(t, p.pin())) {
            out.add(Problem.error(origin, what + ": la línea citada (" + p.source() + ") no contiene el pin "
                    + p.pin()));
        }
        if (!containsToken(t, p.ioStandard())) {
            out.add(Problem.error(origin, what + ": la línea citada (" + p.source() + ") no contiene el estándar "
                    + p.ioStandard()));
        }
    }

    private void frequency(Clock c, Map<String, SourceDocument> declared) {
        Fact<Long> f = c.frequencyHz();
        if (f == null || !f.trusted()) {
            return;
        }
        Optional<String> text = cited(f.source(), c.id() + ".frequency_hz", declared);
        if (text.isEmpty()) {
            return;
        }
        Matcher m = PERIOD.matcher(text.get());
        Matcher a = FREQ_ATTR.matcher(text.get());
        Matcher lx = LITEX_PERIOD.matcher(text.get());
        boolean ok;
        if (lx.find()) {
            double ns = Double.parseDouble(lx.group(1).replace("_", ""));
            if (lx.group(2) != null) {
                ns /= Double.parseDouble(lx.group(2).replace("_", ""));
            }
            ok = ns > 0 && Math.abs(1e9 / ns - f.value()) <= f.value() * 1e-4;
        } else if (m.find()) {
            double hz = 1e9 / Double.parseDouble(m.group(1));
            // los periodos se escriben redondeados (83.333 ns para 12 MHz): tolerancia del 0,01 %
            ok = Math.abs(hz - f.value()) <= f.value() * 1e-4;
        } else if (a.find()) {
            ok = Long.parseLong(a.group(1)) == f.value();
        } else {
            ok = false;
        }
        if (!ok) {
            out.add(Problem.error(origin, c.id() + ".frequency_hz: la línea citada (" + f.source()
                    + ") no respalda " + f.value() + " Hz"));
        }
    }

    /** Texto de las líneas citadas, o vacío (con el error ya registrado) si la cita no es válida. */
    private Optional<String> cited(String source, String what, Map<String, SourceDocument> declared) {
        if (source == null) {
            out.add(Problem.error(origin, what + ": dato de confianza sin 'source'"));
            return Optional.empty();
        }
        Matcher m = CITATION.matcher(source.strip());
        if (!m.matches()) {
            out.add(Problem.warning(origin, what + ": la cita '" + source
                    + "' no es archivo:línea y no se puede comprobar automáticamente"));
            return Optional.empty();
        }
        String file = m.group("file");
        if (!declared.containsKey(file)) {
            out.add(Problem.error(origin, what + ": cita " + file + ", que no está en 'sources'"));
            return Optional.empty();
        }
        List<String> lines = lines(file);
        if (lines == null) {
            return Optional.empty();   // ya se informó que el archivo no está
        }
        StringBuilder sb = new StringBuilder();
        for (String n : m.group("lines").split(",")) {
            int i = Integer.parseInt(n);
            if (i < 1 || i > lines.size()) {
                out.add(Problem.error(origin, what + ": " + file + " no tiene línea " + i));
                return Optional.empty();
            }
            sb.append(lines.get(i - 1)).append('\n');
        }
        return Optional.of(sb.toString());
    }

    private List<String> lines(String file) {
        return cache.computeIfAbsent(file, f -> files.apply(f)
                .map(b -> new String(b, StandardCharsets.UTF_8).lines().toList())
                .orElse(null));
    }

    private static boolean containsToken(String text, String token) {
        return Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(token) + "(?![A-Za-z0-9_])",
                Pattern.CASE_INSENSITIVE).matcher(text).find();
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
