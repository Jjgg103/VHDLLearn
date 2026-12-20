package com.vhdllearn.ufbr.adapt;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Annotation;
import com.vhdllearn.ufbr.mapping.Mapper;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Enums.ActiveLevel;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import com.vhdllearn.vhdl.Design;
import com.vhdllearn.vhdl.VhdlParser;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Reescribe el VHDL de la entidad superior para que funcione en una tarjeta
 * concreta («Adaptar»). No cambia lo que el diseño hace, solo cómo se conecta:
 *
 * <ol>
 *   <li><b>Conexiones</b>: a cada puerto que UFBR no sabe conectar le añade una
 *       anotación {@code -- ufbr: resource=...} hacia un recurso libre de la
 *       tarjeta, elegido por el nombre del puerto ({@code reloj}, {@code pulsador},
 *       {@code luces}...) y por su dirección (salida → LED, entrada → interruptor
 *       o botón).</li>
 *   <li><b>Anchos</b>: si un puerto tiene más bits que pines libres (8 LED en una
 *       tarjeta con 4), el puerto pasa a ser una señal interna y se crea un puerto
 *       {@code <nombre>_placa} con los bits que caben: las salidas muestran los bits
 *       bajos y las entradas que sobran valen {@code '0'}.</li>
 *   <li><b>Nivel activo</b>: si el recurso elegido es activo a nivel bajo, se
 *       invierte en ese mismo puerto {@code _placa}, para que '1' siga siendo
 *       «encendido» o «pulsado».</li>
 *   <li><b>Reloj</b>: las constantes y genéricos de frecuencia ({@code CLK_HZ},
 *       {@code FREC_RELOJ}...) pasan a la frecuencia del reloj de la tarjeta, y si
 *       se sabe para qué reloj se escribió el diseño, los números de ciclos
 *       (≥ {@value #MIN_CYCLES}) se escalan para que los tiempos sigan siendo los
 *       mismos.</li>
 * </ol>
 *
 * <p>Los pines siguen saliendo solo de la descripción de la tarjeta: lo que se
 * escribe son anotaciones, que el {@link Mapper} comprueba como cualquier otra.
 * Un puerto que ya se conecta (por convención o por una anotación correcta) no
 * se toca, así que adaptar dos veces no cambia nada la segunda.
 */
public final class Adapter {

    /** Números de ciclos que se escalan al cambiar de reloj; los menores no suelen contar tiempo. */
    public static final long MIN_CYCLES = 10_000;
    /** Sufijo del puerto nuevo cuando el original pasa a ser una señal interna. */
    public static final String BOARD_SUFFIX = "_placa";

    public enum Kind {
        CONNECTION("Conexión"), WIDTH("Ancho"), LEVEL("Nivel activo"), CLOCK("Reloj"), CYCLES("Ciclos");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    /**
     * Un cambio, explicado.
     *
     * @param line línea del VHDL original a la que se refiere
     */
    public record Change(Kind kind, int line, String text) {
    }

    /**
     * @param problems lo que no se pudo adaptar y por qué (avisos y notas)
     */
    public record Result(String original, String adapted, List<Change> changes, List<Problem> problems) {

        public boolean changed() {
            return !original.equals(adapted);
        }
    }

    private enum Role { CLOCK, RESET, BUTTON, SWITCH, LED, UNKNOWN }

    private static final Map<Role, Set<String>> HINTS = Map.of(
            Role.CLOCK, Set.of("clk", "clock", "reloj", "ck", "clkin", "sysclk", "mclk", "clki"),
            Role.RESET, Set.of("rst", "reset", "reinicio", "resetn", "rstn", "nrst", "nreset", "reiniciar"),
            Role.BUTTON, Set.of("btn", "btns", "boton", "botones", "button", "buttons", "pulsador", "pulsadores",
                    "push", "key", "keys", "tecla", "teclas", "pb"),
            Role.SWITCH, Set.of("sw", "sws", "switch", "switches", "interruptor", "interruptores", "dip", "selector",
                    "sel", "entrada", "entradas"),
            Role.LED, Set.of("led", "leds", "luz", "luces", "lampara", "indicador", "indicadores", "salida", "salidas"));

    private static final Set<String> FREQ_HINTS = Set.of("hz", "freq", "frec", "frecuencia", "frequency", "clk",
            "clock", "reloj", "fclk", "sysclk", "mhz");

    /** Nombres de cuentas, no de frecuencias: {@code CLK_DIV}, {@code MAX_COUNT}... */
    private static final List<String> NOT_FREQ = List.of("div", "count", "cuenta", "ciclo", "cycle", "max", "periodo",
            "period", "limit", "tope");

    private static final Pattern ARCH = Pattern.compile("(?i)^\\s*architecture\\s+\\w+\\s+of\\s+(\\w+)");
    private static final Pattern IS = Pattern.compile("(?i)\\bis\\b");
    private static final Pattern UNIT = Pattern.compile(
            "(?i)^\\s*(entity|architecture|package|configuration|library|context)\\b");
    private static final Pattern END = Pattern.compile("(?i)^\\s*end\\b");
    private static final Pattern NUMBER_DECL = Pattern.compile(
            "(?i)\\b([a-z]\\w*)\\s*:\\s*(integer|natural|positive|real)\\b[^:;]*:=\\s*"
                    + "(\\d[\\d_]*(?:\\.[\\d_]+)?(?:e\\+?\\d+)?)");
    private static final Pattern INT_LITERAL = Pattern.compile("(?<![\\w.#])\\d[\\d_]*(?![\\w.#])");
    private static final Pattern MHZ = Pattern.compile("(?i)(\\d+(?:[.,]\\d+)?)\\s*MHz\\b");

    private final String location;
    private final TopLevel top;
    private final Board board;
    private final List<Annotation> annotations;
    private final Design design;
    private final Lines lines;
    private final boolean crlf;
    private final String original;
    private final List<Change> changes = new ArrayList<>();
    private final Set<Problem> problems = new LinkedHashSet<>();
    private final Set<String> usedPins = new HashSet<>();
    private final Set<String> names = new HashSet<>();
    private final List<String> signalDecls = new ArrayList<>();
    private final List<String> assignments = new ArrayList<>();
    private Clock clock;
    private int clockPortLine;

    private Adapter(String source, TopLevel top, Board board, List<Annotation> annotations, String location) {
        this.original = source;
        this.crlf = source.contains("\r\n");
        String text = crlf ? source.replace("\r\n", "\n") : source;
        this.lines = new Lines(text);
        this.top = top;
        this.board = board;
        this.annotations = annotations;
        this.location = location;
        this.design = VhdlParser.parse(text);
        Matcher m = Pattern.compile("[A-Za-z]\\w*").matcher(text);
        while (m.find()) {
            names.add(m.group().toLowerCase(Locale.ROOT));
        }
    }

    /**
     * @param top         entidad superior de {@code source} ({@code HdlAnalyzer})
     * @param annotations anotaciones ufbr que ya tiene {@code source}
     * @param location    nombre del archivo, para los mensajes
     */
    public static Result adapt(String source, TopLevel top, Board board, List<Annotation> annotations,
                               String location) {
        Adapter a = new Adapter(source, top, board, annotations, location);
        a.run();
        String out = a.lines.text();
        if (a.crlf) {
            out = out.replace("\n", "\r\n");
        }
        return new Result(source, out, List.copyOf(a.changes), List.copyOf(a.problems));
    }

    // ------------------------------------------------------------------ proceso

    private void run() {
        // Lo que ya se conecta no se toca. Con allowUnverified los datos dudosos de la
        // tarjeta no cuentan como «sin conectar»: eso no se arregla adaptando.
        List<Annotation> active = new ArrayList<>(annotations);
        Mapping before = Mapper.map(top, board, active, location, new Mapper.Options(true));
        // Las anotaciones que no valen en esta tarjeta (las de una adaptación a otra) se
        // quitan, y el puerto se vuelve a conectar desde cero.
        boolean stripped = false;
        for (TopLevel.Port p : top.ports()) {
            List<Annotation> mine = annotationsOf(p, active);
            if (mine.isEmpty() || connected(p, before)) {
                continue;
            }
            mine.forEach(this::removeAnnotation);
            active.removeAll(mine);
            stripped = true;
            List<String> missing = mine.stream().map(a -> a.resource().split("[\\[.]")[0]).distinct()
                    .filter(id -> board.resource(id).isEmpty() && board.clock(id).isEmpty()).toList();
            changes.add(new Change(Kind.CONNECTION, p.line(), "'" + p.name() + "': se quita"
                    + (mine.size() == 1 ? " su anotación" : "n sus " + mine.size() + " anotaciones") + ", que "
                    + (missing.isEmpty() ? "no encaja" + (mine.size() == 1 ? "" : "n") + " en " + board.id()
                            : "nombra" + (mine.size() == 1 ? "" : "n") + " recursos de otra tarjeta ("
                                    + String.join(", ", missing) + " no existe" + (missing.size() == 1 ? "" : "n")
                                    + " en " + board.id() + ")")));
        }
        if (stripped) {
            before = Mapper.map(top, board, active, location, new Mapper.Options(true));
        }
        Set<String> annotated = annotatedPorts(active);
        Map<String, Integer> assignedBits = new HashMap<>();
        for (Mapping.Assignment a : before.assignments()) {
            assignedBits.merge(key(a.port().name()), 1, Integer::sum);
        }
        List<TopLevel.Port> pending = new ArrayList<>();
        for (TopLevel.Port p : top.ports()) {
            if (connected(p, before)) {
                before.assignments().stream().filter(a -> a.port().name().equalsIgnoreCase(p.name()))
                        .forEach(a -> {
                            usedPins.add(a.pin().pin().toUpperCase(Locale.ROOT));
                            if (a.clock() != null && clock == null) {
                                clock = a.clock();
                                clockPortLine = p.line();
                            }
                        });
            } else if (annotated.contains(key(p.name()))) {
                Mapping m = before;
                String why = m.problems().stream().filter(Problem::isError)
                        .filter(x -> x.location().equals(at(p.line())) || annotationLines(p).contains(x.location()))
                        .map(Problem::message).findFirst().orElse("no se conecta");
                problems.add(Problem.warning(at(p.line()), "'" + p.name() + "' tiene una anotación ufbr que no "
                        + "vale (" + why + "); no se toca: corrígela o bórrala y pulsa Adaptar otra vez"));
            } else {
                pending.add(p);
            }
        }
        for (TopLevel.Port p : pending) {
            adaptPort(p);
        }
        for (Mapping.Assignment a : before.assignments()) {
            Resource r = board.resources().stream().filter(x -> x.pins().contains(a.pin())).findFirst().orElse(null);
            if (r != null && activeLow(r) && assignedBits.getOrDefault(key(a.port().name()), 0) == a.port().width()) {
                problems.add(Problem.note(at(a.port().line()), "'" + a.port().name() + "' va a '" + r.id()
                        + "', que es activo a nivel bajo ('0' = " + (r.kind() == ResourceKind.LED ? "encendido"
                        : "pulsado") + "); como ya estaba conectado no se invierte"));
            }
        }
        writeWrappers();
        adaptClock();
    }

    /** Todos los bits del puerto tienen pin y no hay errores en su línea. */
    private boolean connected(TopLevel.Port p, Mapping m) {
        long bits = m.assignments().stream().filter(a -> a.port().name().equalsIgnoreCase(p.name())).count();
        String own = at(p.line());
        boolean lineError = m.problems().stream().filter(Problem::isError).anyMatch(x -> x.location().equals(own)
                ? portsDeclaredOn(p.line()) == 1 || x.message().contains("'" + p.name() + "'")
                : annotationLines(p).contains(x.location()));
        return bits == p.width() && !lineError;
    }

    /** Anotaciones de un puerto: las que lo nombran y la de su línea sin {@code port=}. */
    private static List<Annotation> annotationsOf(TopLevel.Port p, List<Annotation> from) {
        return from.stream().filter(a -> a.port() != null ? a.port().equalsIgnoreCase(p.name())
                : a.line() == p.line()).toList();
    }

    private static final Pattern UFBR_COMMENT = Pattern.compile("(?i)--\\s*ufbr\\s*:");

    /** Quita la anotación: la línea entera si solo es eso, o el comentario si hay código antes. */
    private void removeAnnotation(Annotation a) {
        String text = lines.get(a.line());
        Matcher m = UFBR_COMMENT.matcher(text);
        if (!m.find()) {
            return;
        }
        String head = text.substring(0, m.start());
        if (head.isBlank()) {
            lines.remove(a.line());
        } else {
            lines.set(a.line(), stripEnd(head));
        }
    }

    /** Puertos que alguna anotación nombra. */
    private Set<String> annotatedPorts(List<Annotation> from) {
        Set<String> out = new HashSet<>();
        for (Annotation a : from) {
            if (a.port() != null) {
                out.add(key(a.port()));
            } else {
                top.ports().stream().filter(p -> p.line() == a.line()).forEach(p -> out.add(key(p.name())));
            }
        }
        return out;
    }

    private Set<String> annotationLines(TopLevel.Port p) {
        return annotations.stream().filter(a -> p.name().equalsIgnoreCase(a.port()) || a.line() == p.line())
                .map(a -> at(a.line())).collect(Collectors.toSet());
    }

    // ------------------------------------------------------------- conexiones

    private void adaptPort(TopLevel.Port p) {
        Role role = role(p);
        if (p.direction() == TopLevel.Direction.INOUT) {
            problems.add(Problem.warning(at(p.line()), "'" + p.name() + "' es inout: no se adapta solo; "
                    + "anótalo a mano (-- ufbr: port=" + p.name() + " resource=<recurso>)"));
            return;
        }
        if (role == Role.CLOCK) {
            adaptClockPort(p);
            return;
        }
        List<ResourceKind> kinds = switch (role) {
            case RESET, BUTTON -> List.of(ResourceKind.BUTTON, ResourceKind.SWITCH);
            case SWITCH -> List.of(ResourceKind.SWITCH, ResourceKind.BUTTON);
            case LED -> List.of(ResourceKind.LED);
            case UNKNOWN -> p.direction() == TopLevel.Direction.OUT ? List.of(ResourceKind.LED)
                    : List.of(ResourceKind.SWITCH, ResourceKind.BUTTON);
            case CLOCK -> List.of();
        };
        // El primer tipo con pines libres manda (unos interruptores no se vuelven botones
        // por faltar bits): dentro de él, el recurso donde quepa entero o el de más libres.
        Slots best = null;
        for (ResourceKind k : kinds) {
            for (Resource r : board.resources()) {
                if (r.kind() != k || !usable(r, p.direction())) {
                    continue;
                }
                Slots s = slots(r);
                if (s.free().size() >= p.width()) {
                    connect(p, s, role);
                    return;
                }
                if (!s.free().isEmpty() && (best == null || s.free().size() > best.free().size())) {
                    best = s;
                }
            }
            if (best != null) {
                break;
            }
        }
        if (best == null) {
            problems.add(Problem.warning(at(p.line()), "no queda ningún "
                    + kinds.stream().map(ResourceKind::yaml).collect(Collectors.joining(" ni "))
                    + " libre en " + board.id() + " para '" + p.name() + "'; anótalo a mano "
                    + "(-- ufbr: port=" + p.name() + " resource=<recurso>)"));
            return;
        }
        connect(p, best, role);
    }

    private void adaptClockPort(TopLevel.Port p) {
        if (board.clocks().isEmpty()) {
            problems.add(Problem.warning(at(p.line()), "'" + p.name() + "' parece un reloj, pero " + board.id()
                    + " no tiene ninguno"));
            return;
        }
        Clock c = clock != null ? clock : board.clocks().stream().filter(x -> x.frequencyHz().trusted())
                .findFirst().orElse(board.clocks().getFirst());
        if (usedPins.contains(c.pin().pin() == null ? "" : c.pin().pin().toUpperCase(Locale.ROOT))) {
            problems.add(Problem.warning(at(p.line()), "'" + p.name() + "' parece un reloj, pero el reloj "
                    + c.id() + " ya lo usa otro puerto"));
            return;
        }
        if (c.pin().pin() != null) {
            usedPins.add(c.pin().pin().toUpperCase(Locale.ROOT));
        }
        annotate(p.name(), p.line(), c.id());
        String others = board.clocks().size() > 1 ? " (hay otros: " + board.clocks().stream().map(Clock::id)
                .filter(x -> !x.equals(c.id())).collect(Collectors.joining(", ")) + ")" : "";
        changes.add(new Change(Kind.CONNECTION, p.line(), "'" + p.name() + "' → reloj " + c.id()
                + freqText(c) + others));
        if (clock == null) {
            clock = c;
            clockPortLine = p.line();
        }
    }

    /** Un pin libre de la tarjeta para un bit: {@code led[2]}, {@code rgb_led0.g} o un recurso de un pin. */
    private record Slot(Resource resource, PinSpec pin) {

        String spec() {
            return pin.label(resource.id());
        }
    }

    /** Pines libres de un recurso, en el orden del recurso (por índice si es un vector). */
    private record Slots(Resource resource, List<Slot> free) {
    }

    private Slots slots(Resource r) {
        List<Slot> free = new ArrayList<>();
        List<PinSpec> pins = new ArrayList<>(r.pins());
        if (r.isVector()) {
            pins.sort(java.util.Comparator.comparing(PinSpec::index));
        }
        for (PinSpec ps : pins) {
            if (ps.pin() != null && !usedPins.contains(ps.pin().toUpperCase(Locale.ROOT))) {
                free.add(new Slot(r, ps));
            }
        }
        return new Slots(r, free);
    }

    /** Recurso donde puede ir un puerto entero: un vector o un solo pin. */
    private static boolean usable(Resource r, TopLevel.Direction d) {
        boolean shape = r.isVector() || (r.pins().size() == 1 && r.pins().getFirst().signal() == null);
        return shape && directionOk(r, d);
    }

    private static boolean directionOk(Resource r, TopLevel.Direction d) {
        if (r.direction() == null || !r.direction().known()) {
            return false;
        }
        Direction rd = r.direction().value();
        return d == TopLevel.Direction.OUT ? rd != Direction.INPUT : rd != Direction.OUTPUT;
    }

    private static boolean activeLow(Resource r) {
        return r.activeLevel() != null && r.activeLevel().trusted() && r.activeLevel().value() == ActiveLevel.LOW;
    }

    /** Luces de la tarjeta por las que puede seguir una salida que no cabe en los LED. */
    private static final Set<ResourceKind> LIGHTS = Set.of(ResourceKind.LED, ResourceKind.RGB_LED);

    /**
     * Conecta {@code p} a {@code s}. Una salida que no cabe sigue por las demás luces
     * libres (LED RGB, otros LED), con una anotación por bit; si aun así faltan pines,
     * o hay que invertir, se crea un puerto {@code _placa}.
     */
    private void connect(TopLevel.Port p, Slots s, Role role) {
        Resource r = s.resource();
        List<Slot> avail = new ArrayList<>(s.free());
        if (p.direction() == TopLevel.Direction.OUT && LIGHTS.contains(r.kind())) {
            for (Resource other : board.resources()) {
                if (avail.size() >= p.width()) {
                    break;
                }
                if (other != r && LIGHTS.contains(other.kind()) && directionOk(other, p.direction())
                        && !activeLow(other)) {
                    avail.addAll(slots(other).free());
                }
            }
        }
        int k = (int) Math.min(p.width(), avail.size());
        boolean shrink = k < p.width();
        boolean invert = activeLow(r);
        List<Slot> chosen = choose(p, s, avail, k);
        for (Slot sl : chosen) {
            usedPins.add(sl.pin().pin().toUpperCase(Locale.ROOT));
        }
        String hint = role == Role.UNKNOWN ? (p.direction() == TopLevel.Direction.OUT ? "es una salida"
                : "es una entrada") : "por el nombre";

        if (!shrink && !invert) {
            annotateBits(p.name(), p.line(), lsbFirst(p), chosen);
            changes.add(new Change(Kind.CONNECTION, p.line(), "'" + p.name() + "' → " + target(chosen)
                    + " (" + hint + ")"));
            return;
        }

        // El puerto original pasa a ser una señal interna; el nuevo va a la tarjeta.
        Design.Decl decl = design.ports.stream().filter(d -> d.name().equalsIgnoreCase(p.name())).findFirst()
                .orElse(null);
        Arch arch = architecture();
        if (decl == null || arch == null) {
            problems.add(Problem.warning(at(p.line()), "'" + p.name() + "' necesita "
                    + (shrink ? k + " bits en vez de " + p.width() : "invertirse") + " y no se encontró "
                    + (decl == null ? "su declaración" : "la arquitectura de '" + top.entity() + "'")
                    + "; adáptalo a mano"));
            return;
        }
        String newName = unique(p.name() + BOARD_SUFFIX);
        String type = decl.type();
        String newRange = p.isVector() ? (shrink ? (k - 1) + " downto 0" : decl.rangeText()) : null;
        if (!renamePort(p, decl, newName, newRange)) {
            problems.add(Problem.warning(at(p.line()), "no se pudo reescribir la declaración de '" + p.name()
                    + "' (está repartida en varias líneas); adáptalo a mano"));
            return;
        }
        List<Long> newBits = new ArrayList<>();
        if (!p.isVector()) {
            newBits.add(null);
        } else {
            for (int i = 0; i < k; i++) {
                newBits.add(shrink ? (long) i : lsbFirst(p).get(i));
            }
        }
        annotateBits(newName, p.line(), newBits, chosen);

        signalDecls.add("signal " + p.name() + " : " + type + (p.isVector() ? "(" + decl.rangeText() + ")" : "")
                + ";  -- antes era el puerto; ahora va a la tarjeta por " + newName);
        String inner = p.name() + (shrink ? "(" + low(p.range(), k) + ")" : "");
        String not = invert ? "not " : "";
        if (p.direction() == TopLevel.Direction.OUT) {
            assignments.add(newName + " <= " + not + inner + ";");
        } else {
            assignments.add(inner + " <= " + not + newName + ";");
            if (shrink) {
                assignments.add(p.name() + "(" + high(p.range(), k) + ") <= (others => '0');");
            }
        }
        changes.add(new Change(Kind.CONNECTION, p.line(), "'" + p.name() + "' → " + target(chosen)
                + " por el puerto nuevo '" + newName + "' (" + hint + ")"));
        if (shrink) {
            String rest = p.name() + "(" + high(p.range(), k) + ")";
            String where = chosen.stream().map(x -> x.resource().id()).distinct().collect(Collectors.joining(" y "));
            changes.add(new Change(Kind.WIDTH, p.line(), "'" + p.name() + "' tiene " + p.width() + " bits y en "
                    + where + " quedan " + avail.size() + " libres: "
                    + (p.direction() == TopLevel.Direction.OUT
                            ? "se ven los " + k + " bits bajos; " + rest + " no se ven"
                            : "los " + k + " bits bajos vienen de la tarjeta y " + rest + " vale '0'")));
        }
        if (invert) {
            changes.add(new Change(Kind.LEVEL, p.line(), "'" + r.id() + "' es activo a nivel bajo: se invierte "
                    + "en '" + newName + "' para que '1' siga siendo "
                    + (r.kind() == ResourceKind.LED ? "encendido" : "pulsado")));
        }
    }

    /**
     * Pines para los {@code k} bits bajos del puerto, del menos significativo al más:
     * si se puede, bit i → índice i del recurso principal; si no, los libres en orden.
     */
    private static List<Slot> choose(TopLevel.Port p, Slots s, List<Slot> avail, int k) {
        if (p.isVector() && k == p.width() && s.resource().isVector()) {
            Map<Long, Slot> byIndex = new HashMap<>();
            for (Slot sl : s.free()) {
                byIndex.put((long) sl.pin().index(), sl);
            }
            List<Long> bits = lsbFirst(p);
            if (bits.stream().allMatch(byIndex::containsKey)) {
                return bits.stream().map(byIndex::get).toList();
            }
        }
        return avail.subList(0, k);
    }

    /** Bits del puerto del menos al más significativo ({@code null} si es escalar). */
    private static List<Long> lsbFirst(TopLevel.Port p) {
        if (!p.isVector()) {
            return java.util.Collections.singletonList(null);
        }
        List<Long> out = new ArrayList<>();
        long[] idx = p.range().indices();
        for (int i = idx.length - 1; i >= 0; i--) {
            out.add(idx[i]);
        }
        return out;
    }

    /** Escribe las anotaciones: una sola si un recurso entero encaja bit a bit, si no una por bit. */
    private void annotateBits(String port, int line, List<Long> bits, List<Slot> chosen) {
        Resource first = chosen.getFirst().resource();
        PinSpec pin0 = chosen.getFirst().pin();
        if (chosen.size() == 1 && pin0.index() == null && pin0.signal() == null) {
            annotate(port, line, first.id());
            return;
        }
        boolean identity = bits.getFirst() != null && first.isVector();
        for (int i = 0; i < bits.size() && identity; i++) {
            identity = chosen.get(i).resource() == first && chosen.get(i).pin().index() != null
                    && bits.get(i) == (long) chosen.get(i).pin().index();
        }
        if (identity) {
            annotate(port, line, first.id());
            return;
        }
        if (bits.size() == 1 && bits.getFirst() == null) {
            annotate(port, line, chosen.getFirst().spec());
            return;
        }
        String indent = indentOf(lines.get(line));
        List<String> extra = new ArrayList<>();
        for (int i = 0; i < bits.size(); i++) {
            extra.add(indent + "-- ufbr: port=" + port + "(" + bits.get(i) + ") resource=" + chosen.get(i).spec());
        }
        lines.after(line, extra);
    }

    /** Anotación en la misma línea si el puerto se declara solo; si no, en una línea aparte. */
    private void annotate(String port, int line, String resource) {
        String text = lines.get(line);
        boolean alone = portsDeclaredOn(line) == 1 && !text.toLowerCase(Locale.ROOT).contains("ufbr:");
        if (alone) {
            lines.set(line, stripEnd(text) + "  -- ufbr: resource=" + resource);
        } else {
            lines.after(line, List.of(indentOf(text) + "-- ufbr: port=" + port + " resource=" + resource));
        }
    }

    private long portsDeclaredOn(int line) {
        return design.ports.stream().filter(d -> d.line() == line).count();
    }

    /** {@code user_led[3..0] + rgb_led0.r/g/b}: los pines elegidos, agrupados por recurso. */
    private static String target(List<Slot> chosen) {
        List<String> parts = new ArrayList<>();
        int i = 0;
        while (i < chosen.size()) {
            Resource r = chosen.get(i).resource();
            int j = i;
            while (j < chosen.size() && chosen.get(j).resource() == r) {
                j++;
            }
            List<PinSpec> group = chosen.subList(i, j).stream().map(Slot::pin).toList();
            if (group.size() == 1) {
                parts.add(chosen.get(i).spec());
            } else if (group.stream().allMatch(x -> x.index() != null)) {
                List<Integer> idx = group.stream().map(PinSpec::index).toList();
                boolean contiguous = true;
                for (int k = 1; k < idx.size(); k++) {
                    contiguous &= idx.get(k) == idx.get(k - 1) + 1;
                }
                parts.add(contiguous ? r.id() + "[" + idx.getLast() + ".." + idx.getFirst() + "]"
                        : r.id() + idx.stream().map(String::valueOf).collect(Collectors.joining(",", "[", "]")));
            } else {
                parts.add(r.id() + "." + group.stream().map(x -> x.signal() == null ? "?" : x.signal())
                        .collect(Collectors.joining("/")));
            }
            i = j;
        }
        return String.join(" + ", parts);
    }

    // ------------------------------------------------------------- reescritura

    /**
     * Cambia el nombre (y el rango) del puerto en su declaración. La línea puede
     * tener varias declaraciones ({@code clk : in std_logic; led : out ...}) y
     * cada una varios nombres ({@code a, b : in std_logic}).
     */
    private boolean renamePort(TopLevel.Port p, Design.Decl decl, String newName, String newRange) {
        int line = p.line();
        String text = lines.get(line);
        String code = code(text);
        Pattern word = Pattern.compile("(?i)(?<![\\w])" + Pattern.quote(p.name()) + "(?![\\w])");
        // segmentos «nombres : tipo» separados por ';' fuera de los paréntesis del tipo
        int segStart = 0;
        int colon = -1;
        int depth = 0;
        for (int i = 0; i <= code.length(); i++) {
            char ch = i < code.length() ? code.charAt(i) : ';';
            if (ch == ':' && colon < 0 && (i + 1 >= code.length() || code.charAt(i + 1) != '=')) {
                colon = i;
                depth = 0;
            } else if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
            } else if (ch == ';' && depth <= 0) {
                if (colon > 0) {
                    Matcher m = word.matcher(code.substring(segStart, colon));
                    if (m.find()) {
                        return renameIn(p, decl, newName, newRange, text, segStart, colon, i, m);
                    }
                }
                segStart = i + 1;
                colon = -1;
            }
        }
        return false;
    }

    private boolean renameIn(TopLevel.Port p, Design.Decl decl, String newName, String newRange, String text,
                             int segStart, int colon, int segEnd, Matcher name) {
        int line = p.line();
        String names = text.substring(segStart, colon);
        String range = newRange == null ? "" : "(" + newRange + ")";
        // otros nombres en la misma declaración (sin contar «port (»)
        String others = names.replaceAll("(?i)\\bport\\s*\\(", "").replaceAll("(?i)(?<![\\w])"
                + Pattern.quote(p.name()) + "(?![\\w])", "").replaceAll("[\\s,]", "");
        if (others.isEmpty()) {
            // conserva la columna de los ':' si había espacios de alineación
            String tail = names.substring(name.end());
            int extra = newName.length() - p.name().length();
            int spaces = tail.length() - tail.stripLeading().length();
            if (tail.isBlank() && spaces > 1) {
                tail = " ".repeat(Math.max(1, spaces - extra));
            }
            String head = names.substring(0, name.start()) + newName + tail;
            String type = text.substring(colon, segEnd);
            if (newRange != null && !Objects.equals(newRange, decl.rangeText())) {
                String r2 = replaceRange(type, decl.type());
                if (r2 == null) {
                    return false;
                }
                type = r2.replace("\u0000", range);
            }
            lines.set(line, text.substring(0, segStart) + head + type + text.substring(segEnd));
            return true;
        }
        // varios nombres en la misma declaración: se saca este y se declara aparte
        String q = Pattern.quote(p.name());
        String without = names.replaceFirst("(?i)(?<![\\w])" + q + "(?![\\w])\\s*,\\s*", "");
        if (without.equals(names)) {
            without = names.replaceFirst("(?i)\\s*,\\s*(?<![\\w])" + q + "(?![\\w])", "");
        }
        if (without.equals(names)) {
            return false;
        }
        // la declaración nueva va justo detrás, dentro de la lista de puertos: antes del ')'
        // que la cierra si esta es la última
        int typeEnd = segEnd;
        int depth = 0;
        for (int i = colon; i < segEnd; i++) {
            char ch = text.charAt(i);
            if (ch == '(') {
                depth++;
            } else if (ch == ')' && --depth < 0) {
                typeEnd = i;
                break;
            }
        }
        String mode = decl.mode().name().toLowerCase(Locale.ROOT);
        String type = text.substring(colon, typeEnd).replaceAll("\\s+$", "");
        lines.set(line, text.substring(0, segStart) + without + type + "; " + newName + " : " + mode + " "
                + decl.type() + range + text.substring(typeEnd));
        return true;
    }

    /** {@code rest} con el {@code (rango)} que sigue al tipo cambiado por un marcador. */
    private static String replaceRange(String rest, String type) {
        Matcher m = Pattern.compile("(?i)\\b" + Pattern.quote(type) + "\\s*\\(").matcher(rest);
        if (!m.find()) {
            return null;
        }
        int open = m.end() - 1;
        int depth = 0;
        for (int i = open; i < rest.length(); i++) {
            char ch = rest.charAt(i);
            if (ch == '(') {
                depth++;
            } else if (ch == ')' && --depth == 0) {
                return rest.substring(0, open) + "\u0000" + rest.substring(i + 1);
            }
        }
        return null;
    }

    private record Arch(int isLine, int endLine, String indent) {
    }

    private Arch cachedArch;

    /** Línea del {@code is} de la arquitectura de la entidad superior y de su {@code end}. */
    private Arch architecture() {
        if (cachedArch != null) {
            return cachedArch;
        }
        int n = lines.size();
        for (int i = 1; i <= n; i++) {
            Matcher m = ARCH.matcher(code(lines.original(i)));
            if (!m.find() || !m.group(1).equalsIgnoreCase(top.entity())) {
                continue;
            }
            int isLine = -1;
            for (int j = i; j <= n && isLine < 0; j++) {
                String c = j == i ? code(lines.original(j)).substring(m.end()) : code(lines.original(j));
                if (IS.matcher(c).find()) {
                    isLine = j;
                }
            }
            if (isLine < 0) {
                return null;
            }
            int stop = n + 1;
            for (int j = isLine + 1; j <= n; j++) {
                if (UNIT.matcher(code(lines.original(j))).find()) {
                    stop = j;
                    break;
                }
            }
            int endLine = -1;
            for (int j = stop - 1; j > isLine; j--) {
                if (END.matcher(code(lines.original(j))).find()) {
                    endLine = j;
                    break;
                }
            }
            if (endLine < 0) {
                return null;
            }
            String indent = "  ";
            for (int j = isLine + 1; j < endLine; j++) {
                if (!lines.original(j).isBlank()) {
                    String ind = indentOf(lines.original(j));
                    indent = ind.isEmpty() ? "  " : ind;
                    break;
                }
            }
            cachedArch = new Arch(isLine, endLine, indent);
            return cachedArch;
        }
        return null;
    }

    private void writeWrappers() {
        if (signalDecls.isEmpty()) {
            return;
        }
        Arch a = architecture();
        List<String> decls = new ArrayList<>();
        decls.add(a.indent() + "-- Añadido por «Adaptar» (" + board.id() + ")");
        signalDecls.forEach(s -> decls.add(a.indent() + s));
        lines.after(a.isLine(), decls);
        List<String> body = new ArrayList<>();
        body.add("");
        body.add(a.indent() + "-- Añadido por «Adaptar»: conexión con los pines de " + board.id());
        assignments.forEach(s -> body.add(a.indent() + s));
        lines.before(a.endLine(), body);
    }

    // ------------------------------------------------------------------ reloj

    private void adaptClock() {
        if (clock == null) {
            return;
        }
        Long fbObj = clock.frequencyHz().value();
        if (fbObj == null || !clock.frequencyHz().trusted()) {
            problems.add(Problem.note(location, "no se ajustan constantes de tiempo: la frecuencia del reloj "
                    + clock.id() + " de " + board.id() + " no está verificada"));
            return;
        }
        BigInteger fb = BigInteger.valueOf(fbObj);

        // 1. constantes y genéricos de frecuencia
        record FreqDecl(int line, String name, int start, int end, String literal, BigDecimal value, boolean real) {
        }
        List<FreqDecl> freq = new ArrayList<>();
        for (int i = 1; i <= lines.size(); i++) {
            String c = code(lines.get(i));
            Matcher m = NUMBER_DECL.matcher(c);
            while (m.find()) {
                String name = m.group(1);
                BigDecimal v = parseNumber(m.group(3));
                if (v == null || !freqName(name) || v.compareTo(BigDecimal.valueOf(1_000_000)) < 0
                        || v.compareTo(BigDecimal.valueOf(10_000_000_000L)) > 0) {
                    continue;
                }
                boolean real = m.group(2).equalsIgnoreCase("real") || m.group(3).contains(".");
                freq.add(new FreqDecl(i, name, m.start(3), m.end(3), m.group(3), v, real));
            }
        }
        Set<BigDecimal> declared = freq.stream().map(f -> f.value().stripTrailingZeros()).collect(Collectors.toSet());

        // 2. frecuencia para la que se escribió el diseño
        BigInteger fs = null;
        String fsWhy = null;
        if (declared.size() == 1) {
            BigDecimal v = declared.iterator().next();
            if (v.stripTrailingZeros().scale() <= 0) {
                fs = v.toBigIntegerExact();
                fsWhy = "la constante " + freq.getFirst().name();
            }
        } else if (declared.isEmpty()) {
            Set<BigDecimal> mhz = new HashSet<>();
            int mhzLine = 0;
            for (int i = 1; i <= lines.size(); i++) {
                Matcher m = MHZ.matcher(lines.original(i));
                while (m.find()) {
                    mhz.add(new BigDecimal(m.group(1).replace(',', '.')).stripTrailingZeros());
                    mhzLine = mhzLine == 0 ? i : mhzLine;
                }
            }
            if (mhz.size() == 1) {
                BigDecimal hz = mhz.iterator().next().multiply(BigDecimal.valueOf(1_000_000));
                if (hz.stripTrailingZeros().scale() <= 0) {
                    fs = hz.toBigIntegerExact();
                    fsWhy = "el comentario de la línea " + mhzLine;
                }
            }
        }

        for (FreqDecl f : freq) {
            if (f.value().compareTo(new BigDecimal(fb)) == 0) {
                continue;
            }
            String lit = f.real() ? realLiteral(fb) : intLiteral(fb, f.literal().contains("_"));
            String text = lines.get(f.line());
            lines.set(f.line(), replaceMhz(text.substring(0, f.start()) + lit + text.substring(f.end()), f.value(), fb));
            changes.add(new Change(Kind.CLOCK, f.line(), f.name() + ": " + mhz(f.value()) + " → " + mhz(new BigDecimal(fb))
                    + " (frecuencia de " + clock.id() + ")"));
        }
        if (clockPortLine > 0 && fs != null && !fs.equals(fb)) {
            String t = lines.get(clockPortLine);
            String t2 = replaceMhz(t, new BigDecimal(fs), fb);
            if (!t2.equals(t)) {
                lines.set(clockPortLine, t2);
            }
        }

        // 3. números de ciclos
        Set<Integer> freqLines = freq.stream().map(FreqDecl::line).collect(Collectors.toSet());
        List<String> unknown = new ArrayList<>();
        for (int i = 1; i <= lines.size(); i++) {
            if (freqLines.contains(i)) {
                continue;
            }
            String now = lines.get(i);
            String c = code(now);
            Matcher m = INT_LITERAL.matcher(c);
            StringBuilder sb = new StringBuilder();
            int last = 0;
            boolean touched = false;
            while (m.find()) {
                if (insideBitString(c, m.start())) {
                    continue;
                }
                BigInteger v = new BigInteger(m.group().replace("_", ""));
                if (v.compareTo(BigInteger.valueOf(MIN_CYCLES)) < 0) {
                    continue;
                }
                if (fs == null) {
                    unknown.add(m.group() + " (línea " + i + ")");
                    continue;
                }
                if (fs.equals(fb)) {
                    continue;
                }
                BigInteger nv = scale(v, fs, fb);
                String lit = intLiteral(nv, m.group().contains("_"));
                sb.append(c, last, m.start()).append(lit);
                last = m.end();
                touched = true;
                String time = seconds(v, fs);
                String bits = "";
                if (nv.bitLength() > v.bitLength()) {
                    bits = "; ahora hacen falta " + nv.bitLength() + " bits (antes " + v.bitLength()
                            + "): comprueba el ancho del contador";
                }
                changes.add(new Change(Kind.CYCLES, i, m.group() + " → " + lit + " (" + time + " a "
                        + mhz(new BigDecimal(fs)) + " siguen siendo " + time + " a " + mhz(new BigDecimal(fb))
                        + bits + ")"));
            }
            if (touched) {
                sb.append(c.substring(last));
                lines.set(i, sb + now.substring(c.length()));
            }
        }
        if (!unknown.isEmpty()) {
            problems.add(Problem.warning(location, "no se sabe para qué reloj se escribieron "
                    + String.join(", ", unknown.subList(0, Math.min(5, unknown.size())))
                    + (unknown.size() > 5 ? "..." : "") + ". Si cuentan ciclos, a " + mhz(new BigDecimal(fb))
                    + " 1 s son " + intLiteral(fb, true) + " ciclos. Escribe la frecuencia original en un "
                    + "comentario (p. ej. «-- 100 MHz») o en una constante (CLK_HZ) y pulsa Adaptar otra vez"));
        } else if (fsWhy != null && !fs.equals(fb) && changes.stream().anyMatch(ch -> ch.kind() == Kind.CYCLES)) {
            problems.add(Problem.note(location, "se supuso que el diseño estaba hecho para " + mhz(new BigDecimal(fs))
                    + " por " + fsWhy));
        }
    }

    /** {@code v} ciclos de {@code fs} en ciclos de {@code fb}, respetando el «- 1» de las cuentas. */
    static BigInteger scale(BigInteger v, BigInteger fs, BigInteger fb) {
        BigInteger[] exact = v.multiply(fb).divideAndRemainder(fs);
        if (exact[1].signum() == 0) {
            return exact[0];
        }
        BigInteger[] plus = v.add(BigInteger.ONE).multiply(fb).divideAndRemainder(fs);
        if (plus[1].signum() == 0) {
            return plus[0].subtract(BigInteger.ONE);
        }
        return new BigDecimal(v.multiply(fb)).divide(new BigDecimal(fs), 0, RoundingMode.HALF_UP).toBigInteger();
    }

    private static boolean freqName(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        for (String t : NOT_FREQ) {
            if (n.contains(t)) {
                return false;
            }
        }
        for (String t : n.split("_")) {
            if (FREQ_HINTS.contains(t)) {
                return true;
            }
        }
        return n.endsWith("hz") || n.startsWith("freq") || n.startsWith("frec") || n.contains("clk");
    }

    private static BigDecimal parseNumber(String lit) {
        try {
            return new BigDecimal(lit.replace("_", "").toLowerCase(Locale.ROOT).replace("e+", "e"));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** {@code x"FF"}, {@code b"1010"}: los dígitos de dentro no son números. */
    private static boolean insideBitString(String c, int pos) {
        int q = 0;
        for (int i = 0; i < pos; i++) {
            if (c.charAt(i) == '"') {
                q++;
            }
        }
        return q % 2 == 1;
    }

    private static String replaceMhz(String text, BigDecimal from, BigInteger to) {
        int dash = commentStart(text);
        if (dash < 0) {
            return text;
        }
        String comment = text.substring(dash);
        Matcher m = MHZ.matcher(comment);
        StringBuilder sb = new StringBuilder();
        boolean any = false;
        while (m.find()) {
            BigDecimal v = new BigDecimal(m.group(1).replace(',', '.')).multiply(BigDecimal.valueOf(1_000_000));
            if (v.compareTo(from) == 0) {
                m.appendReplacement(sb, Matcher.quoteReplacement(mhz(new BigDecimal(to))));
                any = true;
            }
        }
        if (!any) {
            return text;
        }
        m.appendTail(sb);
        return text.substring(0, dash) + sb;
    }

    static String intLiteral(BigInteger v, boolean underscores) {
        String s = v.toString();
        if (!underscores) {
            return s;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) {
                sb.append('_');
            }
            sb.append(s.charAt(i));
        }
        return sb.toString();
    }

    private static String realLiteral(BigInteger hz) {
        BigDecimal m = new BigDecimal(hz).divide(BigDecimal.valueOf(1_000_000)).stripTrailingZeros();
        String s = m.toPlainString();
        return (s.contains(".") ? s : s + ".0") + "e6";
    }

    private static String mhz(BigDecimal hz) {
        BigDecimal m = hz.divide(BigDecimal.valueOf(1_000_000)).stripTrailingZeros();
        return m.toPlainString().replace('.', ',') + " MHz";
    }

    private static String freqText(Clock c) {
        Long hz = c.frequencyHz().value();
        return hz == null ? "" : " (" + mhz(BigDecimal.valueOf(hz)) + ")";
    }

    /** Duración legible de {@code v} (o {@code v+1}, si es una cuenta hasta N-1) ciclos de {@code fs}. */
    private static String seconds(BigInteger v, BigInteger fs) {
        BigInteger n = v.add(BigInteger.ONE).mod(BigInteger.TEN.pow(3)).signum() == 0 ? v.add(BigInteger.ONE) : v;
        BigDecimal s = new BigDecimal(n).divide(new BigDecimal(fs), 9, RoundingMode.HALF_UP).stripTrailingZeros();
        if (s.compareTo(BigDecimal.ONE) >= 0) {
            return s.toPlainString().replace('.', ',') + " s";
        }
        BigDecimal ms = s.multiply(BigDecimal.valueOf(1000)).stripTrailingZeros();
        return ms.toPlainString().replace('.', ',') + " ms";
    }

    // ----------------------------------------------------------------- nombres

    private static Role role(TopLevel.Port p) {
        String n = p.name().toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>(List.of(n.split("[_\\d]+")));
        tokens.add(n.replaceAll("[_\\d]+", ""));
        for (Role r : List.of(Role.CLOCK, Role.RESET, Role.BUTTON, Role.SWITCH, Role.LED)) {
            boolean hit = tokens.stream().anyMatch(t -> HINTS.get(r).contains(t))
                    || (r == Role.CLOCK && n.contains("clk"));
            if (!hit) {
                continue;
            }
            boolean fits = switch (r) {
                case CLOCK -> p.direction() == TopLevel.Direction.IN && p.width() == 1;
                case LED -> p.direction() == TopLevel.Direction.OUT;
                default -> p.direction() == TopLevel.Direction.IN;
            };
            if (fits) {
                return r;
            }
        }
        return Role.UNKNOWN;
    }

    private String unique(String base) {
        String n = base;
        for (int i = 2; names.contains(n.toLowerCase(Locale.ROOT)); i++) {
            n = base + i;
        }
        names.add(n.toLowerCase(Locale.ROOT));
        return n;
    }

    private String at(int line) {
        return location + ":" + line;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /** Rango de los {@code k} bits bajos: {@code 3 downto 0} o {@code 4 to 7}. */
    private static String low(Design.Range r, int k) {
        return r.descending() ? (r.lsb() + k - 1) + " downto " + r.lsb() : (r.right() - k + 1) + " to " + r.right();
    }

    /** Rango de los bits que quedan por encima de los {@code k} bajos. */
    private static String high(Design.Range r, int k) {
        return r.descending() ? r.msb() + " downto " + (r.lsb() + k) : r.left() + " to " + (r.right() - k);
    }

    // ----------------------------------------------------------------- líneas

    /** Parte de código de una línea, sin el comentario. */
    static String code(String line) {
        int c = commentStart(line);
        return c < 0 ? line : line.substring(0, c);
    }

    private static int commentStart(String line) {
        boolean str = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                str = !str;
            } else if (!str && ch == '\'' && i + 2 < line.length() && line.charAt(i + 2) == '\'') {
                i += 2;
            } else if (!str && ch == '-' && i + 1 < line.length() && line.charAt(i + 1) == '-') {
                return i;
            }
        }
        return -1;
    }

    private static String indentOf(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
            i++;
        }
        return s.substring(0, i);
    }

    private static String stripEnd(String s) {
        return s.replaceAll("\\s+$", "");
    }

    /** Las líneas del archivo con los cambios pendientes; los números son siempre los originales. */
    private static final class Lines {
        private final String[] orig;
        private final Map<Integer, String> set = new HashMap<>();
        private final Map<Integer, List<String>> before = new HashMap<>();
        private final Map<Integer, List<String>> after = new HashMap<>();
        private final Set<Integer> removed = new HashSet<>();

        Lines(String text) {
            orig = text.split("\n", -1);
        }

        int size() {
            return orig.length;
        }

        String original(int line) {
            return orig[line - 1];
        }

        String get(int line) {
            return set.getOrDefault(line, orig[line - 1]);
        }

        void set(int line, String text) {
            set.put(line, text);
        }

        /** Quita la línea (lo insertado antes o después de ella se conserva). */
        void remove(int line) {
            removed.add(line);
        }

        void before(int line, List<String> add) {
            before.computeIfAbsent(line, k -> new ArrayList<>()).addAll(add);
        }

        void after(int line, List<String> add) {
            after.computeIfAbsent(line, k -> new ArrayList<>()).addAll(add);
        }

        String text() {
            List<String> out = new ArrayList<>();
            for (int i = 1; i <= orig.length; i++) {
                out.addAll(before.getOrDefault(i, List.of()));
                if (!removed.contains(i)) {
                    out.add(get(i));
                }
                out.addAll(after.getOrDefault(i, List.of()));
            }
            return String.join("\n", out);
        }
    }
}
