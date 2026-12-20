package com.vhdllearn.ufbr.litex;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.board.SourceCitations;
import com.vhdllearn.ufbr.importer.Importer;
import com.vhdllearn.ufbr.importer.XdcImporter;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Board.SourceDocument;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Enums.ActiveLevel;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.Fpga;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import com.vhdllearn.ufbr.litex.Py.Call;
import com.vhdllearn.ufbr.litex.Py.Num;
import com.vhdllearn.ufbr.litex.Py.Seq;
import com.vhdllearn.ufbr.litex.Py.Str;
import com.vhdllearn.ufbr.litex.Py.Value;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Importa una plataforma de <a href="https://github.com/litex-hub/litex-boards">LiteX-boards</a>
 * ({@code litex_boards/platforms/*.py}) al modelo neutral {@link Board}.
 *
 * <p>Lee el archivo con {@link Py} (sin ejecutar Python) y toma:
 * <ul>
 *   <li>el part del constructor de la plataforma
 *       ({@code Xilinx7SeriesPlatform.__init__(self, "xc7z020clg400-1", _io, ...)});
 *       si depende de un parámetro ({@code variant="a7-35"}), cada valor posible
 *       es una variante;</li>
 *   <li>la lista {@code _io}: cada {@code ("user_led", 0, Pins("R14"), IOStandard("LVCMOS33"))}
 *       es un pin {@code documented} citado con las líneas donde aparecen el pin y su estándar;</li>
 *   <li>los conectores ({@code "pmoda:0"}), que se resuelven con {@code _connectors}
 *       citando también la línea del conector;</li>
 *   <li>el reloj por defecto ({@code default_clk_name}, {@code default_clk_period}) y los
 *       {@code add_period_constraint}.</li>
 * </ul>
 *
 * <p>LiteX no dice la dirección, la polaridad ni el pull: la dirección sale de la
 * clase del recurso, igual que con el XDC ({@code user_led} → salida), y el sufijo
 * {@code _n} (convención de LiteX para "activo a nivel bajo") queda {@code inferred}.
 */
public final class LitexImporter implements Importer {

    @Override
    public String id() {
        return "litex";
    }

    @Override
    public String description() {
        return "plataforma de LiteX-boards (.py)";
    }

    @Override
    public boolean accepts(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".py");
    }

    @Override
    public Result importFrom(Request request) throws IOException {
        String text = Files.readString(request.file(), StandardCharsets.UTF_8);
        return importSource(text, request.file().getFileName().toString(), request.boardId(), request.citeAs(),
                request.url(), null);
    }

    /** Resumen de una plataforma sin construir la tarjeta: lo que necesita el catálogo. */
    public record Summary(String part, String variantParam, List<String> variants, String defaultVariant) {
    }

    /** Lee el part y las variantes, o vacío si el archivo no describe una plataforma. */
    public static Optional<Summary> summarize(String text) {
        Py.Module m = Py.parse(text);
        Platform p = Platform.find(m);
        if (p == null) {
            return Optional.empty();
        }
        Eval ev = new Eval(m, p.init, Map.of());
        Optional<String> part = ev.string(p.partArg());
        if (part.isEmpty()) {
            return Optional.empty();
        }
        Variants v = Variants.of(m, p);
        return Optional.of(new Summary(part.get(), v.param, v.values, v.defaultValue));
    }

    /**
     * @param variant valor del parámetro de variante ({@code a7-100}), o {@code null} para el de por defecto
     */
    public Result importSource(String text, String fileName, String boardId, String citeAs, String url,
                               String variant) {
        return new Run(text, fileName, boardId, citeAs, url, variant).build();
    }

    // ------------------------------------------------------------------ plataforma

    /** La clase {@code Platform} del archivo y la llamada a su constructor base. */
    record Platform(Py.ClassDef cls, Py.Function init, Call ctor, int ctorLine) {

        static Platform find(Py.Module m) {
            Py.ClassDef cls = m.classes.get("Platform");
            if (cls == null) {
                cls = m.classes.values().stream()
                        .filter(c -> c.bases.stream().anyMatch(b -> b.endsWith("Platform")))
                        .findFirst().orElse(null);
            }
            if (cls == null) {
                return null;
            }
            Py.Function init = cls.methods.get("__init__");
            if (init == null) {
                return null;
            }
            for (Py.CallStmt cs : init.calls) {
                String f = cs.call().func();
                if (f.endsWith("Platform.__init__") || f.equals("super().__init__")) {
                    return new Platform(cls, init, cs.call(), cs.line());
                }
            }
            return null;
        }

        boolean viaSuper() {
            return ctor.func().equals("super().__init__");
        }

        /** Posición del primer argumento real (sin {@code self}). */
        private int base() {
            return viaSuper() ? 0 : 1;
        }

        Value arg(int i, String kw) {
            Value v = ctor.kwargs().get(kw);
            if (v != null) {
                return v;
            }
            int k = base() + i;
            return k < ctor.args().size() ? ctor.args().get(k) : null;
        }

        Value partArg() {
            return arg(0, "device");
        }

        Value ioArg() {
            return arg(1, "io");
        }

        Value connectorsArg() {
            return arg(2, "connectors");
        }

        /** Clase base llamada ({@code Xilinx7SeriesPlatform}). */
        String baseClass() {
            if (!viaSuper()) {
                String f = ctor.func();
                return f.substring(0, f.length() - ".__init__".length());
            }
            return cls.bases.isEmpty() ? "" : cls.bases.getFirst();
        }
    }

    /** Parámetro del {@code __init__} que cambia el part, con sus valores posibles. */
    record Variants(String param, List<String> values, String defaultValue) {
        static final Variants NONE = new Variants(null, List.of(), null);

        static Variants of(Py.Module m, Platform p) {
            for (Py.Param prm : p.init.params) {
                if (!(prm.defaultValue() instanceof Str def)) {
                    continue;
                }
                List<String> choices = new ArrayList<>();
                for (Py.AssertIn a : p.init.asserts) {
                    if (a.name().equals(prm.name()) && a.choices() instanceof Seq s) {
                        s.items().forEach(i -> {
                            if (i instanceof Str x) {
                                choices.add(x.text());
                            }
                        });
                    }
                }
                if (choices.isEmpty()) {
                    for (Py.Assign a : p.init.assigns) {
                        if (a.value() instanceof Py.Sub sub && sub.index() instanceof Py.Name n
                                && n.name().equals(prm.name()) && sub.target() instanceof Py.Dict d) {
                            d.keys().forEach(k -> {
                                if (k instanceof Str x) {
                                    choices.add(x.text());
                                }
                            });
                        }
                    }
                }
                if (choices.size() < 2) {
                    continue;
                }
                // solo cuenta si de verdad cambia el part
                Set<String> parts = new HashSet<>();
                for (String c : choices) {
                    new Eval(m, p.init, Map.of(prm.name(), new Str(c, 0))).string(p.partArg()).ifPresent(parts::add);
                }
                if (parts.size() > 1) {
                    return new Variants(prm.name(), List.copyOf(choices), def.text());
                }
            }
            return NONE;
        }
    }

    // ------------------------------------------------------------------ evaluación

    /** Resuelve nombres y operaciones sencillas, sin ejecutar código. */
    static final class Eval {
        private final Py.Module m;
        private final Py.Function init;
        private final Map<String, Value> overrides;
        /** Líneas de las asignaciones atravesadas al resolver (para citar un part calculado). */
        final Set<Integer> touched = new TreeSet<>();

        Eval(Py.Module m, Py.Function init, Map<String, Value> overrides) {
            this.m = m;
            this.init = init;
            this.overrides = overrides;
        }

        Value resolve(Value v) {
            return resolve(v, 0);
        }

        private Value resolve(Value v, int depth) {
            if (v == null) {
                return new Py.Opaque("falta el valor", 0);
            }
            if (depth > 30) {
                return new Py.Opaque("referencias demasiado anidadas", v.line());
            }
            switch (v) {
                case Py.Name n -> {
                    return name(n, depth);
                }
                case Py.Bin b -> {
                    Value l = resolve(b.left(), depth + 1);
                    Value r = resolve(b.right(), depth + 1);
                    if (b.op().equals("+") && l instanceof Seq a && r instanceof Seq c) {
                        List<Value> all = new ArrayList<>(a.items());
                        all.addAll(c.items());
                        return new Seq(all, false, a.line());
                    }
                    if (b.op().equals("+") && l instanceof Str a && r instanceof Str c) {
                        List<Integer> lines = new ArrayList<>(a.lines());
                        lines.addAll(c.lines());
                        return new Str(a.text() + c.text(), a.line(), lines.stream().distinct().toList());
                    }
                    if (l instanceof Num a && r instanceof Num c) {
                        double x = switch (b.op()) {
                            case "+" -> a.value() + c.value();
                            case "-" -> a.value() - c.value();
                            case "*" -> a.value() * c.value();
                            case "/" -> a.value() / c.value();
                            case "**" -> Math.pow(a.value(), c.value());
                            default -> Double.NaN;
                        };
                        if (!Double.isNaN(x)) {
                            return new Num(x, String.valueOf(x), b.line());
                        }
                    }
                    return new Py.Opaque("operación '" + b.op() + "' no evaluable", b.line());
                }
                case Py.Sub s -> {
                    Value t = resolve(s.target(), depth + 1);
                    Value k = resolve(s.index(), depth + 1);
                    if (t instanceof Py.Dict d && k instanceof Str key) {
                        for (int i = 0; i < d.keys().size(); i++) {
                            if (d.keys().get(i) instanceof Str dk && dk.text().equals(key.text())) {
                                touched.add(d.values().get(i).line());
                                return resolve(d.values().get(i), depth + 1);
                            }
                        }
                    }
                    return new Py.Opaque("subíndice no evaluable", s.line());
                }
                case Py.FStr f -> {
                    StringBuilder sb = new StringBuilder();
                    for (Object part : f.parts()) {
                        if (part instanceof String lit) {
                            sb.append(lit);
                        } else {
                            Value pv = resolve((Value) part, depth + 1);
                            if (!(pv instanceof Str ps)) {
                                return new Py.Opaque("f-string con un valor desconocido", f.line());
                            }
                            sb.append(ps.text());
                        }
                    }
                    return new Str(sb.toString(), f.line());
                }
                default -> {
                    return v;
                }
            }
        }

        private Value name(Py.Name n, int depth) {
            Value o = overrides.get(n.name());
            if (o != null) {
                return o;
            }
            if (init != null) {
                Py.Assign local = null;
                for (Py.Assign a : init.assigns) {
                    if (a.name().equals(n.name()) && !a.augmented() && a.line() < n.line()) {
                        local = a;
                    }
                }
                if (local != null) {
                    touched.add(local.line());
                    return resolve(local.value(), depth + 1);
                }
                Value def = init.paramDefault(n.name());
                if (def != null) {
                    touched.add(init.line);
                    return resolve(def, depth + 1);
                }
            }
            Py.Assign g = m.global(n.name());
            if (g == null) {
                return new Py.Opaque("nombre desconocido '" + n.name() + "'", n.line());
            }
            Value v = resolve(g.value(), depth + 1);
            for (Py.Assign aug : m.augmentations(n.name())) {
                Value extra = resolve(aug.value(), depth + 1);
                if (v instanceof Seq a && extra instanceof Seq b) {
                    List<Value> all = new ArrayList<>(a.items());
                    all.addAll(b.items());
                    v = new Seq(all, false, a.line());
                }
            }
            return v;
        }

        Optional<String> string(Value v) {
            return resolve(v) instanceof Str s ? Optional.of(s.text()) : Optional.empty();
        }

        Optional<Double> number(Value v) {
            return resolve(v) instanceof Num n ? Optional.of(n.value()) : Optional.empty();
        }
    }

    // ------------------------------------------------------------------ importación

    /** Un pin leído: nombre, estándar y líneas que lo respaldan. */
    private record PinRec(String pin, String ioStandard, Set<Integer> lines) {
    }

    /** Una entrada de {@code _io}: {@code ("user_led", 0, ...)}. */
    private static final class Entry {
        final String name;
        final int number;
        final int line;
        /** Pines sin subseñal. */
        final List<PinRec> pins = new ArrayList<>();
        /** Subseñal → pines. */
        final Map<String, List<PinRec>> subs = new LinkedHashMap<>();
        boolean inverted;
        int invertedLine;

        Entry(String name, int number, int line) {
            this.name = name;
            this.number = number;
            this.line = line;
        }
    }

    private static final Pattern CLOCK_NAME = Pattern.compile("^(sys_?)?clk(_?\\d+(m(hz)?)?)?$|^clk_?\\d+.*$|^sysclk$");
    private static final Pattern CLOCK_MHZ = Pattern.compile("^clk_?(\\d+)(m(hz)?)?$");
    private static final Pattern PIN_TOKEN = Pattern.compile("^[A-Za-z0-9_]+$");
    /** Estándares de E/S: {@code LVCMOS33}, y en Intel también {@code 3.3-V LVTTL}. */
    private static final Pattern IO_STD = Pattern.compile("^[A-Za-z0-9_][A-Za-z0-9_. -]*$");

    private final class Run {
        final String text;
        final String fileName;
        final String boardId;
        final String citeAs;
        final String url;
        final String variant;
        final List<Problem> issues = new ArrayList<>();
        final Map<String, Map<String, ConnPin>> connectors = new LinkedHashMap<>();
        Py.Module m;
        Platform p;
        Eval ev;

        Run(String text, String fileName, String boardId, String citeAs, String url, String variant) {
            this.text = text;
            this.fileName = fileName;
            this.boardId = boardId;
            this.citeAs = citeAs;
            this.url = url;
            this.variant = variant;
        }

        String at(int line) {
            return citeAs + ":" + line;
        }

        String cite(Set<Integer> lines) {
            return citeAs + ":" + lines.stream().sorted().map(String::valueOf).collect(Collectors.joining(","));
        }

        Result build() {
            m = Py.parse(text);
            p = Platform.find(m);
            String why = "no aparece en " + fileName;
            if (p == null) {
                issues.add(Problem.error(citeAs, "no se encontró la clase Platform con su llamada al constructor "
                        + "de la plataforma (XxxPlatform.__init__(self, \"<part>\", _io, ...))"));
                Board empty = new Board(Board.SCHEMA_VERSION, boardId, info(), unknownFpga(why), List.of(), List.of(),
                        List.of(source()));
                return new Result(empty, issues);
            }
            Variants vs = Variants.of(m, p);
            Map<String, Value> over = new LinkedHashMap<>();
            if (variant != null) {
                if (vs.param() == null) {
                    issues.add(Problem.error(citeAs, "la plataforma no tiene variantes; se ignora '" + variant + "'"));
                } else if (!vs.values().contains(variant)) {
                    issues.add(Problem.error(citeAs, "variante desconocida '" + variant + "'; hay: "
                            + String.join(", ", vs.values())));
                } else {
                    over.put(vs.param(), new Str(variant, p.init.line));
                }
            }
            ev = new Eval(m, p.init, over);
            Fpga fpga = fpga();
            readConnectors();
            List<Entry> entries = new ArrayList<>();
            readIo(p.ioArg(), entries, "la lista de E/S del constructor");
            for (Py.CallStmt cs : p.init.calls) {
                if (cs.call().func().equals("self.add_extension") && !cs.call().args().isEmpty()) {
                    Value ext = ev.resolve(cs.call().args().getFirst());
                    if (ext instanceof Seq) {
                        readIo(cs.call().args().getFirst(), entries, "add_extension (línea " + cs.line() + ")");
                    } else {
                        issues.add(Problem.note(at(cs.line()), "extensión no importada ("
                                + describe(cs.call().args().getFirst()) + ")"));
                    }
                }
            }
            for (Map.Entry<Integer, String> s : m.skipped.entrySet()) {
                issues.add(Problem.note(at(s.getKey()), "sentencia no leída: " + s.getValue()));
            }
            List<Clock> clocks = new ArrayList<>();
            List<Resource> resources = new ArrayList<>();
            group(entries, clocks, resources);
            dropConflictingStandards(clocks, resources);
            Board b = new Board(Board.SCHEMA_VERSION, boardId, info(), fpga, clocks, resources, List.of(source()));
            return new Result(b, issues);
        }

        SourceDocument source() {
            return new SourceDocument(citeAs, url != null ? url : "desconocida (complétala)",
                    SourceCitations.sha256(text.getBytes(StandardCharsets.UTF_8)),
                    "plataforma de LiteX-boards (comunidad, licencia BSD-2-Clause) importada con UFBR");
        }

        Board.Info info() {
            String stem = fileName.replaceFirst("\\.py$", "");
            String name = stem.replace('_', ' ') + (variant != null ? " (" + variant + ")" : "");
            return new Board.Info(new Fact<>(name, Confidence.INFERRED, "nombre del archivo " + fileName),
                    Fact.unknown("LiteX no lo indica"), Fact.unknown("LiteX no lo indica"));
        }

        Fpga unknownFpga(String why) {
            return new Fpga(Fact.unknown(why), Fact.unknown(why), Fact.unknown(why), Fact.unknown(why),
                    Fact.unknown(why), Fact.unknown(why));
        }

        // ---------------------------------------------------------- FPGA

        Fpga fpga() {
            Value raw = p.partArg();
            ev.touched.clear();
            Value v = ev.resolve(raw);
            if (!(v instanceof Str s)) {
                issues.add(Problem.error(at(p.ctorLine()), "no se pudo saber el part ("
                        + describe(v) + ")"));
                return unknownFpga("no se pudo evaluar el part del constructor");
            }
            String part = s.text();
            // literal en la línea del constructor → documented; calculado → inferred con las líneas usadas
            boolean literal = raw instanceof Str;
            Set<Integer> lines = new TreeSet<>(ev.touched);
            lines.add(p.ctorLine());
            String src = literal ? at(s.line()) : cite(lines);
            Fact<String> partFact = literal ? Fact.documented(part, src)
                    : new Fact<>(part, Confidence.INFERRED, "calculado a partir de " + cite(lines));
            String vendor = vendorOf(p.baseClass());
            Fact<String> vendorFact = vendor == null ? Fact.unknown("clase base " + p.baseClass())
                    : p.baseClass().toLowerCase(Locale.ROOT).contains(vendor)
                    && p.ctorLine() > 0 && !p.viaSuper()
                    ? Fact.documented(vendor, at(p.ctorLine()))
                    : new Fact<>(vendor, Confidence.INFERRED, "clase base " + p.baseClass());
            PartSplit ps = PartSplit.of(vendor, part, gowinDeviceName());
            Fact<String> device = fact(ps.device(), literal, src, "parte del part " + part);
            Fact<String> pkg = fact(ps.pkg(), literal, src, "parte del part " + part);
            Fact<String> speed = fact(ps.speed(), literal, src, "parte del part " + part);
            Fact<String> family = ps.family() == null ? Fact.unknown("no se deduce de " + part)
                    : new Fact<>(ps.family(), Confidence.INFERRED, "deducido del prefijo de " + part);
            return new Fpga(vendorFact, family, device, pkg, speed, partFact);
        }

        /** Gowin: {@code devicename="GW1NR-9C"} es el nombre que usan las herramientas. */
        String gowinDeviceName() {
            Value dn = p.ctor().kwargs().get("devicename");
            return dn == null ? null : ev.string(dn).orElse(null);
        }

        Fact<String> fact(String value, boolean literal, String src, String why) {
            if (value == null) {
                return Fact.unknown("no se deduce del part");
            }
            // el valor tiene que aparecer literalmente en la línea citada para ser documented
            if (literal && text.lines().skip(Long.parseLong(src.substring(src.lastIndexOf(':') + 1)) - 1)
                    .findFirst().orElse("").toLowerCase(Locale.ROOT).contains(value.toLowerCase(Locale.ROOT))) {
                return Fact.documented(value, src);
            }
            return new Fact<>(value, Confidence.INFERRED, why);
        }

        // ---------------------------------------------------------- conectores

        record ConnPin(String pin, int line) {
        }

        void readConnectors() {
            Value c = p.connectorsArg();
            if (c == null) {
                Py.Assign g = m.global("_connectors");
                if (g == null) {
                    return;
                }
                c = new Py.Name("_connectors", Integer.MAX_VALUE);
            }
            Value v = ev.resolve(c);
            if (!(v instanceof Seq s)) {
                issues.add(Problem.note(citeAs, "no se pudieron leer los conectores (" + describe(v) + ")"));
                return;
            }
            for (Value item : s.items()) {
                if (!(ev.resolve(item) instanceof Seq t) || t.items().size() < 2
                        || !(ev.resolve(t.items().get(0)) instanceof Str name)) {
                    continue;
                }
                Map<String, ConnPin> pins = new LinkedHashMap<>();
                Value body = ev.resolve(t.items().get(1));
                if (body instanceof Str str) {
                    String[] tok = str.text().trim().split("\\s+");
                    int line = str.lines().size() == 1 ? str.line() : -1;
                    for (int i = 0; i < tok.length; i++) {
                        pins.put(String.valueOf(i), new ConnPin(tok[i], line >= 0 ? line
                                : lineOf(tok[i], str.lines())));
                    }
                } else if (body instanceof Py.Dict d) {
                    for (int i = 0; i < d.keys().size(); i++) {
                        if (ev.resolve(d.keys().get(i)) instanceof Str k && ev.resolve(d.values().get(i)) instanceof Str pv) {
                            pins.put(k.text(), new ConnPin(pv.text().trim(), pv.line()));
                        }
                    }
                } else {
                    continue;
                }
                connectors.put(name.text(), pins);
            }
        }

        /** Línea (de las dadas) donde aparece el token, o la primera. */
        int lineOf(String token, List<Integer> lines) {
            List<String> all = text.lines().toList();
            Pattern tp = Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(token) + "(?![A-Za-z0-9_])");
            for (int l : lines) {
                if (l >= 1 && l <= all.size() && tp.matcher(all.get(l - 1)).find()) {
                    return l;
                }
            }
            return lines.getFirst();
        }

        // ---------------------------------------------------------- E/S

        void readIo(Value raw, List<Entry> out, String what) {
            Value v = ev.resolve(raw);
            if (!(v instanceof Seq list)) {
                issues.add(Problem.error(raw == null ? citeAs : at(raw.line()), "no se pudo leer " + what + " ("
                        + describe(v) + ")"));
                return;
            }
            for (Value item : list.items()) {
                Value iv = ev.resolve(item);
                if (!(iv instanceof Seq t) || t.items().size() < 2) {
                    issues.add(Problem.warning(at(item.line()), "entrada de E/S no reconocida (" + describe(iv) + ")"));
                    continue;
                }
                Value nv = ev.resolve(t.items().get(0));
                Value numv = ev.resolve(t.items().get(1));
                if (!(nv instanceof Str name) || !(numv instanceof Num num)) {
                    issues.add(Problem.warning(at(t.line()), "entrada de E/S sin nombre y número"));
                    continue;
                }
                Entry e = new Entry(name.text(), (int) num.value(), t.line());
                Str io = null;
                List<Value> rest = t.items().subList(2, t.items().size());
                for (Value c : rest) {
                    if (ev.resolve(c) instanceof Call call && call.func().equals("IOStandard")) {
                        io = firstStr(call);
                    }
                }
                for (Value c : rest) {
                    Value cv = ev.resolve(c);
                    if (!(cv instanceof Call call)) {
                        continue;
                    }
                    switch (call.func()) {
                        case "Pins" -> e.pins.addAll(pins(call, io, e));
                        case "Subsignal" -> subsignal(call, io, e);
                        case "Inverted" -> {
                            e.inverted = true;
                            e.invertedLine = call.line();
                        }
                        default -> {
                        }
                    }
                }
                if (e.pins.isEmpty() && e.subs.isEmpty()) {
                    continue;      // p. ej. Pins(1) de los puertos virtuales del PS7
                }
                out.add(e);
            }
        }

        void subsignal(Call call, Str parentIo, Entry e) {
            if (call.args().isEmpty() || !(ev.resolve(call.args().getFirst()) instanceof Str sn)) {
                return;
            }
            Str io = parentIo;
            for (Value c : call.args()) {
                if (ev.resolve(c) instanceof Call sc && sc.func().equals("IOStandard")) {
                    io = firstStr(sc);
                }
            }
            List<PinRec> pins = new ArrayList<>();
            for (Value c : call.args()) {
                if (ev.resolve(c) instanceof Call sc) {
                    if (sc.func().equals("Pins")) {
                        pins.addAll(pins(sc, io, e));
                    } else if (sc.func().equals("Inverted")) {
                        e.inverted = true;
                        e.invertedLine = sc.line();
                    }
                }
            }
            if (!pins.isEmpty()) {
                e.subs.put(sn.text(), pins);
            }
        }

        Str firstStr(Call c) {
            return !c.args().isEmpty() && ev.resolve(c.args().getFirst()) instanceof Str s ? s : null;
        }

        List<PinRec> pins(Call call, Str io, Entry e) {
            List<PinRec> out = new ArrayList<>();
            for (Value a : call.args()) {
                Value av = ev.resolve(a);
                if (av instanceof Num) {
                    return List.of();        // Pins(n): ancho sin pines físicos
                }
                if (!(av instanceof Str s)) {
                    issues.add(Problem.warning(at(call.line()), "Pins(...) de '" + e.name + "' no evaluable ("
                            + describe(av) + ")"));
                    return List.of();
                }
                for (String tok : s.text().trim().split("\\s+")) {
                    if (tok.isEmpty()) {
                        continue;
                    }
                    Set<Integer> lines = new TreeSet<>();
                    lines.add(s.lines().size() == 1 ? s.line() : lineOf(tok, s.lines()));
                    String pin = tok;
                    int colon = tok.indexOf(':');
                    if (colon > 0) {
                        Map<String, ConnPin> conn = connectors.get(tok.substring(0, colon));
                        ConnPin cp = conn == null ? null : conn.get(tok.substring(colon + 1));
                        if (cp == null || cp.pin().equals("-")) {
                            issues.add(Problem.warning(at(s.line()), "el pin '" + tok + "' de '" + e.name
                                    + "' va a un conector que no se pudo resolver"));
                            pin = null;
                        } else {
                            pin = cp.pin();
                            lines.add(cp.line());
                        }
                    }
                    if (pin != null && !PIN_TOKEN.matcher(pin).matches()) {
                        issues.add(Problem.warning(at(s.line()), "nombre de pin no reconocido '" + pin + "' en '"
                                + e.name + "'"));
                        pin = null;
                    }
                    String std = io == null ? null : io.text();
                    if (std != null && !IO_STD.matcher(std).matches()) {
                        std = null;
                    }
                    if (io != null && std != null) {
                        lines.add(io.lines().size() == 1 ? io.line() : lineOf(std, io.lines()));
                    }
                    out.add(new PinRec(pin, std, lines));
                }
            }
            return out;
        }

        // ---------------------------------------------------------- agrupación

        void group(List<Entry> entries, List<Clock> clocks, List<Resource> resources) {
            String defClk = p.cls.attributes.containsKey("default_clk_name")
                    ? ev.string(p.cls.attributes.get("default_clk_name").value()).orElse(null) : null;
            Map<String, List<Entry>> byName = new LinkedHashMap<>();
            for (Entry e : entries) {
                byName.computeIfAbsent(e.name, k -> new ArrayList<>()).add(e);
            }
            Set<String> used = new HashSet<>();
            for (Map.Entry<String, List<Entry>> g : byName.entrySet()) {
                String name = g.getKey();
                List<Entry> es = g.getValue();
                // números repetidos: la última definición gana (como en LiteX con las extensiones)
                Map<Integer, Entry> byNum = new LinkedHashMap<>();
                es.forEach(e -> byNum.put(e.number, e));
                es = new ArrayList<>(byNum.values());
                es.sort((a, b) -> Integer.compare(a.number, b.number));
                String base = XdcImporter.sanitize(name);

                boolean clockLike = (name.equals(defClk) || CLOCK_NAME.matcher(name.toLowerCase(Locale.ROOT)).matches());
                if (clockLike && es.stream().allMatch(e -> e.subs.isEmpty() && e.pins.size() == 1)) {
                    for (Entry e : es) {
                        String id = e.number == 0 ? base : base + "_" + e.number;
                        if (used.add(id)) {
                            clocks.add(new Clock(id, "(" + name + ", " + e.number + ")",
                                    frequency(name, e.number == 0 && name.equals(defClk)), pinSpec(e.pins.getFirst(), null, null)));
                        }
                    }
                    continue;
                }
                boolean simple = es.stream().allMatch(e -> e.subs.isEmpty() && e.pins.size() == 1);
                boolean contiguous = true;
                for (int i = 0; i < es.size(); i++) {
                    contiguous &= es.get(i).number == i;
                }
                if (simple && contiguous && es.size() > 1) {
                    // ("user_led", 0..n) → vector
                    List<PinSpec> pins = new ArrayList<>();
                    for (Entry e : es) {
                        pins.add(pinSpec(e.pins.getFirst(), e.number, null));
                    }
                    addResource(resources, used, base, name, es, pins);
                    continue;
                }
                for (Entry e : es) {
                    String id = es.size() == 1 && e.number == 0 ? base : base + e.number;
                    List<PinSpec> pins = new ArrayList<>();
                    if (e.subs.isEmpty()) {
                        if (e.pins.size() == 1) {
                            pins.add(pinSpec(e.pins.getFirst(), null, null));
                        } else {
                            for (int i = 0; i < e.pins.size(); i++) {
                                pins.add(pinSpec(e.pins.get(i), i, null));
                            }
                        }
                    } else {
                        if (!e.pins.isEmpty()) {
                            issues.add(Problem.note(at(e.line), "'" + name + "' mezcla Pins y Subsignal; "
                                    + "se importan solo las subseñales"));
                        }
                        Set<String> sigs = new HashSet<>();
                        for (Map.Entry<String, List<PinRec>> s : e.subs.entrySet()) {
                            String sig = s.getKey().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
                            List<PinRec> sp = s.getValue();
                            for (int i = 0; i < sp.size(); i++) {
                                String label = sp.size() == 1 ? sig : sig + i;
                                if (sigs.add(label)) {
                                    pins.add(pinSpec(sp.get(i), null, label));
                                }
                            }
                        }
                    }
                    addResource(resources, used, id, name, List.of(e), pins);
                }
            }
        }

        /**
         * LiteX define a veces el mismo pin con dos estándares (un reloj SMA como LVDS
         * o como LVCMOS, un botón en dos bancos). No se sabe cuál vale para la tarjeta,
         * así que el estándar de ese pin queda desconocido en todos sus usos.
         */
        void dropConflictingStandards(List<Clock> clocks, List<Resource> resources) {
            Map<String, Set<String>> stds = new LinkedHashMap<>();
            java.util.function.Consumer<PinSpec> track = ps -> {
                if (ps.pin() != null && ps.ioStandard() != null) {
                    stds.computeIfAbsent(ps.pin().toUpperCase(Locale.ROOT), k -> new TreeSet<>())
                            .add(ps.ioStandard().toUpperCase(Locale.ROOT));
                }
            };
            clocks.forEach(c -> track.accept(c.pin()));
            resources.forEach(r -> r.pins().forEach(track));
            Set<String> bad = new HashSet<>();
            stds.forEach((pin, s) -> {
                if (s.size() > 1) {
                    bad.add(pin);
                    issues.add(Problem.warning(citeAs, "el pin " + pin + " aparece con varios estándares ("
                            + String.join(", ", s) + "); su estándar queda como unknown"));
                }
            });
            if (bad.isEmpty()) {
                return;
            }
            java.util.function.UnaryOperator<PinSpec> fix = ps -> ps.pin() != null
                    && bad.contains(ps.pin().toUpperCase(Locale.ROOT))
                    ? new PinSpec(ps.index(), ps.signal(), ps.pin(), null, Confidence.UNKNOWN, ps.source()) : ps;
            clocks.replaceAll(c -> new Clock(c.id(), c.description(), c.frequencyHz(), fix.apply(c.pin())));
            resources.replaceAll(r -> new Resource(r.id(), r.kind(), r.description(), r.direction(), r.activeLevel(),
                    r.pull(), r.pins().stream().map(fix).toList()));
        }

        void addResource(List<Resource> out, Set<String> used, String id, String name, List<Entry> es,
                         List<PinSpec> pins) {
            String rid = id;
            for (int k = 2; !used.add(rid); k++) {
                rid = id + "_" + k;
            }
            ResourceKind kind = kindOf(name);
            Entry first = es.getFirst();
            Direction dir = XdcImporter.defaultDirection(kind);
            Fact<Direction> direction = dir != null ? Fact.documented(dir, at(first.line))
                    : Fact.unknown("LiteX no indica la dirección de '" + name + "'");
            Fact<ActiveLevel> active;
            Entry inv = es.stream().filter(e -> e.inverted).findFirst().orElse(null);
            if (inv != null) {
                active = Fact.documented(ActiveLevel.LOW, at(inv.invertedLine));
            } else if (name.toLowerCase(Locale.ROOT).endsWith("_n") && (kind == ResourceKind.LED
                    || kind == ResourceKind.BUTTON || kind == ResourceKind.SWITCH || kind == ResourceKind.RGB_LED)) {
                active = new Fact<>(ActiveLevel.LOW, Confidence.INFERRED,
                        "convención de LiteX: el sufijo _n de '" + name + "' (" + at(first.line) + ") indica activo a nivel bajo");
            } else {
                active = Fact.unknown("LiteX no lo indica");
            }
            out.add(new Resource(rid, kind, "(" + name + ")", direction, active, Fact.unknown("LiteX no lo indica"), pins));
        }

        PinSpec pinSpec(PinRec r, Integer index, String signal) {
            boolean ok = r.pin() != null && r.ioStandard() != null;
            return new PinSpec(index, signal, r.pin(), r.ioStandard(),
                    ok ? Confidence.DOCUMENTED : Confidence.UNKNOWN, cite(r.lines()));
        }

        Fact<Long> frequency(String name, boolean isDefault) {
            if (isDefault && p.cls.attributes.containsKey("default_clk_period")) {
                Py.Assign a = p.cls.attributes.get("default_clk_period");
                Optional<Double> ns = ev.number(a.value());
                if (ns.isPresent() && ns.get() > 0) {
                    return Fact.documented(Math.round(1e9 / ns.get()), at(a.line()));
                }
            }
            for (Py.Function f : p.cls.methods.values()) {
                for (Py.CallStmt cs : f.calls) {
                    Call c = cs.call();
                    if (c.func().equals("self.add_period_constraint") && c.args().size() >= 2
                            && c.args().get(0) instanceof Call req && req.func().equals("self.lookup_request")
                            && !req.args().isEmpty() && ev.resolve(req.args().getFirst()) instanceof Str rn
                            && rn.text().equals(name)) {
                        Optional<Double> ns = ev.number(c.args().get(1));
                        if (ns.isPresent() && ns.get() > 0) {
                            return Fact.documented(Math.round(1e9 / ns.get()), at(cs.line()));
                        }
                    }
                }
            }
            Matcher mm = CLOCK_MHZ.matcher(name.toLowerCase(Locale.ROOT));
            if (mm.matches()) {
                return new Fact<>(Long.parseLong(mm.group(1)) * 1_000_000L, Confidence.INFERRED,
                        "deducido del nombre '" + name + "'");
            }
            return Fact.unknown("LiteX no da la frecuencia de '" + name + "'");
        }
    }

    // ------------------------------------------------------------------ reglas

    static ResourceKind kindOf(String litexName) {
        String n = litexName.toLowerCase(Locale.ROOT).replaceFirst("^user_", "").replaceFirst("_n$", "");
        if (n.matches("rgb_?leds?|leds?_rgb|rgb\\d*")) {
            return ResourceKind.RGB_LED;
        }
        if (n.matches("leds?")) {
            return ResourceKind.LED;
        }
        if (n.matches("btns?|buttons?|keys?|pushbuttons?")) {
            return ResourceKind.BUTTON;
        }
        if (n.matches("sws?|switch(es)?|dip(_?sw(itch)?)?(es)?|dips?")) {
            return ResourceKind.SWITCH;
        }
        if (n.matches("serial|uart\\d*")) {
            return ResourceKind.UART;
        }
        if (n.matches("seven_?seg.*|sevenseg.*|7seg.*|seg7.*")) {
            return ResourceKind.SEVEN_SEGMENT;
        }
        if (n.matches("i2c\\d*")) {
            return ResourceKind.I2C;
        }
        if (n.matches("spi\\d*")) {
            return ResourceKind.SPI;
        }
        if (n.startsWith("audio")) {
            return ResourceKind.AUDIO;
        }
        if (n.matches("(vga|hdmi|dvi|video).*")) {
            return ResourceKind.VIDEO;
        }
        if (n.startsWith("pmod")) {
            return ResourceKind.PMOD;
        }
        if (n.startsWith("gpio")) {
            return ResourceKind.GPIO;
        }
        return ResourceKind.OTHER;
    }

    static String vendorOf(String baseClass) {
        String b = baseClass.toLowerCase(Locale.ROOT);
        if (b.startsWith("xilinx")) {
            return "xilinx";
        }
        if (b.startsWith("lattice")) {
            return "lattice";
        }
        if (b.startsWith("altera") || b.startsWith("intel")) {
            return "altera";
        }
        if (b.startsWith("gowin")) {
            return "gowin";
        }
        if (b.startsWith("efinix")) {
            return "efinix";
        }
        if (b.startsWith("colognechip")) {
            return "colognechip";
        }
        if (b.startsWith("microsemi") || b.startsWith("microchip")) {
            return "microchip";
        }
        if (b.startsWith("quicklogic")) {
            return "quicklogic";
        }
        if (b.startsWith("anlogic")) {
            return "anlogic";
        }
        return null;
    }

    private static String describe(Value v) {
        if (v instanceof Py.Opaque o) {
            return o.why();
        }
        return v == null ? "sin valor" : v.getClass().getSimpleName();
    }
}
