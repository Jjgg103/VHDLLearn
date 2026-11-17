package com.vhdllearn.circuit;

import com.vhdllearn.circuit.Node.Kind;
import com.vhdllearn.vhdl.Design;
import com.vhdllearn.vhdl.Design.Decl;
import com.vhdllearn.vhdl.Design.Mode;
import com.vhdllearn.vhdl.Expr;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Señal (cable con nombre) o salida anónima de una compuerta. */
final class NetRef {
    final String key;
    final String name;
    Node driver;
    String constant;
    NetRef alias;

    NetRef(String key, String name) {
        this.key = key;
        this.name = name;
    }
}

/**
 * Convierte el {@link Design} analizado en un {@link Netlist} de compuertas.
 * Las señales se resuelven al final, de modo que los lazos de realimentación
 * (p. ej. un latch con compuertas NOR) se representan correctamente.
 */
public final class NetlistBuilder {

    /** Origen de un pin: señal + índice de bit opcional. */
    private record Src(NetRef ref, String tag) {
    }

    private final Design design;
    private final Netlist netlist;
    private final Map<String, NetRef> nets = new HashMap<>();
    private final Map<String, Decl> decls = new HashMap<>();
    private final Map<List<Object>, NetRef> shared = new HashMap<>();
    private final Set<String> warnedUndeclared = new HashSet<>();

    private NetlistBuilder(Design design) {
        this.design = design;
        this.netlist = new Netlist(design.entityName);
        netlist.messages.addAll(design.messages);
    }

    public static Netlist build(Design design) {
        NetlistBuilder b = new NetlistBuilder(design);
        if (design.entityName != null) {
            b.run();
        }
        return b.netlist;
    }

    private NetRef net(String key, String name) {
        return nets.computeIfAbsent(key, k -> new NetRef(k, name));
    }

    private void warn(int line, String text) {
        if (netlist.messages.stream().noneMatch(m -> m.text().equals(text))) {
            netlist.messages.add(new Design.Message(line, text, false));
        }
    }

    private void run() {
        // 1. Entradas: columna izquierda, en el orden en que se declaran.
        for (Decl p : design.ports) {
            decls.put(p.key(), p);
            if (p.mode() == Mode.IN || p.mode() == Mode.INOUT) {
                Node in = new Node(Kind.INPUT, p.name());
                in.bus = p.bus();
                netlist.nodes.add(in);
                net(p.key(), p.name()).driver = in;
            }
        }
        for (Decl s : design.signals) {
            decls.put(s.key(), s);
        }
        design.constants.forEach((key, value) -> {
            net(key, key).alias = build(value, key).ref();
        });

        // 2. Asignaciones concurrentes.
        Set<String> assigned = new HashSet<>();
        for (Design.Assignment a : design.assignments) {
            Decl d = decls.get(a.targetKey());
            if (d != null && d.mode() == Mode.IN) {
                netlist.messages.add(new Design.Message(a.line(),
                        "No se puede asignar un valor a la entrada '" + a.targetName() + "'", true));
                continue;
            }
            if (!assigned.add(a.targetKey())) {
                if (!a.indexed()) {
                    warn(a.line(), "'" + a.targetName() + "' tiene varias asignaciones; se dibuja la primera.");
                }
                continue;
            }
            NetRef target = net(a.targetKey(), a.targetName());
            NetRef value = build(a.expr(), a.targetKey()).ref();
            boolean isPort = d != null && d.mode() != null;
            if (value.key == null && value.driver != null && value.driver.netLabel == null
                    && !value.driver.kind.isPort()) {
                target.driver = value.driver;
                if (!isPort) {
                    value.driver.netLabel = a.targetName();
                }
                value.driver.bus |= d != null && d.bus();
            } else {
                target.alias = value;
            }
        }

        // 3. Salidas: columna derecha.
        for (Decl p : design.ports) {
            boolean isOut = p.mode() == Mode.OUT || p.mode() == Mode.BUFFER
                    || (p.mode() == Mode.INOUT && assigned.contains(p.key()));
            if (!isOut) {
                continue;
            }
            Node out = new Node(Kind.OUTPUT, p.name());
            out.bus = p.bus();
            out.pins.add(new Pin(null, null, net(p.key(), p.name())));
            netlist.nodes.add(out);
            if (!assigned.contains(p.key())) {
                Integer at = design.assignedInSkipped.get(p.key());
                warn(at != null ? at : p.line(), at != null
                        ? "La salida '" + p.name() + "' se asigna dentro de un bloque que aún no se dibuja (línea "
                        + at + "); aparece sin conexión."
                        : "La salida '" + p.name() + "' no tiene ninguna asignación.");
            }
        }

        // 4. Resolver conexiones.
        for (Node n : new ArrayList<>(netlist.nodes)) {
            for (Pin pin : n.pins) {
                resolve(pin);
            }
        }

        // 5. Propagar "es vector" a través de las compuertas lógicas (cable grueso).
        boolean changed = true;
        for (int iter = 0; changed && iter < netlist.nodes.size(); iter++) {
            changed = false;
            for (Node n : netlist.nodes) {
                boolean logic = n.kind.commutative() || n.kind == Kind.NOT;
                if (logic && !n.bus && n.pins.stream().anyMatch(p -> p.source != null && p.source.bus)) {
                    n.bus = true;
                    changed = true;
                }
            }
        }
    }

    // ------------------------------------------------------------ expresiones

    private Src build(Expr e, String targetKey) {
        return switch (e) {
            case Expr.Ref r -> {
                if (!decls.containsKey(r.key()) && !design.constants.containsKey(r.key())
                        && warnedUndeclared.add(r.key())) {
                    warn(0, "'" + r.name() + "' no está declarado.");
                }
                yield new Src(net(r.key(), r.name()), r.index());
            }
            case Expr.Lit l -> l.text().equalsIgnoreCase("unaffected")
                    ? new Src(nets.get(targetKey), null)
                    : new Src(constant(l.text()), null);
            case Expr.Op op -> buildOp(op, targetKey);
            case Expr.Cond c -> {
                Src result = c.elseValue() != null
                        ? build(c.elseValue(), targetKey)
                        : new Src(nets.get(targetKey), null);     // sin else: conserva su valor
                for (int i = c.conds().size() - 1; i >= 0; i--) {
                    Src value = build(c.values().get(Math.min(i, c.values().size() - 1)), targetKey);
                    Src sel = build(c.conds().get(i), targetKey);
                    result = gate(Kind.MUX, "MUX", List.of(result, value, sel), List.of("0", "1", "s"));
                }
                yield result;
            }
            case Expr.Select s -> {
                List<Src> ins = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                for (int i = 0; i < s.values().size(); i++) {
                    ins.add(build(s.values().get(i), targetKey));
                    labels.add(choiceLabel(s.choices().get(i)));
                }
                ins.add(build(s.selector(), targetKey));
                labels.add("s");
                yield gate(Kind.MUX, "MUX", ins, labels);
            }
        };
    }

    private static String choiceLabel(String choice) {
        String c = choice.trim();
        if (c.equalsIgnoreCase("others")) {
            return "*";
        }
        return c.replace("'", "").replace("\"", "");
    }

    private NetRef constant(String text) {
        NetRef r = new NetRef(null, null);
        r.constant = text;
        return r;
    }

    private Src buildOp(Expr.Op op, String targetKey) {
        List<Expr> args = op.args();
        switch (op.op()) {
            case "not" -> {
                if (args.get(0) instanceof Expr.Op(String inner, List<Expr> innerArgs)) {
                    Kind k = switch (inner) {
                        case "and" -> Kind.NAND;
                        case "or" -> Kind.NOR;
                        case "xor" -> Kind.XNOR;
                        default -> null;
                    };
                    if (k != null) {
                        return gate(k, null, buildAll(flatten(inner, innerArgs), targetKey), null);
                    }
                }
                return gate(Kind.NOT, null, buildAll(args, targetKey), null);
            }
            case "and", "or", "xor" -> {
                Kind k = Kind.valueOf(op.op().toUpperCase());
                return gate(k, null, buildAll(flatten(op.op(), args), targetKey), null);
            }
            case "nand", "nor", "xnor" -> {
                return gate(Kind.valueOf(op.op().toUpperCase()), null, buildAll(args, targetKey), null);
            }
            case "=", "/=" -> {
                // s = '1' es s; s = '0' es not s.
                Expr a = args.get(0);
                Expr b = args.get(1);
                if (a instanceof Expr.Lit) {
                    Expr t = a;
                    a = b;
                    b = t;
                }
                if (b instanceof Expr.Lit(String lit) && (lit.equals("'1'") || lit.equals("'0'"))) {
                    boolean positive = lit.equals("'1'") == op.op().equals("=");
                    return positive ? build(a, targetKey)
                            : gate(Kind.NOT, null, List.of(build(a, targetKey)), null);
                }
                return gate(Kind.BLOCK, op.op().equals("=") ? "=" : "≠", buildAll(args, targetKey), null);
            }
            default -> {
                return gate(Kind.BLOCK, op.op(), buildAll(args, targetKey), null);
            }
        }
    }

    /** (a and b) and c  →  and(a, b, c) */
    private static List<Expr> flatten(String op, List<Expr> args) {
        List<Expr> out = new ArrayList<>();
        for (Expr a : args) {
            if (a instanceof Expr.Op(String o, List<Expr> inner) && o.equals(op)) {
                out.addAll(flatten(op, inner));
            } else {
                out.add(a);
            }
        }
        return out;
    }

    private List<Src> buildAll(List<Expr> args, String targetKey) {
        List<Src> out = new ArrayList<>();
        for (Expr a : args) {
            out.add(build(a, targetKey));
        }
        return out;
    }

    /** Crea (o reutiliza, si ya existe una idéntica) una compuerta. */
    private Src gate(Kind kind, String label, List<Src> inputs, List<String> pinLabels) {
        List<Object> ids = new ArrayList<>();
        for (Src s : inputs) {
            ids.add(s.ref().constant != null ? s.ref().constant : new IdentityKey(s.ref()));
            ids.add(s.tag() == null ? "" : s.tag());
        }
        if (kind.commutative()) {
            List<List<Object>> pairs = new ArrayList<>();
            for (int i = 0; i < ids.size(); i += 2) {
                pairs.add(List.of(ids.get(i), ids.get(i + 1)));
            }
            pairs.sort((x, y) -> Integer.compare(x.hashCode(), y.hashCode()));
            ids = new ArrayList<>();
            pairs.forEach(ids::addAll);
        }
        List<Object> key = List.of(kind, label == null ? "" : label, ids);
        NetRef existing = shared.get(key);
        if (existing != null) {
            return new Src(existing, null);
        }
        Node node = new Node(kind, label);
        for (int i = 0; i < inputs.size(); i++) {
            Src s = inputs.get(i);
            String pl = pinLabels == null ? null : pinLabels.get(i);
            node.pins.add(new Pin(pl, s.tag(), s.ref()));
        }
        netlist.nodes.add(node);
        NetRef out = new NetRef(null, null);
        out.driver = node;
        shared.put(key, out);
        return new Src(out, null);
    }

    /** Clave por identidad para el mapa de compuertas compartidas. */
    private record IdentityKey(Object o) {
        @Override
        public boolean equals(Object other) {
            return other instanceof IdentityKey k && k.o == o;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(o);
        }
    }

    // ------------------------------------------------------------ resolución

    private boolean isOutputPort(String key) {
        Decl d = decls.get(key);
        return d != null && d.mode() != null && d.mode() != Mode.IN;
    }

    private void resolve(Pin pin) {
        NetRef r = pin.ref;
        Set<NetRef> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        while (r != null && r.driver == null && r.constant == null && r.alias != null) {
            if (!seen.add(r)) {
                warn(0, "Asignaciones circulares entre señales ('" + r.name + "').");
                return;
            }
            r = r.alias;
        }
        if (r == null) {
            return;
        }
        if (r.driver != null) {
            pin.source = r.driver;
        } else if (r.constant != null) {
            pin.constant = r.constant;
        } else if (r.key != null && !isOutputPort(r.key)) {
            // Señal leída pero nunca asignada: se dibuja como una entrada más.
            Node in = new Node(Kind.INPUT, r.name);
            in.implicit = true;
            Decl d = decls.get(r.key);
            in.bus = d != null && d.bus();
            Integer at = design.assignedInSkipped.get(r.key);
            if (at != null) {
                warn(at, "La señal '" + r.name + "' se asigna dentro de un bloque que aún no se dibuja (línea "
                        + at + "); aparece como una entrada.");
            } else if (d != null) {
                warn(d.line(), "La señal '" + r.name + "' se usa pero nunca se le asigna un valor.");
            }
            netlist.nodes.add(in);
            r.driver = in;
            pin.source = in;
        }
    }
}
