package com.vhdllearn.ufbr.mapping;

import static com.vhdllearn.ufbr.model.Enums.ResourceKind.BUTTON;
import static com.vhdllearn.ufbr.model.Enums.ResourceKind.LED;
import static com.vhdllearn.ufbr.model.Enums.ResourceKind.SWITCH;
import static java.util.Map.entry;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Mapping.Assignment;
import com.vhdllearn.ufbr.mapping.Mapping.Origin;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Decide a qué pin de la tarjeta va cada bit de cada puerto de la entidad superior.
 *
 * <p>Primero mandan las {@link Annotation anotaciones}; sin anotación se
 * aplican estas convenciones, en orden:
 * <ol>
 *   <li>nombre igual a un reloj o recurso de la tarjeta ({@code sysclk}, {@code led}, {@code ja});</li>
 *   <li>{@code clk}, {@code clock}... si la tarjeta tiene un solo reloj;</li>
 *   <li>{@code leds}, {@code switches}, {@code buttons}... si hay un solo recurso de ese tipo;</li>
 *   <li>{@code led0} o {@code led_0} → {@code led[0]} (solo LEDs, interruptores y botones);</li>
 *   <li>{@code led4_r} → {@code led4.r} en un recurso compuesto.</li>
 * </ol>
 *
 * <p>En un vector, el bit {@code i} del puerto va al pin con {@code index: i}.
 * Se rechaza: dos bits sobre el mismo pin físico, una salida de la FPGA sobre
 * un recurso de entrada, y cualquier dato de la tarjeta no confiable (pin,
 * estándar, dirección, frecuencia del reloj) salvo con {@code --allow-unverified}.
 */
public final class Mapper {

    /** @param allowUnverified convierte en avisos los errores por datos no confiables */
    public record Options(boolean allowUnverified) {
    }

    static final Set<String> CLOCK_ALIASES = Set.of("clk", "clock", "sysclk", "sys_clk", "clk_i", "i_clk", "clk_in");
    static final Map<String, ResourceKind> KIND_ALIASES = Map.ofEntries(
            entry("led", LED), entry("leds", LED),
            entry("sw", SWITCH), entry("sws", SWITCH), entry("switch", SWITCH), entry("switches", SWITCH),
            entry("btn", BUTTON), entry("btns", BUTTON), entry("button", BUTTON), entry("buttons", BUTTON));
    private static final Set<ResourceKind> NUMBERED_KINDS = Set.of(LED, SWITCH, BUTTON);
    private static final Pattern NUMBERED = Pattern.compile("([a-z][a-z0-9_]*?)_?(\\d+)");
    private static final Pattern COMPOUND = Pattern.compile("([a-z]\\w*)_([a-z][a-z0-9]*)");
    private static final Pattern INDEXED_SPEC = Pattern.compile("(\\w+)\\[(\\d+)]");
    private static final Pattern SIGNAL_SPEC = Pattern.compile("(\\w+)\\.(\\w+)");

    /** Destino de una conexión. */
    private sealed interface Target {
    }

    private record ClockTarget(Clock clock) implements Target {
    }

    private record ResourceTarget(Resource resource) implements Target {
    }

    private record PinTarget(Resource resource, PinSpec pin) implements Target {
    }

    /** Resultado de buscar un destino: el destino y por qué, o el motivo del fallo. */
    private record Found(Target target, String why, String failure) {
        static Found of(Target t, String why) {
            return new Found(t, why, null);
        }

        static Found fail(String msg) {
            return new Found(null, null, msg);
        }
    }

    private final TopLevel top;
    private final Board board;
    private final String location;
    private final Options options;
    private final Set<Problem> problems = new LinkedHashSet<>();
    private final List<Assignment> assignments = new ArrayList<>();
    private boolean unverified;

    private Mapper(TopLevel top, Board board, String location, Options options) {
        this.top = top;
        this.board = board;
        this.location = location;
        this.options = options;
    }

    /**
     * @param location nombre del archivo VHDL, para los mensajes
     */
    public static Mapping map(TopLevel top, Board board, List<Annotation> annotations, String location,
                              Options options) {
        Mapper m = new Mapper(top, board, location, options);
        m.run(annotations);
        return new Mapping(List.copyOf(m.assignments), List.copyOf(m.problems), m.unverified);
    }

    private String at(int line) {
        return location + ":" + line;
    }

    // ------------------------------------------------------------------ proceso

    private record BitKey(String port, Long index) {
    }

    private void run(List<Annotation> annotations) {
        Map<BitKey, Annotation> bound = bind(annotations);
        for (TopLevel.Port p : top.ports()) {
            String key = p.name().toLowerCase(Locale.ROOT);
            Annotation whole = bound.get(new BitKey(key, null));
            List<Long> indices = p.isVector() ? boxed(p.range().indices()) : List.of();
            boolean anyBit = indices.stream().anyMatch(i -> bound.containsKey(new BitKey(key, i)));
            if (whole != null) {
                Found f = resolveSpec(whole.resource());
                if (f.failure() != null) {
                    error(at(whole.line()), f.failure());
                } else {
                    connectWhole(p, f.target(), Origin.ANNOTATION, "línea " + whole.line(), at(whole.line()));
                }
            } else if (anyBit) {
                List<String> missing = new ArrayList<>();
                for (int k = 0; k < indices.size(); k++) {
                    Annotation a = bound.get(new BitKey(key, indices.get(k)));
                    if (a == null) {
                        missing.add(p.bits().get(k));
                        continue;
                    }
                    Found f = resolveSpec(a.resource());
                    if (f.failure() != null) {
                        error(at(a.line()), f.failure());
                    } else {
                        connectBit(p, p.bits().get(k), f.target(), Origin.ANNOTATION, "línea " + a.line(), at(a.line()));
                    }
                }
                if (!missing.isEmpty()) {
                    error(at(p.line()), "faltan por anotar los bits " + String.join(", ", missing) + " de '"
                            + p.name() + "' (anota cada bit o el puerto entero)");
                }
            } else {
                Found f = convention(p);
                if (f.failure() != null) {
                    error(at(p.line()), f.failure());
                } else {
                    connectWhole(p, f.target(), Origin.CONVENTION, f.why(), at(p.line()));
                }
            }
        }
        checkSharedPins();
    }

    /** Asocia cada anotación a su puerto (o bit), comprobando que exista y no se repita. */
    private Map<BitKey, Annotation> bind(List<Annotation> annotations) {
        Map<BitKey, Annotation> out = new LinkedHashMap<>();
        for (Annotation a : annotations) {
            String where = at(a.line());
            TopLevel.Port p;
            if (a.port() == null) {
                List<TopLevel.Port> same = top.ports().stream().filter(x -> x.line() == a.line()).toList();
                if (same.size() != 1) {
                    error(where, same.isEmpty()
                            ? "anotación ufbr sin port= en una línea sin puerto; usa port=<nombre>"
                            : "anotación ufbr sin port= en una línea con varios puertos ("
                                    + same.stream().map(TopLevel.Port::name).collect(Collectors.joining(", "))
                                    + "); usa port=<nombre>");
                    continue;
                }
                p = same.getFirst();
            } else {
                p = top.port(a.port());
                if (p == null) {
                    error(where, "la anotación nombra el puerto '" + a.port() + "', que no existe en '"
                            + top.entity() + "'");
                    continue;
                }
            }
            if (a.portIndex() != null) {
                if (!p.isVector()) {
                    error(where, "'" + p.name() + "' es de un bit: anótalo sin índice");
                    continue;
                }
                if (!boxed(p.range().indices()).contains(a.portIndex())) {
                    error(where, "'" + p.name() + "' no tiene el bit " + a.portIndex() + " (su rango es "
                            + p.range() + ")");
                    continue;
                }
            }
            String key = p.name().toLowerCase(Locale.ROOT);
            BitKey k = new BitKey(key, a.portIndex());
            if (out.containsKey(k)) {
                error(where, "'" + p.name() + (a.portIndex() == null ? "" : "(" + a.portIndex() + ")")
                        + "' ya está anotado en la línea " + out.get(k).line());
                continue;
            }
            boolean mixes = a.portIndex() == null
                    ? out.keySet().stream().anyMatch(x -> x.port().equals(key))
                    : out.containsKey(new BitKey(key, null));
            if (mixes) {
                error(where, "'" + p.name() + "' se anota entero y por bits a la vez");
                continue;
            }
            out.put(k, a);
        }
        return out;
    }

    // --------------------------------------------------------------- destinos

    /** {@code led}, {@code led[2]}, {@code led4.r} o el id de un reloj. */
    private Found resolveSpec(String spec) {
        Matcher m = INDEXED_SPEC.matcher(spec);
        if (m.matches()) {
            Optional<Resource> r = board.resource(m.group(1));
            if (r.isEmpty()) {
                return Found.fail(noSuchResource(m.group(1)));
            }
            long i = Long.parseLong(m.group(2));
            Optional<PinSpec> pin = r.get().pins().stream()
                    .filter(x -> x.index() != null && x.index() == i).findFirst();
            return pin.map(x -> Found.of(new PinTarget(r.get(), x), spec))
                    .orElseGet(() -> Found.fail("'" + r.get().id() + "' no tiene el pin " + i
                            + describeIndices(r.get())));
        }
        m = SIGNAL_SPEC.matcher(spec);
        if (m.matches()) {
            Optional<Resource> r = board.resource(m.group(1));
            if (r.isEmpty()) {
                return Found.fail(noSuchResource(m.group(1)));
            }
            String sig = m.group(2);
            Optional<PinSpec> pin = r.get().pins().stream().filter(x -> sig.equals(x.signal())).findFirst();
            return pin.map(x -> Found.of(new PinTarget(r.get(), x), spec))
                    .orElseGet(() -> Found.fail("'" + r.get().id() + "' no tiene la señal '" + sig + "'"
                            + signalsOf(r.get())));
        }
        Optional<Clock> c = board.clock(spec);
        if (c.isPresent()) {
            return Found.of(new ClockTarget(c.get()), spec);
        }
        Optional<Resource> r = board.resource(spec);
        return r.map(x -> Found.of(new ResourceTarget(x), spec)).orElseGet(() -> Found.fail(noSuchResource(spec)));
    }

    private Found convention(TopLevel.Port p) {
        String n = p.name().toLowerCase(Locale.ROOT);
        Optional<Clock> c = board.clock(n);
        if (c.isPresent()) {
            return Found.of(new ClockTarget(c.get()), "nombre del reloj");
        }
        Optional<Resource> r = board.resource(n);
        if (r.isPresent()) {
            return Found.of(new ResourceTarget(r.get()), "nombre del recurso");
        }
        if (CLOCK_ALIASES.contains(n)) {
            List<Clock> clocks = board.clocks();
            if (clocks.size() == 1) {
                return Found.of(new ClockTarget(clocks.getFirst()), "'" + n + "' → único reloj");
            }
            return Found.fail(clocks.isEmpty()
                    ? "'" + p.name() + "' parece un reloj, pero " + board.id() + " no tiene ninguno"
                    : "'" + p.name() + "' parece un reloj, pero " + board.id() + " tiene varios ("
                            + clocks.stream().map(Clock::id).collect(Collectors.joining(", "))
                            + "); elige uno: -- ufbr: port=" + p.name() + " resource=<reloj>");
        }
        ResourceKind kind = KIND_ALIASES.get(n);
        if (kind != null) {
            List<Resource> of = ofKind(kind);
            if (of.size() == 1) {
                return Found.of(new ResourceTarget(of.getFirst()), "'" + n + "' → único recurso " + kind.yaml());
            }
            if (of.size() > 1) {
                return Found.fail("'" + p.name() + "' es ambiguo: " + board.id() + " tiene varios recursos "
                        + kind.yaml() + " (" + ids(of) + "); anota cuál: -- ufbr: port=" + p.name()
                        + " resource=<recurso>");
            }
        }
        Matcher m = NUMBERED.matcher(n);
        if (m.matches()) {
            Optional<Resource> base = numberedBase(m.group(1));
            if (base.isPresent()) {
                long i = Long.parseLong(m.group(2));
                Optional<PinSpec> pin = base.get().pins().stream()
                        .filter(x -> x.index() != null && x.index() == i).findFirst();
                if (pin.isPresent()) {
                    return Found.of(new PinTarget(base.get(), pin.get()), "'" + n + "' → " + base.get().id()
                            + "[" + i + "]");
                }
                return Found.fail("'" + p.name() + "' iría a " + base.get().id() + "[" + i + "], pero "
                        + base.get().id() + describeIndices(base.get()).replaceFirst("^ ", " "));
            }
        }
        m = COMPOUND.matcher(n);
        if (m.matches()) {
            Optional<Resource> res = board.resource(m.group(1));
            String sig = m.group(2);
            if (res.isPresent()) {
                Optional<PinSpec> pin = res.get().pins().stream().filter(x -> sig.equals(x.signal())).findFirst();
                if (pin.isPresent()) {
                    return Found.of(new PinTarget(res.get(), pin.get()), "'" + n + "' → " + res.get().id() + "." + sig);
                }
            }
        }
        return Found.fail("no se sabe a qué conectar '" + p.name() + "': llámalo como un recurso de "
                + board.id() + " o anótalo (-- ufbr: port=" + p.name() + " resource=<recurso>). "
                + suggestions(p));
    }

    private Optional<Resource> numberedBase(String base) {
        Optional<Resource> r = board.resource(base);
        if (r.isEmpty() && KIND_ALIASES.containsKey(base)) {
            List<Resource> of = ofKind(KIND_ALIASES.get(base));
            r = of.size() == 1 ? Optional.of(of.getFirst()) : Optional.empty();
        }
        return r.filter(x -> NUMBERED_KINDS.contains(x.kind()) && x.isVector());
    }

    private List<Resource> ofKind(ResourceKind k) {
        return board.resources().stream().filter(r -> r.kind() == k).toList();
    }

    // ------------------------------------------------------------- conexiones

    private void connectWhole(TopLevel.Port p, Target t, Origin origin, String why, String where) {
        switch (t) {
            case ClockTarget ct -> {
                if (p.width() != 1) {
                    error(where, "'" + p.name() + "' es de " + p.width() + " bits y el reloj " + ct.clock().id()
                            + " es un solo pin");
                    return;
                }
                connectBit(p, p.bits().getFirst(), t, origin, why, where);
            }
            case PinTarget pt -> {
                if (p.width() != 1) {
                    error(where, "'" + p.name() + "' es de " + p.width() + " bits y "
                            + pt.pin().label(pt.resource().id()) + " es un solo pin");
                    return;
                }
                connectBit(p, p.bits().getFirst(), t, origin, why, where);
            }
            case ResourceTarget rt -> connectResource(p, rt.resource(), origin, why, where);
        }
    }

    private void connectResource(TopLevel.Port p, Resource r, Origin origin, String why, String where) {
        List<PinSpec> pins = r.pins();
        boolean single = pins.size() == 1 && pins.getFirst().index() == null && pins.getFirst().signal() == null;
        if (single) {
            if (p.width() != 1) {
                error(where, "'" + p.name() + "' es de " + p.width() + " bits y '" + r.id() + "' es un solo pin");
                return;
            }
            connectBit(p, p.bits().getFirst(), new PinTarget(r, pins.getFirst()), origin, why, where);
            return;
        }
        if (!r.isVector()) {
            error(where, "'" + r.id() + "' es un recurso compuesto" + signalsOf(r) + ": conecta cada señal a "
                    + "un puerto de un bit (p. ej. " + r.id() + "_" + pins.getFirst().signal() + ") o anota "
                    + "cada bit (-- ufbr: port=" + p.name() + (p.isVector() ? "(i)" : "") + " resource=" + r.id()
                    + "." + pins.getFirst().signal() + ")");
            return;
        }
        if (!p.isVector()) {
            if (pins.size() == 1) {
                connectBit(p, p.bits().getFirst(), new PinTarget(r, pins.getFirst()), origin, why, where);
                return;
            }
            error(where, "'" + p.name() + "' es de un bit y '" + r.id() + "' tiene " + pins.size()
                    + ": declara " + p.name() + " como std_logic_vector(" + (pins.size() - 1)
                    + " downto 0) o usa un solo pin (" + r.id() + "0, o -- ufbr: port=" + p.name()
                    + " resource=" + r.id() + "[0])");
            return;
        }
        Map<Long, PinSpec> byIndex = new HashMap<>();
        for (PinSpec ps : pins) {
            byIndex.put((long) ps.index(), ps);
        }
        long[] idx = p.range().indices();
        List<Long> missing = new ArrayList<>();
        for (long i : idx) {
            if (!byIndex.containsKey(i)) {
                missing.add(i);
            }
        }
        if (!missing.isEmpty()) {
            error(where, "'" + p.name() + "' (" + p.range() + ") usa índices que '" + r.id() + "' no tiene ("
                    + missing.stream().map(String::valueOf).collect(Collectors.joining(", ")) + ")"
                    + describeIndices(r) + "; el bit i del puerto va al pin con índice i");
            return;
        }
        for (int k = 0; k < idx.length; k++) {
            connectBit(p, p.bits().get(k), new PinTarget(r, byIndex.get(idx[k])), origin, why, where);
        }
        if (idx.length < pins.size()) {
            problems.add(Problem.note(where, "'" + p.name() + "' usa " + idx.length + " de los " + pins.size()
                    + " pines de '" + r.id() + "'"));
        }
    }

    /** Conecta un bit a un destino de un solo pin y comprueba dirección y confianza. */
    private void connectBit(TopLevel.Port p, String bit, Target t, Origin origin, String why, String where) {
        PinSpec pin;
        Clock clock = null;
        Resource res = null;
        String label;
        switch (t) {
            case ClockTarget ct -> {
                clock = ct.clock();
                pin = clock.pin();
                label = clock.id();
            }
            case PinTarget pt -> {
                res = pt.resource();
                pin = pt.pin();
                label = pin.label(res.id());
            }
            case ResourceTarget rt -> {
                if (rt.resource().pins().size() != 1) {
                    error(where, "'" + rt.resource().id() + "' tiene " + rt.resource().pins().size()
                            + " pines: indica uno (" + rt.resource().id() + "[i] o " + rt.resource().id()
                            + ".señal)");
                    return;
                }
                res = rt.resource();
                pin = res.pins().getFirst();
                label = pin.label(res.id());
            }
        }

        if (pin.pin() == null || pin.ioStandard() == null) {
            error(where, "no se conoce el " + (pin.pin() == null ? "pin" : "estándar de E/S") + " de " + label
                    + (pin.source() == null ? "" : " (" + pin.source() + ")") + ": no se puede usar");
            return;
        }
        if (!pin.trusted()) {
            trust(where, "el pin de " + label + " (" + pin.pin() + ", " + pin.ioStandard() + ") es "
                    + pin.confidence().yaml() + (pin.source() == null ? "" : ": " + pin.source()));
        }
        if (clock != null) {
            if (p.direction() != TopLevel.Direction.IN) {
                error(where, "'" + p.name() + "' va al reloj " + clock.id() + ", así que debe ser de entrada (in)");
            }
            if (!clock.frequencyHz().trusted()) {
                trust(where, "la frecuencia del reloj " + clock.id() + " es " + clock.frequencyHz().confidence().yaml());
            }
        } else {
            checkDirection(p, res, where);
        }
        assignments.add(new Assignment(p, bit, label, pin, clock, origin, why));
    }

    private void checkDirection(TopLevel.Port p, Resource r, String where) {
        Fact<Direction> d = r.direction();
        if (d == null || !d.known()) {
            trust(where, "no se conoce la dirección de '" + r.id() + "', así que no se puede comprobar que '"
                    + p.name() + "' (" + p.direction() + ") sea compatible");
            return;
        }
        if (!d.trusted()) {
            trust(where, "la dirección de '" + r.id() + "' (" + d.value().yaml() + ") es " + d.confidence().yaml()
                    + (d.source() == null ? "" : ": " + d.source()));
        }
        Direction rd = d.value();
        switch (p.direction()) {
            case IN -> {
                if (rd == Direction.OUTPUT) {
                    problems.add(Problem.warning(where, "'" + p.name() + "' es una entrada y '" + r.id()
                            + "' es una salida de la tarjeta: solo leerás lo que valga el pin"));
                }
            }
            case OUT -> {
                if (rd == Direction.INPUT) {
                    error(where, "'" + p.name() + "' es una salida de la FPGA y '" + r.id() + "' es una entrada "
                            + "(" + r.kind().yaml() + "): la FPGA forzaría un pin que ya maneja la tarjeta, lo "
                            + "que puede dañarlo; declara '" + p.name() + "' como in");
                }
            }
            case INOUT -> {
                if (rd != Direction.INOUT) {
                    error(where, "'" + p.name() + "' es inout y '" + r.id() + "' es solo de "
                            + (rd == Direction.INPUT ? "entrada" : "salida"));
                }
            }
        }
    }

    /** Dos bits no pueden ir al mismo pin físico (Pmod A y la cabecera Raspberry Pi comparten pines). */
    private void checkSharedPins() {
        Map<String, List<Assignment>> byPin = new LinkedHashMap<>();
        for (Assignment a : assignments) {
            byPin.computeIfAbsent(a.pin().pin().toUpperCase(Locale.ROOT), k -> new ArrayList<>()).add(a);
        }
        for (Map.Entry<String, List<Assignment>> e : byPin.entrySet()) {
            if (e.getValue().size() > 1) {
                Assignment first = e.getValue().getFirst();
                error(at(first.port().line()), "el pin " + e.getKey() + " lo usarían a la vez "
                        + e.getValue().stream().map(a -> a.bit() + " → " + a.resource())
                                .collect(Collectors.joining(" y ")));
            }
        }
    }

    // -------------------------------------------------------------- mensajes

    private void error(String where, String msg) {
        problems.add(Problem.error(where, msg));
    }

    private void trust(String where, String msg) {
        if (options.allowUnverified()) {
            unverified = true;
            problems.add(Problem.warning(where, msg + " — se usa porque se pidió --allow-unverified"));
        } else {
            error(where, msg + "; UFBR no genera restricciones con datos no confiables "
                    + "(--allow-unverified lo permite, bajo tu responsabilidad)");
        }
    }

    private String noSuchResource(String id) {
        return board.id() + " no tiene ningún recurso ni reloj '" + id + "'. Hay: "
                + board.clocks().stream().map(Clock::id).collect(Collectors.joining(", "))
                + (board.clocks().isEmpty() ? "" : ", ") + ids(board.resources().stream().limit(12).toList())
                + (board.resources().size() > 12 ? "... (ufbr boards show " + board.id() + ")" : "");
    }

    private static String ids(List<Resource> rs) {
        return rs.stream().map(Resource::id).collect(Collectors.joining(", "));
    }

    private static String describeIndices(Resource r) {
        List<Integer> idx = r.pins().stream().map(PinSpec::index).filter(Objects::nonNull).sorted().toList();
        if (idx.isEmpty()) {
            return "";
        }
        return " (tiene " + idx.getFirst() + ".." + idx.getLast() + ")";
    }

    private static String signalsOf(Resource r) {
        String s = r.pins().stream().map(PinSpec::signal).filter(Objects::nonNull).collect(Collectors.joining(", "));
        return s.isEmpty() ? "" : " (" + s + ")";
    }

    /** Recursos de la tarjeta que podrían servir para el puerto. */
    private String suggestions(TopLevel.Port p) {
        List<String> out = new ArrayList<>();
        if (p.width() == 1 && p.direction() == TopLevel.Direction.IN) {
            board.clocks().forEach(c -> out.add(c.id()));
        }
        for (Resource r : board.resources()) {
            if (!r.isVector() || r.width() < p.width() || r.direction() == null || !r.direction().known()) {
                continue;
            }
            Direction d = r.direction().value();
            boolean ok = switch (p.direction()) {
                case IN -> d != Direction.OUTPUT;
                case OUT -> d != Direction.INPUT;
                case INOUT -> d == Direction.INOUT;
            };
            if (ok) {
                out.add(r.id() + " (" + r.width() + " bits)");
            }
        }
        if (out.isEmpty()) {
            return "Ningún recurso tiene " + p.width() + " bits y una dirección compatible.";
        }
        return "Candidatos: " + String.join(", ", out.subList(0, Math.min(8, out.size())))
                + (out.size() > 8 ? "..." : "") + ".";
    }

    private static List<Long> boxed(long[] a) {
        return java.util.Arrays.stream(a).boxed().toList();
    }
}
