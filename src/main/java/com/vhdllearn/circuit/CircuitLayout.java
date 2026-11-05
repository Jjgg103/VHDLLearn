package com.vhdllearn.circuit;

import com.vhdllearn.circuit.Node.Kind;
import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Coloca y enruta el circuito con un dibujo por capas (método de Sugiyama):
 *
 * <ol>
 * <li>Capas: las entradas declaradas en la columna 0 (izquierda), las salidas
 * en la última, y cada compuerta en la capa más temprana posible. Los lazos de
 * realimentación se rompen invirtiendo aristas.</li>
 * <li>Los cables que saltan varias capas pasan por nodos ficticios, uno por
 * señal y capa, para que también cuenten en la minimización de cruces.</li>
 * <li>Orden dentro de cada capa: barrido de baricentros hacia la derecha y
 * hacia la izquierda, conservando el mejor orden; después transposición de
 * vecinos. En compuertas conmutativas (AND, OR, ...) también se permutan las
 * entradas para evitar cruces junto a la compuerta.</li>
 * <li>Coordenadas verticales: se busca que los cables queden rectos
 * (regresión isotónica respetando el orden y la separación).</li>
 * <li>Enrutado ortogonal: cada señal usa un carril vertical en el canal entre
 * capas, y el orden de los carriles se elige para minimizar cruces.</li>
 * </ol>
 */
public final class CircuitLayout {

    // ---------------------------------------------------------- geometría
    public static final Font LABEL_FONT = new Font(Font.SANS_SERIF, Font.BOLD, 13);
    public static final Font SMALL_FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 11);
    private static final FontRenderContext FRC = new FontRenderContext(null, true, true);

    public static final double BUBBLE = 8;
    private static final double GATE_BODY = 44;
    private static final double PIN_SPACING = 20;
    private static final double PORT_H = 24;
    private static final double NODE_GAP = 26;
    private static final double DUMMY_GAP = 12;
    private static final double TRACK_SPACING = 10;
    private static final double GAP_MIN = 44;
    private static final double CONST_RESERVE = 30;
    private static final double MARGIN = 24;

    // ---------------------------------------------------------- resultado

    /** Segmento de cable (horizontal o vertical). */
    public record Segment(double x1, double y1, double x2, double y2, boolean bus, Node net) {
        boolean vertical() {
            return x1 == x2;
        }
    }

    public final Map<Node, Rectangle2D> boxes = new LinkedHashMap<>();
    public final List<Segment> segments = new ArrayList<>();
    public final List<Point2D> junctions = new ArrayList<>();
    /** Etiquetas de señales internas: posición de inicio del texto (línea base). */
    public final Map<Node, Point2D> netLabelPos = new IdentityHashMap<>();
    public double width;
    public double height;
    /** Cruces de cables en el dibujo final. */
    public int crossings;

    // ---------------------------------------------------------- estado interno

    private static final class LNode {
        final Node node;        // null en nodos ficticios
        final Node net;         // señal que transporta (nodo ficticio)
        int layer;
        int order;
        double top;
        double h;
        double w;

        LNode(Node node, Node net, int layer) {
            this.node = node;
            this.net = net;
            this.layer = layer;
        }

        boolean dummy() {
            return node == null;
        }
    }

    /** Punto donde un cable toca un canal: lado izquierdo o derecho del canal. */
    private static final class Attach {
        private final LNode ln;
        private final int pin;        // -1 = salida del nodo o nodo ficticio

        Attach(LNode ln, int pin) {
            this.ln = ln;
            this.pin = pin;
        }

        LNode ln() {
            return ln;
        }

        int pin() {
            return pin;
        }
    }

    /** Parte de una señal dentro de un canal (entre la capa g y la g+1). */
    private static final class GapNet {
        final Node driver;
        final List<Attach> left = new ArrayList<>();
        final List<Attach> right = new ArrayList<>();
        double trackX;
        double lo;
        double hi;

        GapNet(Node driver) {
            this.driver = driver;
        }
    }

    /** Arista entre capas consecutivas, para contar cruces y baricentros. */
    private record Edge(LNode from, LNode to, int pin) {
    }

    private final Netlist netlist;
    private final Map<Node, LNode> lnodes = new IdentityHashMap<>();
    private final List<List<LNode>> layers = new ArrayList<>();
    private final List<Map<Node, GapNet>> gaps = new ArrayList<>();
    private final List<List<Edge>> gapEdges = new ArrayList<>();
    private final Map<LNode, List<Edge>> inEdges = new IdentityHashMap<>();
    private final Map<LNode, List<Edge>> outEdges = new IdentityHashMap<>();
    private final Map<LNode, List<Attach>> attachesLeftOf = new IdentityHashMap<>();
    private final Map<LNode, List<Attach>> attachesRightOf = new IdentityHashMap<>();
    private final Map<Attach, GapNet> attachNet = new HashMap<>();

    private final boolean alap;
    private final int seed;
    /** Orden de pines elegido para este dibujo. */
    private final Map<Node, List<Pin>> pinOrder = new IdentityHashMap<>();
    /** Longitud total de cable (desempate entre estrategias). */
    private double wireLength;

    private CircuitLayout(Netlist netlist, boolean alap, int seed) {
        this.netlist = netlist;
        this.alap = alap;
        this.seed = seed;
    }

    /** Tiempo máximo para probar estrategias alternativas. */
    private static final long BUDGET_NANOS = 150_000_000L;
    private static final int SEEDS = 6;

    /**
     * Prueba varias estrategias (capas lo antes / lo más tarde posible y
     * distintos órdenes iniciales) y devuelve el dibujo con menos cruces
     * reales; a igualdad de cruces, el de cables más cortos.
     */
    public static CircuitLayout compute(Netlist netlist) {
        if (netlist.isEmpty()) {
            return new CircuitLayout(netlist, false, 0);
        }
        long start = System.nanoTime();
        CircuitLayout best = null;
        outer:
        for (int seed = 0; seed < SEEDS; seed++) {
            for (boolean alap : new boolean[]{false, true}) {
                CircuitLayout l = new CircuitLayout(netlist, alap, seed);
                l.run();
                if (best == null || l.crossings < best.crossings
                        || (l.crossings == best.crossings && l.wireLength < best.wireLength - 1)) {
                    best = l;
                }
                if (best.crossings == 0 && seed > 0 || System.nanoTime() - start > BUDGET_NANOS) {
                    break outer;
                }
            }
        }
        // Cada intento permuta los pines de las compuertas conmutativas: aplicar los del elegido.
        best.pinOrder.forEach((n, pins) -> {
            n.pins.clear();
            n.pins.addAll(pins);
        });
        return best;
    }

    private void run() {
        assignLayers();
        buildDummiesAndGaps();
        orderLayers();
        assignPins();
        computeSizes();
        assignY();
        snapStraight();
        routeAndPlaceX();
        countCrossings();
        for (Node n : netlist.nodes) {
            pinOrder.put(n, new ArrayList<>(n.pins));
        }
        for (Segment sg : segments) {
            wireLength += Math.abs(sg.x2() - sg.x1()) + Math.abs(sg.y2() - sg.y1());
        }
    }

    // =====================================================================
    // 1. Capas
    // =====================================================================

    private void assignLayers() {
        List<Node> nodes = netlist.nodes;
        // Aristas hacia atrás (realimentación) mediante DFS desde las entradas.
        Set<Pin> backPins = new HashSet<>();
        Map<Node, List<Pin>> consumers = new IdentityHashMap<>();
        for (Node n : nodes) {
            for (Pin p : n.pins) {
                if (p.source != null) {
                    consumers.computeIfAbsent(p.source, k -> new ArrayList<>()).add(p);
                }
            }
        }
        Map<Pin, Node> pinOwner = new IdentityHashMap<>();
        for (Node n : nodes) {
            for (Pin p : n.pins) {
                pinOwner.put(p, n);
            }
        }
        Map<Node, Integer> state = new IdentityHashMap<>();   // 1 = en pila, 2 = terminado
        List<Node> roots = new ArrayList<>();
        nodes.stream().filter(n -> n.kind == Kind.INPUT).forEach(roots::add);
        nodes.stream().filter(n -> n.kind != Kind.INPUT).forEach(roots::add);
        for (Node root : roots) {
            if (state.containsKey(root)) {
                continue;
            }
            Deque<Object[]> stack = new ArrayDeque<>();
            stack.push(new Object[]{root, 0});
            state.put(root, 1);
            while (!stack.isEmpty()) {
                Object[] frame = stack.peek();
                Node n = (Node) frame[0];
                int i = (Integer) frame[1];
                List<Pin> outs = consumers.getOrDefault(n, List.of());
                if (i < outs.size()) {
                    frame[1] = i + 1;
                    Pin p = outs.get(i);
                    Node m = pinOwner.get(p);
                    Integer s = state.get(m);
                    if (s == null) {
                        state.put(m, 1);
                        stack.push(new Object[]{m, 0});
                    } else if (s == 1) {
                        backPins.add(p);
                    }
                } else {
                    state.put(n, 2);
                    stack.pop();
                }
            }
        }

        // Camino más largo desde las entradas (orden topológico sin aristas hacia atrás).
        Map<Node, Integer> indeg = new IdentityHashMap<>();
        for (Node n : nodes) {
            int d = 0;
            for (Pin p : n.pins) {
                if (p.source != null && !backPins.contains(p)) {
                    d++;
                }
            }
            indeg.put(n, d);
        }
        Map<Node, Integer> layer = new IdentityHashMap<>();
        Deque<Node> queue = new ArrayDeque<>();
        List<Node> topo = new ArrayList<>();
        for (Node n : nodes) {
            layer.put(n, n.kind == Kind.INPUT ? 0 : 1);
            if (indeg.get(n) == 0) {
                queue.add(n);
            }
        }
        while (!queue.isEmpty()) {
            Node n = queue.poll();
            topo.add(n);
            for (Pin p : consumers.getOrDefault(n, List.of())) {
                if (backPins.contains(p)) {
                    continue;
                }
                Node m = pinOwner.get(p);
                layer.put(m, Math.max(layer.get(m), layer.get(n) + 1));
                if (indeg.merge(m, -1, Integer::sum) == 0) {
                    queue.add(m);
                }
            }
        }

        int maxGate = 0;
        for (Node n : nodes) {
            if (n.kind != Kind.OUTPUT) {
                maxGate = Math.max(maxGate, layer.get(n));
            }
        }
        int outLayer = maxGate + 1;
        int count = outLayer + 1;
        if (alap) {
            // Lo más tarde posible: cada compuerta justo antes de su primer consumidor.
            for (int i = topo.size() - 1; i >= 0; i--) {
                Node n = topo.get(i);
                if (n.kind.isPort()) {
                    continue;
                }
                int l = maxGate;
                for (Pin p : consumers.getOrDefault(n, List.of())) {
                    Node m = pinOwner.get(p);
                    if (!backPins.contains(p)) {
                        l = Math.min(l, m.kind == Kind.OUTPUT ? maxGate : layer.get(m) - 1);
                    }
                }
                layer.put(n, Math.max(layer.get(n), l));
            }
        }
        for (int i = 0; i < count; i++) {
            layers.add(new ArrayList<>());
        }
        for (Node n : nodes) {
            int l = switch (n.kind) {
                case INPUT -> 0;
                case OUTPUT -> outLayer;
                default -> Math.min(layer.get(n), maxGate);
            };
            LNode ln = new LNode(n, null, l);
            lnodes.put(n, ln);
            layers.get(l).add(ln);
        }
    }

    // =====================================================================
    // 2. Nodos ficticios y canales
    // =====================================================================

    private void buildDummiesAndGaps() {
        int count = layers.size();
        for (int g = 0; g < count - 1; g++) {
            gaps.add(new LinkedHashMap<>());
        }
        // Destinos de cada señal.
        Map<Node, List<Attach>> targets = new LinkedHashMap<>();
        for (Node n : netlist.nodes) {
            for (int i = 0; i < n.pins.size(); i++) {
                Pin p = n.pins.get(i);
                if (p.source != null) {
                    targets.computeIfAbsent(p.source, k -> new ArrayList<>()).add(new Attach(lnodes.get(n), i));
                }
            }
        }
        for (Map.Entry<Node, List<Attach>> e : targets.entrySet()) {
            Node driver = e.getKey();
            LNode d = lnodes.get(driver);
            int ld = d.layer;
            int lo = Integer.MAX_VALUE;
            int hi = Integer.MIN_VALUE;
            for (Attach t : e.getValue()) {
                lo = Math.min(lo, t.ln().layer);
                hi = Math.max(hi, t.ln().layer);
            }
            // Ficticios: hacia delante (ld+1 .. hi-1) y de vuelta (lo .. ld) si hay realimentación.
            Map<Integer, LNode> dummies = new HashMap<>();
            for (int l = ld + 1; l <= hi - 1; l++) {
                dummies.put(l, newDummy(driver, l));
            }
            if (lo <= ld) {
                for (int l = lo; l <= ld; l++) {
                    dummies.put(l, newDummy(driver, l));
                }
            }
            // Salida del nodo: canal ld (si existe a la derecha).
            if (ld < count - 1 && (hi > ld || lo <= ld)) {
                addAttach(ld, driver, new Attach(d, -1), true);
            }
            for (Map.Entry<Integer, LNode> de : dummies.entrySet()) {
                int l = de.getKey();
                if (l - 1 >= 0) {
                    addAttach(l - 1, driver, new Attach(de.getValue(), -1), false);
                }
                if (l < count - 1) {
                    addAttach(l, driver, new Attach(de.getValue(), -1), true);
                }
            }
            for (Attach t : e.getValue()) {
                addAttach(t.ln().layer - 1, driver, t, false);
            }
        }
        // Aristas entre capas consecutivas (izquierda × derecha de cada señal en cada canal).
        for (int g = 0; g < gaps.size(); g++) {
            List<Edge> edges = new ArrayList<>();
            for (GapNet gn : gaps.get(g).values()) {
                for (Attach a : gn.left) {
                    for (Attach b : gn.right) {
                        Edge edge = new Edge(a.ln(), b.ln(), b.pin());
                        edges.add(edge);
                        outEdges.computeIfAbsent(a.ln(), k -> new ArrayList<>()).add(edge);
                        inEdges.computeIfAbsent(b.ln(), k -> new ArrayList<>()).add(edge);
                    }
                }
            }
            gapEdges.add(edges);
        }
    }

    private LNode newDummy(Node driver, int layer) {
        LNode ln = new LNode(null, driver, layer);
        layers.get(layer).add(ln);
        return ln;
    }

    private void addAttach(int gap, Node driver, Attach a, boolean leftSide) {
        if (gap < 0 || gap >= gaps.size()) {
            return;
        }
        GapNet gn = gaps.get(gap).computeIfAbsent(driver, GapNet::new);
        (leftSide ? gn.left : gn.right).add(a);
        (leftSide ? attachesRightOf : attachesLeftOf).computeIfAbsent(a.ln(), k -> new ArrayList<>()).add(a);
        attachNet.put(a, gn);
    }

    // =====================================================================
    // 3. Orden dentro de cada capa (minimización de cruces)
    // =====================================================================

    private void orderLayers() {
        // Orden inicial: entradas como se declararon; el resto por baricentro.
        java.util.Random rnd = new java.util.Random(seed);
        for (List<LNode> layer : layers) {
            if (seed > 0) {
                java.util.Collections.shuffle(layer, rnd);
            }
            renumber(layer);
        }
        sweep(true);
        assignPins();
        int best = totalCrossings();
        int[][] bestOrder = snapshot();
        for (int iter = 0; iter < 24 && best > 0; iter++) {
            sweep(iter % 2 == 1);
            assignPins();
            int c = totalCrossings();
            if (c < best) {
                best = c;
                bestOrder = snapshot();
            }
        }
        restore(bestOrder);
        assignPins();
        transpose();
    }

    private void sweep(boolean down) {
        if (down) {
            for (int l = 1; l < layers.size(); l++) {
                sortByBarycenter(layers.get(l), true);
            }
        } else {
            for (int l = layers.size() - 2; l >= 0; l--) {
                sortByBarycenter(layers.get(l), false);
            }
        }
    }

    private void sortByBarycenter(List<LNode> layer, boolean fromLeft) {
        Map<LNode, Double> bary = new IdentityHashMap<>();
        // Nodos sin vecinos: conservan su posición relativa.
        for (LNode u : layer) {
            List<Edge> edges = (fromLeft ? inEdges : outEdges).getOrDefault(u, List.of());
            if (edges.isEmpty()) {
                bary.put(u, (double) u.order);
                continue;
            }
            double sum = 0;
            for (Edge e : edges) {
                sum += fromLeft ? e.from().order : e.to().order + pinFraction(e);
            }
            bary.put(u, sum / edges.size());
        }
        layer.sort(Comparator.comparingDouble(bary::get));
        renumber(layer);
    }

    private static double pinFraction(Edge e) {
        LNode t = e.to();
        if (t.dummy() || t.node.pins.size() <= 1) {
            return 0;
        }
        return (e.pin() + 0.5) / t.node.pins.size() - 0.5;
    }

    private static void renumber(List<LNode> layer) {
        for (int i = 0; i < layer.size(); i++) {
            layer.get(i).order = i;
        }
    }

    private int[][] snapshot() {
        int[][] s = new int[layers.size()][];
        for (int l = 0; l < layers.size(); l++) {
            List<LNode> layer = layers.get(l);
            s[l] = new int[layer.size()];
            for (int i = 0; i < layer.size(); i++) {
                s[l][i] = layer.get(i).order;
            }
        }
        return s;
    }

    private void restore(int[][] s) {
        for (int l = 0; l < layers.size(); l++) {
            List<LNode> layer = layers.get(l);
            for (int i = 0; i < layer.size(); i++) {
                layer.get(i).order = s[l][i];
            }
            layer.sort(Comparator.comparingInt(n -> n.order));
        }
    }

    /** Intercambia vecinos mientras eso reduzca los cruces. */
    private void transpose() {
        boolean improved = true;
        for (int round = 0; round < 12 && improved; round++) {
            improved = false;
            for (int l = 0; l < layers.size(); l++) {
                List<LNode> layer = layers.get(l);
                for (int i = 0; i + 1 < layer.size(); i++) {
                    int before = localCrossings(l);
                    swap(layer, i);
                    assignPins();
                    int after = localCrossings(l);
                    if (after < before) {
                        improved = true;
                    } else {
                        swap(layer, i);
                        assignPins();
                    }
                }
            }
        }
    }

    private static void swap(List<LNode> layer, int i) {
        LNode a = layer.get(i);
        LNode b = layer.get(i + 1);
        layer.set(i, b);
        layer.set(i + 1, a);
        a.order = i + 1;
        b.order = i;
    }

    private int localCrossings(int l) {
        int c = 0;
        if (l - 1 >= 0) {
            c += gapCrossings(l - 1);
        }
        if (l + 1 < layers.size()) {
            c += gapCrossings(l);
        }
        // Las capas vecinas dependen de los pines de esta: incluirlas.
        if (l + 2 < layers.size()) {
            c += gapCrossings(l + 1);
        }
        return c;
    }

    private int totalCrossings() {
        int c = 0;
        for (int g = 0; g < gapEdges.size(); g++) {
            c += gapCrossings(g);
        }
        return c;
    }

    /** Cruces entre aristas de un canal según el orden de extremos (y pin). */
    private int gapCrossings(int g) {
        List<Edge> edges = gapEdges.get(g);
        int c = 0;
        for (int i = 0; i < edges.size(); i++) {
            Edge a = edges.get(i);
            int af = a.from().order;
            int at = endKey(a);
            for (int j = i + 1; j < edges.size(); j++) {
                Edge b = edges.get(j);
                int bf = b.from().order;
                int bt = endKey(b);
                if ((af < bf && at > bt) || (af > bf && at < bt)) {
                    c++;
                }
            }
        }
        return c;
    }

    private static int endKey(Edge e) {
        return e.to().order * 256 + Math.max(0, e.pin());
    }

    /**
     * En compuertas conmutativas, asigna las señales a los pines en el mismo
     * orden vertical que tienen sus orígenes, de modo que no se crucen.
     */
    private void assignPins() {
        for (LNode ln : lnodes.values()) {
            Node n = ln.node;
            if (!n.kind.commutative() || n.pins.size() < 2) {
                continue;
            }
            List<Pin> pins = new ArrayList<>(n.pins);
            Map<Pin, Double> key = new IdentityHashMap<>();
            for (Pin p : pins) {
                key.put(p, sourceKey(ln, p));
            }
            pins.sort(Comparator.comparingDouble(key::get));
            if (!pins.equals(n.pins)) {
                // Reasignar pines: actualizar las aristas que apuntan a pines concretos.
                List<Pin> old = new ArrayList<>(n.pins);
                n.pins.clear();
                n.pins.addAll(pins);
                remapPins(ln, old);
            }
        }
    }

    private double sourceKey(LNode target, Pin p) {
        if (p.source == null) {
            return 1e9;                                  // constantes abajo
        }
        int prev = target.layer - 1;
        LNode src = lnodes.get(p.source);
        if (src.layer == prev) {
            return src.order;
        }
        for (LNode d : layers.get(prev)) {
            if (d.dummy() && d.net == p.source) {
                return d.order;
            }
        }
        // Realimentación que llega desde la misma capa: según el ficticio de la capa.
        for (LNode d : layers.get(target.layer)) {
            if (d.dummy() && d.net == p.source) {
                return d.order < target.order ? -1e6 : 1e6;
            }
        }
        return 1e8;
    }

    /** Las aristas guardan índices de pin: tras permutar, recalcularlos. */
    private void remapPins(LNode ln, List<Pin> oldOrder) {
        Node n = ln.node;
        Map<Integer, Integer> map = new HashMap<>();
        for (int i = 0; i < oldOrder.size(); i++) {
            map.put(i, indexOfIdentity(n.pins, oldOrder.get(i)));
        }
        List<Edge> ins = inEdges.getOrDefault(ln, List.of());
        for (int i = 0; i < ins.size(); i++) {
            Edge e = ins.get(i);
            Edge ne = new Edge(e.from(), e.to(), map.get(e.pin()));
            ins.set(i, ne);
            replaceEdge(e, ne);
        }
        List<Attach> atts = attachesLeftOf.getOrDefault(ln, List.of());
        for (int i = 0; i < atts.size(); i++) {
            Attach a = atts.get(i);
            if (a.pin() < 0) {
                continue;
            }
            Attach na = new Attach(ln, map.get(a.pin()));
            atts.set(i, na);
            GapNet gn = attachNet.remove(a);
            attachNet.put(na, gn);
            gn.right.replaceAll(x -> x == a ? na : x);
        }
    }

    private void replaceEdge(Edge old, Edge ne) {
        for (List<Edge> list : gapEdges) {
            list.replaceAll(x -> x == old ? ne : x);
        }
        List<Edge> outs = outEdges.get(old.from());
        if (outs != null) {
            outs.replaceAll(x -> x == old ? ne : x);
        }
    }

    private static int indexOfIdentity(List<Pin> list, Pin p) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == p) {
                return i;
            }
        }
        return -1;
    }

    // =====================================================================
    // 4. Tamaños y coordenadas verticales
    // =====================================================================

    private void computeSizes() {
        for (List<LNode> layer : layers) {
            for (LNode ln : layer) {
                if (ln.dummy()) {
                    ln.h = 0;
                    ln.w = 0;
                    continue;
                }
                Node n = ln.node;
                int k = n.pins.size();
                switch (n.kind) {
                    case INPUT, OUTPUT -> {
                        ln.h = PORT_H;
                        ln.w = textWidth(n.label, LABEL_FONT) + 26;
                    }
                    case NOT -> {
                        ln.h = 30;
                        ln.w = 32 + BUBBLE;
                    }
                    case MUX -> {
                        ln.h = Math.max(50, k * PIN_SPACING + 10);
                        ln.w = 36;
                    }
                    case BLOCK -> {
                        ln.h = Math.max(36, k * PIN_SPACING);
                        ln.w = Math.max(44, textWidth(n.label, LABEL_FONT) + 18);
                    }
                    default -> {
                        ln.h = Math.max(40, k * PIN_SPACING);
                        ln.w = GATE_BODY + (n.kind.inverted() ? BUBBLE : 0);
                    }
                }
            }
        }
    }

    public static double textWidth(String s, Font f) {
        return s == null ? 0 : f.getStringBounds(s, FRC).getWidth();
    }

    /** Desplazamiento vertical del pin i dentro de un nodo de altura h con k pines. */
    public static double pinOffset(int i, int k, double h) {
        return k <= 1 ? h / 2 : (i + 0.5) * h / k;
    }

    private double attachOffset(Attach a) {
        LNode ln = a.ln();
        if (ln.dummy()) {
            return 0;
        }
        return a.pin() < 0 ? ln.h / 2 : pinOffset(a.pin(), ln.node.pins.size(), ln.h);
    }

    private double attachY(Attach a) {
        return a.ln().top + attachOffset(a);
    }

    private void assignY() {
        // Inicial: apilar.
        for (List<LNode> layer : layers) {
            double y = 0;
            LNode prev = null;
            for (LNode ln : layer) {
                if (prev != null) {
                    y += prev.h + spacing(prev, ln);
                }
                ln.top = y;
                prev = ln;
            }
        }
        for (int iter = 0; iter < 12; iter++) {
            boolean down = iter % 2 == 0;
            if (down) {
                for (int l = 0; l < layers.size(); l++) {
                    placeLayer(layers.get(l), l == 0 ? 2 : 0);
                }
            } else {
                for (int l = layers.size() - 1; l >= 0; l--) {
                    placeLayer(layers.get(l), l == layers.size() - 1 ? 2 : 1);
                }
            }
        }
        for (List<LNode> layer : layers) {
            placeLayer(layer, 2);
        }
        // Normalizar.
        double min = Double.MAX_VALUE;
        for (List<LNode> layer : layers) {
            for (LNode ln : layer) {
                min = Math.min(min, ln.top);
            }
        }
        for (List<LNode> layer : layers) {
            for (LNode ln : layer) {
                ln.top += MARGIN - min;
            }
        }
    }

    /**
     * Elimina escalones pequeños: si un nodo casi está alineado con el otro
     * extremo de un cable (y nada se lo impide), lo alinea exactamente.
     */
    private void snapStraight() {
        for (int pass = 0; pass < 3; pass++) {
            for (List<LNode> layer : layers) {
                for (int i = 0; i < layer.size(); i++) {
                    LNode ln = layer.get(i);
                    List<Double> candidates = new ArrayList<>();
                    for (Attach a : attachesLeftOf.getOrDefault(ln, List.of())) {
                        List<Double> ys = partnerYs(a, false);
                        if (ys.size() == 1) {
                            candidates.add(ys.get(0) - attachOffset(a));
                        }
                    }
                    for (Attach a : attachesRightOf.getOrDefault(ln, List.of())) {
                        List<Double> ys = partnerYs(a, true);
                        if (ys.size() == 1) {
                            candidates.add(ys.get(0) - attachOffset(a));
                        }
                    }
                    if (candidates.stream().anyMatch(c -> Math.abs(c - ln.top) < 0.01)) {
                        continue;                        // ya hay un cable recto: no romperlo
                    }
                    LNode prev = i > 0 ? layer.get(i - 1) : null;
                    LNode next = i + 1 < layer.size() ? layer.get(i + 1) : null;
                    double best = Double.NaN;
                    double bestD = 9;
                    for (double c : candidates) {
                        double d = Math.abs(c - ln.top);
                        if (d >= bestD) {
                            continue;
                        }
                        if (prev != null && c < prev.top + prev.h + spacing(prev, ln) - 0.01) {
                            continue;
                        }
                        if (next != null && c + ln.h + spacing(ln, next) > next.top + 0.01) {
                            continue;
                        }
                        best = c;
                        bestD = d;
                    }
                    if (!Double.isNaN(best)) {
                        ln.top = best;
                    }
                }
            }
        }
    }

    private static double spacing(LNode a, LNode b) {
        return a.dummy() || b.dummy() ? DUMMY_GAP : NODE_GAP;
    }

    /**
     * Coloca una capa lo más cerca posible de su posición deseada (que los
     * cables queden rectos) manteniendo el orden y la separación mínima.
     *
     * @param side 0 = según la capa izquierda, 1 = según la derecha, 2 = ambas
     */
    private void placeLayer(List<LNode> layer, int side) {
        int n = layer.size();
        if (n == 0) {
            return;
        }
        double[] target = new double[n];
        double[] weight = new double[n];
        double offset = 0;
        for (int i = 0; i < n; i++) {
            LNode ln = layer.get(i);
            if (i > 0) {
                offset += layer.get(i - 1).h + spacing(layer.get(i - 1), ln);
            }
            double sum = 0;
            int cnt = 0;
            if (side != 1) {
                for (Attach a : attachesLeftOf.getOrDefault(ln, List.of())) {
                    for (double y : partnerYs(a, false)) {
                        sum += y - attachOffset(a);
                        cnt++;
                    }
                }
            }
            if (side != 0) {
                for (Attach a : attachesRightOf.getOrDefault(ln, List.of())) {
                    for (double y : partnerYs(a, true)) {
                        sum += y - attachOffset(a);
                        cnt++;
                    }
                }
            }
            double desired = cnt == 0 ? ln.top : sum / cnt;
            target[i] = desired - offset;
            weight[i] = cnt == 0 ? 0.05 : (ln.dummy() ? 3.0 : 1.0 + 0.2 * cnt);
        }
        double[] z = isotonic(target, weight);
        offset = 0;
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                offset += layer.get(i - 1).h + spacing(layer.get(i - 1), layer.get(i));
            }
            layer.get(i).top = z[i] + offset;
        }
    }

    /** Coordenadas y de los puntos del otro lado del canal para la misma señal. */
    private List<Double> partnerYs(Attach a, boolean aIsLeft) {
        GapNet gn = attachNet.get(a);
        List<Double> ys = new ArrayList<>();
        if (gn == null) {
            return ys;
        }
        List<Attach> others = aIsLeft ? gn.right : gn.left;
        if (others.isEmpty()) {
            others = aIsLeft ? gn.left : gn.right;     // giro en U de una realimentación
        }
        for (Attach o : others) {
            if (o != a) {
                ys.add(attachY(o));
            }
        }
        return ys;
    }

    /** Regresión isotónica ponderada (pool adjacent violators): z no decreciente. */
    private static double[] isotonic(double[] t, double[] w) {
        int n = t.length;
        double[] mean = new double[n];
        double[] wsum = new double[n];
        int[] size = new int[n];
        int blocks = 0;
        for (int i = 0; i < n; i++) {
            mean[blocks] = t[i];
            wsum[blocks] = w[i];
            size[blocks] = 1;
            blocks++;
            while (blocks > 1 && mean[blocks - 2] > mean[blocks - 1]) {
                double ws = wsum[blocks - 2] + wsum[blocks - 1];
                mean[blocks - 2] = (mean[blocks - 2] * wsum[blocks - 2] + mean[blocks - 1] * wsum[blocks - 1]) / ws;
                wsum[blocks - 2] = ws;
                size[blocks - 2] += size[blocks - 1];
                blocks--;
            }
        }
        double[] z = new double[n];
        int idx = 0;
        for (int b = 0; b < blocks; b++) {
            for (int k = 0; k < size[b]; k++) {
                z[idx++] = mean[b];
            }
        }
        return z;
    }

    // =====================================================================
    // 5. Enrutado y coordenadas horizontales
    // =====================================================================

    private void routeAndPlaceX() {
        int count = layers.size();
        double[] colW = new double[count];
        for (int l = 0; l < count; l++) {
            double w = 0;
            for (LNode ln : layers.get(l)) {
                w = Math.max(w, ln.w);
            }
            colW[l] = Math.max(w, 12);
        }

        // Orden de carriles en cada canal y ancho de canal.
        double[] labelReserve = new double[count];
        double[] gapW = new double[Math.max(0, count - 1)];
        List<List<GapNet>> tracks = new ArrayList<>();
        for (int g = 0; g < count - 1; g++) {
            double reserve = 0;
            for (LNode ln : layers.get(g)) {
                if (!ln.dummy() && ln.node.netLabel != null) {
                    reserve = Math.max(reserve, textWidth(ln.node.netLabel, SMALL_FONT) + 10);
                }
            }
            labelReserve[g] = reserve;
            List<GapNet> needTrack = new ArrayList<>();
            for (GapNet gn : gaps.get(g).values()) {
                gn.lo = Double.MAX_VALUE;
                gn.hi = -Double.MAX_VALUE;
                for (Attach a : gn.left) {
                    gn.lo = Math.min(gn.lo, attachY(a));
                    gn.hi = Math.max(gn.hi, attachY(a));
                }
                for (Attach a : gn.right) {
                    gn.lo = Math.min(gn.lo, attachY(a));
                    gn.hi = Math.max(gn.hi, attachY(a));
                }
                if (gn.hi - gn.lo > 0.5) {
                    needTrack.add(gn);
                }
            }
            orderTracks(needTrack);
            tracks.add(needTrack);
            boolean consts = false;
            for (LNode ln : layers.get(g + 1)) {
                if (!ln.dummy() && ln.node.pins.stream().anyMatch(p -> p.constant != null || p.tag != null)) {
                    consts = true;
                }
            }
            gapW[g] = Math.max(GAP_MIN, reserve + (needTrack.size() + 1) * TRACK_SPACING)
                    + (consts ? CONST_RESERVE : 0);
        }

        double[] colX = new double[count];
        colX[0] = MARGIN;
        for (int l = 1; l < count; l++) {
            colX[l] = colX[l - 1] + colW[l - 1] + gapW[l - 1];
        }
        width = colX[count - 1] + colW[count - 1] + MARGIN;

        // Cajas: entradas alineadas a la derecha de su columna; el resto a la izquierda.
        double maxY = 0;
        for (int l = 0; l < count; l++) {
            for (LNode ln : layers.get(l)) {
                if (ln.dummy()) {
                    continue;
                }
                double x = ln.node.kind == Kind.INPUT ? colX[l] + colW[l] - ln.w : colX[l];
                boxes.put(ln.node, new Rectangle2D.Double(x, ln.top, ln.w, ln.h));
                maxY = Math.max(maxY, ln.top + ln.h);
            }
        }
        height = maxY + MARGIN;

        // Cables.
        for (int g = 0; g < count - 1; g++) {
            double start = colX[g] + colW[g] + labelReserve[g];
            List<GapNet> t = tracks.get(g);
            for (int i = 0; i < t.size(); i++) {
                t.get(i).trackX = start + (i + 1) * TRACK_SPACING;
            }
            for (GapNet gn : gaps.get(g).values()) {
                boolean bus = gn.driver.bus;
                if (gn.hi - gn.lo <= 0.5) {
                    double x1 = Double.MAX_VALUE;
                    double x2 = -Double.MAX_VALUE;
                    for (Attach a : gn.left) {
                        x1 = Math.min(x1, leftAttachX(a, colX, colW));
                        x2 = Math.max(x2, leftAttachX(a, colX, colW));
                    }
                    for (Attach a : gn.right) {
                        x1 = Math.min(x1, rightAttachX(a, colX));
                        x2 = Math.max(x2, rightAttachX(a, colX));
                    }
                    if (x2 > x1) {
                        segments.add(new Segment(x1, gn.lo, x2, gn.lo, bus, gn.driver));
                    }
                    continue;
                }
                double tx = gn.trackX;
                segments.add(new Segment(tx, gn.lo, tx, gn.hi, bus, gn.driver));
                Map<Double, Integer> degree = new HashMap<>();
                for (Attach a : gn.left) {
                    double y = attachY(a);
                    segments.add(new Segment(leftAttachX(a, colX, colW), y, tx, y, bus, gn.driver));
                    degree.merge(y, 1, Integer::sum);
                }
                for (Attach a : gn.right) {
                    double y = attachY(a);
                    segments.add(new Segment(tx, y, rightAttachX(a, colX), y, bus, gn.driver));
                    degree.merge(y, 1, Integer::sum);
                }
                for (Map.Entry<Double, Integer> e : degree.entrySet()) {
                    double y = e.getKey();
                    int d = e.getValue() + (y > gn.lo + 0.5 ? 1 : 0) + (y < gn.hi - 0.5 ? 1 : 0);
                    if (d >= 3) {
                        junctions.add(new Point2D.Double(tx, y));
                    }
                }
            }
        }
        // Ficticios: cruzan su columna en horizontal.
        for (int l = 0; l < count; l++) {
            for (LNode ln : layers.get(l)) {
                if (ln.dummy()) {
                    segments.add(new Segment(colX[l], ln.top, colX[l] + colW[l], ln.top, ln.net.bus, ln.net));
                }
            }
        }
        // Etiquetas de señales internas, junto a la salida del nodo.
        for (LNode ln : lnodes.values()) {
            if (ln.node.netLabel != null) {
                Rectangle2D b = boxes.get(ln.node);
                netLabelPos.put(ln.node, new Point2D.Double(b.getMaxX() + 4, b.getCenterY() - 4));
            }
        }
    }

    private double leftAttachX(Attach a, double[] colX, double[] colW) {
        LNode ln = a.ln();
        if (ln.dummy()) {
            return colX[ln.layer] + colW[ln.layer];
        }
        return boxes.get(ln.node).getMaxX();
    }

    private double rightAttachX(Attach a, double[] colX) {
        LNode ln = a.ln();
        if (ln.dummy()) {
            return colX[ln.layer];
        }
        return boxes.get(ln.node).getX();
    }

    /**
     * Ordena los carriles verticales de un canal para minimizar cruces. Si la
     * señal A queda a la izquierda de B, B cruza a A cuando una entrada de B
     * por la izquierda cae dentro del tramo vertical de A, y A cruza a B cuando
     * una salida de A hacia la derecha cae dentro del tramo de B.
     */
    private void orderTracks(List<GapNet> nets) {
        nets.sort(Comparator.comparingDouble(gn -> (gn.lo + gn.hi) / 2));
        int n = nets.size();
        if (n < 2) {
            return;
        }
        int[][] cost = new int[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i != j) {
                    cost[i][j] = trackCost(nets.get(i), nets.get(j));
                }
            }
        }
        int[] perm = new int[n];
        for (int i = 0; i < n; i++) {
            perm[i] = i;
        }
        // Inserción + intercambios de vecinos mientras mejore.
        boolean improved = true;
        for (int round = 0; round < n * n && improved; round++) {
            improved = false;
            for (int i = 0; i + 1 < n; i++) {
                int a = perm[i];
                int b = perm[i + 1];
                if (cost[b][a] < cost[a][b]) {
                    perm[i] = b;
                    perm[i + 1] = a;
                    improved = true;
                }
            }
        }
        List<GapNet> sorted = new ArrayList<>();
        for (int p : perm) {
            sorted.add(nets.get(p));
        }
        nets.clear();
        nets.addAll(sorted);
    }

    /**
     * Coste si {@code a} usa un carril a la izquierda de {@code b}: número de
     * cruces, más una penalización si un tramo horizontal de cada señal queda
     * casi superpuesto al de la otra (se confundirían en el dibujo).
     */
    private int trackCost(GapNet a, GapNet b) {
        int c = 0;
        for (Attach x : b.left) {
            for (Attach y : a.right) {
                if (Math.abs(attachY(x) - attachY(y)) < 7) {
                    c += 2;
                }
            }
        }
        for (Attach x : b.left) {
            double y = attachY(x);
            if (y > a.lo + 0.5 && y < a.hi - 0.5) {
                c++;
            }
        }
        for (Attach x : a.right) {
            double y = attachY(x);
            if (y > b.lo + 0.5 && y < b.hi - 0.5) {
                c++;
            }
        }
        return c;
    }

    // =====================================================================
    // 6. Cruces reales en el dibujo
    // =====================================================================

    private void countCrossings() {
        List<Segment> vs = new ArrayList<>();
        List<Segment> hs = new ArrayList<>();
        for (Segment s : segments) {
            (s.vertical() ? vs : hs).add(s);
        }
        int c = 0;
        for (Segment v : vs) {
            double y1 = Math.min(v.y1(), v.y2());
            double y2 = Math.max(v.y1(), v.y2());
            for (Segment h : hs) {
                if (h.net() == v.net()) {
                    continue;
                }
                double x1 = Math.min(h.x1(), h.x2());
                double x2 = Math.max(h.x1(), h.x2());
                if (v.x1() > x1 + 0.5 && v.x1() < x2 - 0.5 && h.y1() > y1 + 0.5 && h.y1() < y2 - 0.5) {
                    c++;
                }
            }
        }
        crossings = c;
    }
}
