package com.vhdllearn.ufbr.importer;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.board.SourceCitations;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Board.SourceDocument;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.Fpga;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Importa un XDC "master" de tarjeta, como los de Digilent o TUL: todas las
 * líneas comentadas, agrupadas en secciones {@code ## LEDs}, {@code ## Buttons}...
 *
 * <p>Lee tanto líneas comentadas como activas. Cada pin queda
 * {@code documented} con {@code source = archivo:línea}. Un valor
 * {@code <???>} (marca de dato a completar, como en el material del curso)
 * deja ese dato {@code unknown} y genera un aviso con su línea.
 *
 * <p>El XDC no dice la polaridad ni el pull de los recursos: quedan
 * {@code unknown}. La dirección se toma de la clase del recurso que nombra la
 * sección (los LEDs son salidas, los botones entradas...), citando la línea
 * del encabezado. Los comentarios de cada línea (banco, {@code Sch=...}) no se
 * usan: hay archivos oficiales en los que están mal.
 */
public final class XdcImporter implements Importer {

    private static final String PORTS = "\\[get_ports\\s+(?<ports>\\{[^}]*\\}|[^\\]\\s]+)\\s*\\]";
    private static final Pattern DICT = Pattern.compile("^set_property\\s+-dict\\s+\\{(?<props>[^}]*)\\}\\s+" + PORTS);
    private static final Pattern SINGLE = Pattern.compile("^set_property\\s+(?<key>[A-Za-z_]+)\\s+(?<val>\\S+)\\s+" + PORTS);
    private static final Pattern CLOCK = Pattern.compile("^create_clock\\b(?<args>.*?)" + PORTS);
    private static final Pattern PERIOD = Pattern.compile("-period\\s+(\\S+)");
    private static final Pattern PORT_NAME = Pattern.compile("^(?<base>[A-Za-z_][A-Za-z0-9_]*)(?:\\[(?<idx>\\d+)\\])?$");
    /** {@code ## LEDs}, {@code ##Switches}; no {@code ##      continuación} ni {@code ##NOTE:}. */
    private static final Pattern HEADER = Pattern.compile("^##\\s?(?<text>[^\\s#].*?)\\s*$");
    private static final Pattern RGB_CHANNEL = Pattern.compile("^(?<group>.+)_(?<ch>[rgb])$");
    private static final String UNKNOWN_MARK = "???";

    @Override
    public String id() {
        return "xdc";
    }

    @Override
    public String description() {
        return "XDC master de tarjeta (estilo Digilent/TUL)";
    }

    @Override
    public boolean accepts(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".xdc");
    }

    // ------------------------------------------------------------------ análisis

    private record Section(String text, int line) {
    }

    /** Lo que se sabe de un puerto del XDC. */
    private static final class Port {
        final String name;
        final String base;
        final Integer index;
        final Section section;
        String pin;
        String ioStandard;
        boolean pinUnknown;
        boolean ioUnknown;
        final List<Integer> lines = new ArrayList<>();

        Port(String name, String base, Integer index, Section section) {
            this.name = name;
            this.base = base;
            this.index = index;
            this.section = section;
        }
    }

    private record ClockDef(String period, int line) {
    }

    private final class Run {
        final Request req;
        final List<Problem> issues = new ArrayList<>();
        final Map<String, Port> ports = new LinkedHashMap<>();
        final Map<String, ClockDef> clocks = new LinkedHashMap<>();
        Section section = new Section("(sin sección)", 0);
        /** Dentro de un bloque "##NOTE..." de varias líneas, que no abre sección. */
        boolean inNote;

        Run(Request req) {
            this.req = req;
        }

        String at(int line) {
            return req.citeAs() + ":" + line;
        }

        void line(String raw, int n) {
            String t = raw.strip();
            if (t.isEmpty()) {
                inNote = false;       // una línea en blanco cierra la nota
                return;
            }
            String body = t.replaceFirst("^#+\\s*", "");
            if (body.startsWith("set_property") || body.startsWith("create_clock")) {
                inNote = false;
                constraint(body, n);
                return;
            }
            Matcher h = HEADER.matcher(t);
            if (!h.matches()) {
                inNote = t.startsWith("##") && inNote;   // "##      continuación" sigue la nota
                return;
            }
            if (h.group("text").toUpperCase(Locale.ROOT).startsWith("NOTE")) {
                inNote = true;                            // "##Note that ..." y sus líneas siguientes
            } else if (!inNote) {
                section = new Section(h.group("text"), n);
            }
        }

        void constraint(String body, int n) {
            Matcher m;
            if ((m = DICT.matcher(body)).find()) {
                Port p = port(m.group("ports"), n);
                if (p == null) {
                    return;
                }
                String[] tok = m.group("props").trim().split("\\s+");
                if (tok.length % 2 != 0) {
                    issues.add(Problem.warning(at(n), "lista de propiedades incompleta: {" + m.group("props").trim() + "}"));
                }
                for (int i = 0; i + 1 < tok.length; i += 2) {
                    property(p, tok[i], tok[i + 1], n);
                }
            } else if ((m = CLOCK.matcher(body)).find()) {
                String ports = clean(m.group("ports"));
                Matcher per = PERIOD.matcher(m.group("args"));
                String period = per.find() ? per.group(1) : null;
                if (period == null) {
                    issues.add(Problem.warning(at(n), "create_clock sin -period para '" + ports + "'"));
                }
                if (period != null && period.contains(UNKNOWN_MARK)) {
                    issues.add(Problem.warning(at(n), "el periodo de '" + ports + "' es " + period
                            + " → la frecuencia queda como unknown"));
                }
                if (!PORT_NAME.matcher(ports).matches()) {
                    issues.add(Problem.error(at(n), "create_clock sobre un puerto no reconocible ('" + ports
                            + "'); línea ignorada"));
                    return;
                }
                clocks.put(ports, new ClockDef(period, n));
            } else if ((m = SINGLE.matcher(body)).find()) {
                Port p = port(m.group("ports"), n);
                if (p != null) {
                    property(p, m.group("key"), m.group("val"), n);
                }
            } else if (body.contains("get_ports")) {
                issues.add(Problem.warning(at(n), "restricción no reconocida, ignorada: " + body));
            }
            // set_property ... [current_design] y similares no describen pines
        }

        Port port(String rawPorts, int n) {
            String name = clean(rawPorts);
            Matcher pm = PORT_NAME.matcher(name);
            if (!pm.matches()) {
                String why = name.contains(UNKNOWN_MARK) ? "el nombre del puerto es '" + name + "'"
                        : name.contains(" ") ? "varios puertos en una línea ('" + name + "')"
                        : "nombre de puerto no reconocido ('" + name + "')";
                issues.add(Problem.error(at(n), why + "; no se sabe a qué recurso pertenece y se ignora la línea"));
                return null;
            }
            Port p = ports.get(name);
            if (p == null) {
                Integer idx = pm.group("idx") != null ? Integer.valueOf(pm.group("idx")) : null;
                p = new Port(name, pm.group("base"), idx, section);
                ports.put(name, p);
            }
            if (!p.lines.contains(n)) {
                p.lines.add(n);
            }
            return p;
        }

        void property(Port p, String key, String value, int n) {
            boolean unknown = value.contains(UNKNOWN_MARK);
            switch (key.toUpperCase(Locale.ROOT)) {
                case "PACKAGE_PIN", "LOC" -> {
                    if (p.pin != null && !p.pin.equals(value)) {
                        issues.add(Problem.warning(at(n), p.name + " ya tenía el pin " + p.pin + "; se usa " + value));
                    }
                    p.pin = unknown ? null : value;
                    p.pinUnknown = unknown;
                    if (unknown) {
                        issues.add(Problem.warning(at(n), "el pin de " + p.name + " es " + value
                                + " → el pin queda como unknown"));
                    }
                }
                case "IOSTANDARD" -> {
                    p.ioStandard = unknown ? null : value;
                    p.ioUnknown = unknown;
                    if (unknown) {
                        issues.add(Problem.warning(at(n), "el IOSTANDARD de " + p.name + " es " + value
                                + " → el pin queda como unknown"));
                    }
                }
                default -> issues.add(Problem.note(at(n), "propiedad " + key + " de " + p.name
                        + " no se importa en v0.1"));
            }
        }

        // ------------------------------------------------------------ construcción

        Board build() throws IOException {
            List<Clock> clockList = new ArrayList<>();
            for (Map.Entry<String, ClockDef> e : clocks.entrySet()) {
                Port p = ports.remove(e.getKey());
                if (p == null) {
                    issues.add(Problem.error(at(e.getValue().line()), "create_clock sobre '" + e.getKey()
                            + "', que no tiene PACKAGE_PIN; reloj ignorado"));
                    continue;
                }
                clockList.add(new Clock(sanitize(p.name), p.section.text(), frequency(e.getValue(), p.name),
                        pinSpec(p, null, null)));
            }

            // Agrupa los puertos en recursos: led[0..3] → led; led4_r/g/b (en sección RGB) → led4.{r,g,b}
            // Los vectores conservan su nombre; un escalar que choque con un vector se renombra.
            Set<String> vectorIds = new HashSet<>();
            for (Port p : ports.values()) {
                if (p.index != null) {
                    vectorIds.add(sanitize(p.base));
                }
            }
            Map<String, List<Port>> groups = new LinkedHashMap<>();
            for (Port p : ports.values()) {
                String key;
                Matcher rgb = RGB_CHANNEL.matcher(p.base);
                if (p.index != null) {
                    key = sanitize(p.base);
                } else if (kindOf(p.section) == ResourceKind.RGB_LED && rgb.matches()) {
                    key = sanitize(rgb.group("group"));
                } else {
                    key = sanitize(p.name);
                    if (vectorIds.contains(key)) {
                        String renamed = key + "_scalar";
                        issues.add(Problem.warning(at(p.lines.getFirst()), "el puerto escalar '" + p.name
                                + "' choca con el vector " + p.name + "[...]; se importa como '" + renamed + "'"));
                        key = renamed;
                    }
                }
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(p);
            }

            List<Resource> resources = new ArrayList<>();
            for (Map.Entry<String, List<Port>> g : groups.entrySet()) {
                resources.add(resource(g.getKey(), g.getValue()));
            }

            byte[] data = Files.readAllBytes(req.file());
            String fileName = req.file().getFileName().toString();
            String why = "no aparece en " + fileName;
            Board.Info info = new Board.Info(Fact.unknown(why), Fact.unknown(why), Fact.unknown(why));
            Fpga fpga = new Fpga(Fact.unknown(why), Fact.unknown(why), Fact.unknown(why), Fact.unknown(why),
                    Fact.unknown(why), Fact.unknown(why));
            SourceDocument doc = new SourceDocument(req.citeAs(),
                    req.url() != null ? req.url() : "desconocida (complétala)",
                    SourceCitations.sha256(data), "importado de " + fileName + " con 'ufbr import'");
            return new Board(Board.SCHEMA_VERSION, req.boardId(), info, fpga, clockList, resources, List.of(doc));
        }

        Resource resource(String id, List<Port> ports) {
            Section sec = ports.getFirst().section;
            if (ports.stream().anyMatch(p -> p.section != sec)) {
                issues.add(Problem.note(at(sec.line()), "los pines de '" + id + "' están en varias secciones; "
                        + "se usa '" + sec.text() + "'"));
            }
            ResourceKind kind = kindOf(sec);
            List<PinSpec> pins = new ArrayList<>();
            boolean vector = ports.getFirst().index != null;
            boolean composite = !vector && ports.size() > 1;
            for (Port p : ports) {
                String signal = null;
                if (composite) {
                    Matcher rgb = RGB_CHANNEL.matcher(p.base);
                    signal = rgb.matches() ? rgb.group("ch") : sanitize(p.name);
                }
                pins.add(pinSpec(p, vector ? p.index : null, signal));
            }
            if (vector) {
                pins.sort(Comparator.comparing(PinSpec::index));
                int first = pins.getFirst().index();
                for (int i = 0; i < pins.size(); i++) {
                    if (pins.get(i).index() != first + i) {
                        issues.add(Problem.warning(at(ports.getFirst().lines.getFirst()), "el vector '" + id
                                + "' no tiene índices consecutivos (" + first + ".." + (first + pins.size() - 1)
                                + ")"));
                        break;
                    }
                }
            }
            Direction dir = defaultDirection(kind);
            Fact<Direction> direction = dir != null && sec.line() > 0
                    ? Fact.documented(dir, at(sec.line()))
                    : Fact.unknown("la sección '" + sec.text() + "' no permite saber la dirección");
            String noInfo = "el XDC no lo indica";
            return new Resource(id, kind, sec.text(), direction, Fact.unknown(noInfo), Fact.unknown(noInfo), pins);
        }

        PinSpec pinSpec(Port p, Integer index, String signal) {
            if (p.pin == null && !p.pinUnknown) {
                issues.add(Problem.warning(at(p.lines.getFirst()), p.name + " no tiene PACKAGE_PIN"));
            }
            if (p.ioStandard == null && !p.ioUnknown) {
                issues.add(Problem.warning(at(p.lines.getFirst()), p.name + " no tiene IOSTANDARD"));
            }
            boolean ok = p.pin != null && p.ioStandard != null;
            String src = req.citeAs() + ":" + p.lines.stream().sorted().map(String::valueOf)
                    .collect(Collectors.joining(","));
            return new PinSpec(index, signal, p.pin, p.ioStandard, ok ? Confidence.DOCUMENTED : Confidence.UNKNOWN, src);
        }

        Fact<Long> frequency(ClockDef c, String port) {
            if (c.period() == null || c.period().contains(UNKNOWN_MARK)) {
                return new Fact<>(null, Confidence.UNKNOWN, at(c.line()));
            }
            try {
                double ns = Double.parseDouble(c.period());
                if (ns <= 0) {
                    throw new NumberFormatException();
                }
                return Fact.documented(Math.round(1e9 / ns), at(c.line()));
            } catch (NumberFormatException ex) {
                issues.add(Problem.warning(at(c.line()), "periodo no numérico para " + port + ": " + c.period()));
                return new Fact<>(null, Confidence.UNKNOWN, at(c.line()));
            }
        }
    }

    @Override
    public Result importFrom(Request request) throws IOException {
        Run run = new Run(request);
        List<String> lines = Files.readString(request.file(), StandardCharsets.UTF_8).lines().toList();
        for (int i = 0; i < lines.size(); i++) {
            run.line(lines.get(i), i + 1);
        }
        Board b = run.build();
        return new Result(b, run.issues);
    }

    // ------------------------------------------------------------------ reglas

    /** Clase del recurso según el texto del encabezado de sección. */
    static ResourceKind kindOf(Section s) {
        String t = s.text().toLowerCase(Locale.ROOT);
        if (t.contains("rgb")) {
            return ResourceKind.RGB_LED;
        }
        if (t.matches(".*\\b(7|seven)[ -]?seg.*")) {
            return ResourceKind.SEVEN_SEGMENT;
        }
        if (t.matches(".*\\bleds?\\b.*")) {
            return ResourceKind.LED;
        }
        if (t.contains("switch")) {
            return ResourceKind.SWITCH;
        }
        if (t.contains("button")) {
            return ResourceKind.BUTTON;
        }
        if (t.contains("uart") || t.contains("rs232") || t.contains("rs-232")) {
            return ResourceKind.UART;
        }
        if (t.contains("pmod")) {
            return ResourceKind.PMOD;
        }
        if (t.contains("i2c")) {
            return ResourceKind.I2C;
        }
        if (t.matches(".*\\bspi\\b.*")) {
            return ResourceKind.SPI;
        }
        if (t.contains("audio")) {
            return ResourceKind.AUDIO;
        }
        if (t.contains("hdmi") || t.contains("vga") || t.contains("video")) {
            return ResourceKind.VIDEO;
        }
        if (t.contains("analog")) {
            return ResourceKind.OTHER;    // entradas analógicas: solo para el XADC
        }
        if (t.contains("arduino") || t.contains("chipkit") || t.contains("raspberry") || t.contains("gpio")
                || t.contains("digital i/o")) {
            return ResourceKind.GPIO;
        }
        return ResourceKind.OTHER;
    }

    public static Direction defaultDirection(ResourceKind k) {
        return switch (k) {
            case LED, RGB_LED, SEVEN_SEGMENT -> Direction.OUTPUT;
            case BUTTON, SWITCH -> Direction.INPUT;
            case PMOD, GPIO -> Direction.INOUT;
            default -> null;
        };
    }

    private static String clean(String ports) {
        return ports.replace("{", "").replace("}", "").trim().replaceAll("\\s+", " ");
    }

    /** Identificador válido para el modelo: minúsculas, dígitos, '_' y '-'. */
    public static String sanitize(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        return s.isEmpty() || !Character.isLetter(s.charAt(0)) ? "p_" + s : s;
    }
}
