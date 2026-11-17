package com.vhdllearn.vhdl;

import com.vhdllearn.vhdl.Design.Decl;
import com.vhdllearn.vhdl.Design.Mode;
import com.vhdllearn.vhdl.VhdlLexer.Kind;
import com.vhdllearn.vhdl.VhdlLexer.Token;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Analizador sintáctico tolerante a errores para el subconjunto de VHDL que
 * describe lógica combinacional: entidad (puertos), señales de la
 * arquitectura y asignaciones concurrentes (simples, condicionales
 * {@code when/else} y seleccionadas {@code with/select}).
 *
 * <p>Como el código se analiza mientras se escribe, cada sentencia que falla
 * se reporta y se salta, sin detener el análisis del resto.
 */
public final class VhdlParser {

    private static final Set<String> LOGICAL = Set.of("and", "or", "xor", "nand", "nor", "xnor");
    private static final Set<String> RELATIONAL = Set.of("=", "/=", "<", "<=", ">", ">=", "?=");
    private static final Set<String> SHIFT = Set.of("sll", "srl", "sla", "sra", "rol", "ror");
    private static final Set<String> SINGLE_BIT = Set.of("std_logic", "std_ulogic", "bit", "boolean");
    private static final Set<String> INTEGER_TYPES = Set.of("integer", "natural", "positive");

    private static final class ParseError extends RuntimeException {
        final int line;

        ParseError(int line, String msg) {
            super(msg, null, false, false);
            this.line = line;
        }
    }

    private final List<Token> tokens;
    private int pos;
    private final Design design = new Design();
    /** Nombres declarados (puertos, señales, constantes) para distinguir a(0) de f(x). */
    private final Set<String> known = new HashSet<>();
    /** Constantes enteras de la arquitectura ya calculadas, para los rangos de las señales. */
    private final Map<String, Long> intConstants = new HashMap<>();

    private VhdlParser(String source) {
        this.tokens = VhdlLexer.tokenize(source);
    }

    public static Design parse(String source) {
        VhdlParser p = new VhdlParser(source);
        p.parseDesignFile();
        return p.design;
    }

    // ---------------------------------------------------------------- utilidades

    private Token peek() {
        return tokens.get(pos);
    }

    private Token peek(int k) {
        return tokens.get(Math.min(pos + k, tokens.size() - 1));
    }

    private Token next() {
        Token t = tokens.get(pos);
        if (t.kind() != Kind.EOF) {
            pos++;
        }
        return t;
    }

    private boolean atEof() {
        return peek().kind() == Kind.EOF;
    }

    private boolean accept(String s) {
        if (peek().is(s)) {
            next();
            return true;
        }
        return false;
    }

    private Token expect(String s) {
        if (!peek().is(s)) {
            throw new ParseError(peek().line(), "se esperaba '" + s + "' pero se encontró '" + peek().text() + "'");
        }
        return next();
    }

    private Token expectName() {
        if (!peek().isName()) {
            throw new ParseError(peek().line(), "se esperaba un nombre pero se encontró '" + peek().text() + "'");
        }
        return next();
    }

    private void skipPast(String s) {
        while (!atEof() && !peek().is(s)) {
            next();
        }
        next();
    }

    /** Salta {@code ( ... )} equilibrado; el token actual debe ser '('. */
    private String collectParens() {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        do {
            Token t = next();
            if (t.is("(")) {
                depth++;
            } else if (t.is(")")) {
                depth--;
            }
            appendToken(sb, t);
        } while (depth > 0 && !atEof());
        return sb.toString();
    }

    private static void appendToken(StringBuilder sb, Token t) {
        boolean tight = t.is("(") || t.is(")") || t.is(",") || sb.isEmpty()
                || sb.charAt(sb.length() - 1) == '(';
        if (!tight) {
            sb.append(' ');
        }
        sb.append(t.text());
    }

    /** Salta hasta {@code end <kw> [nombre] ;}. */
    private void skipBlock(String kw) {
        while (!atEof()) {
            if (peek().is("end") && peek(1).is(kw)) {
                next();
                next();
                if (peek().isName()) {
                    next();
                }
                accept(";");
                return;
            }
            next();
        }
    }

    private List<Token> nameList() {
        List<Token> names = new ArrayList<>();
        names.add(expectName());
        while (accept(",")) {
            names.add(expectName());
        }
        return names;
    }

    /** Lee una indicación de tipo hasta ';', ')' o ':=' en profundidad 0. */
    private String typeIndication() {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        while (!atEof()) {
            Token t = peek();
            if (depth == 0 && (t.is(";") || t.is(")") || t.is(":="))) {
                break;
            }
            if (t.is("(")) {
                depth++;
            } else if (t.is(")")) {
                depth--;
            }
            appendToken(sb, next());
        }
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    private static boolean isBus(String type) {
        return !SINGLE_BIT.contains(type.trim());
    }

    /** Indicación de tipo con sus tokens, para analizar la restricción. */
    private record Subtype(String text, List<Token> tokens) {
    }

    private Subtype subtype() {
        int start = pos;
        String text = typeIndication();
        return new Subtype(text, tokens.subList(start, pos));
    }

    /** Tokens de una expresión hasta ';', ')' o ',' en profundidad 0 (no los consume). */
    private List<Token> expressionTokens() {
        int start = pos;
        int depth = 0;
        while (!atEof()) {
            Token t = peek();
            if (depth == 0 && (t.is(";") || t.is(")") || t.is(","))) {
                break;
            }
            if (t.is("(")) {
                depth++;
            } else if (t.is(")")) {
                depth--;
            }
            next();
        }
        return tokens.subList(start, pos);
    }

    /** Tipo base, rango calculado (o null) y texto de la restricción de un subtipo. */
    private record TypeInfo(String base, Design.Range range, String rangeText, String problem) {
    }

    /**
     * Analiza {@code [lib.pkg.]tipo [(izq to|downto der)] [range ...]}. Solo los
     * tipos con restricción de índice entre paréntesis reciben {@code range}.
     */
    private TypeInfo typeInfo(List<Token> ts, Scope lookup) {
        int i = 0;
        String base = null;
        while (i < ts.size() && ts.get(i).kind() == Kind.IDENT) {
            base = ts.get(i).lower();
            i++;
            if (i < ts.size() && ts.get(i).is(".")) {
                i++;
            } else {
                break;
            }
        }
        if (i >= ts.size()) {
            return new TypeInfo(base, null, null, null);
        }
        if (ts.get(i).is("range")) {
            return new TypeInfo(base, null, ConstEval.text(ts.subList(i + 1, ts.size())), null);
        }
        if (!ts.get(i).is("(")) {
            return new TypeInfo(base, null, null, null);
        }
        int close = matching(ts, i);
        List<Token> c = ts.subList(i + 1, close < 0 ? ts.size() : close);
        String text = ConstEval.text(c);
        int dir = -1;
        int depth = 0;
        for (int k = 0; k < c.size(); k++) {
            Token t = c.get(k);
            if (t.is("(")) {
                depth++;
            } else if (t.is(")")) {
                depth--;
            } else if (depth == 0 && t.is(",")) {
                return new TypeInfo(base, null, text, "los vectores de varias dimensiones no se analizan");
            } else if (depth == 0 && dir < 0 && (t.is("downto") || t.is("to"))) {
                dir = k;
            }
        }
        if (dir < 0) {
            // (x'range) o (x'reverse_range) de un puerto o señal ya declarado
            if (c.size() == 3 && c.get(0).isName() && c.get(1).is("'")
                    && (c.get(2).is("range") || c.get(2).is("reverse_range"))) {
                try {
                    Design.Range r = lookup.rangeOf(c.get(0).lower(), c.get(0).text());
                    return new TypeInfo(base, c.get(2).is("range") ? r
                            : new Design.Range(r.right(), r.left(), !r.descending()), text, null);
                } catch (ConstEval.Failure f) {
                    return new TypeInfo(base, null, text, f.getMessage());
                }
            }
            return new TypeInfo(base, null, text, "la restricción no tiene la forma 'a downto b' ni 'a to b'");
        }
        try {
            long left = ConstEval.eval(c.subList(0, dir), lookup);
            long right = ConstEval.eval(c.subList(dir + 1, c.size()), lookup);
            return new TypeInfo(base, new Design.Range(left, right, c.get(dir).is("downto")), text, null);
        } catch (ConstEval.Failure f) {
            return new TypeInfo(base, null, text, f.getMessage());
        }
    }

    /** Índice del ')' que cierra el '(' de {@code ts[open]}, o -1. */
    private static int matching(List<Token> ts, int open) {
        int depth = 0;
        for (int k = open; k < ts.size(); k++) {
            if (ts.get(k).is("(")) {
                depth++;
            } else if (ts.get(k).is(")") && --depth == 0) {
                return k;
            }
        }
        return -1;
    }

    /** Crea la declaración; si su rango no se puede calcular, lo anota en ella. */
    private Decl declare(Token n, Mode mode, Subtype st, Scope lookup) {
        TypeInfo ti = typeInfo(st.tokens(), lookup);
        return new Decl(n.lower(), n.text(), mode, isBus(st.text()), n.line(), ti.base(), ti.range(),
                ti.rangeText(), ti.problem());
    }

    private Decl findDecl(String key) {
        for (Decl d : design.ports) {
            if (d.key().equals(key)) {
                return d;
            }
        }
        for (Decl d : design.signals) {
            if (d.key().equals(key)) {
                return d;
            }
        }
        return null;
    }

    /** Resolución de nombres para los rangos: de los puertos (solo genéricos) o de las señales. */
    private final class Scope implements ConstEval.Lookup {
        private final boolean constants;

        Scope(boolean constants) {
            this.constants = constants;
        }

        @Override
        public Long value(String key) throws ConstEval.Failure {
            if (constants && intConstants.containsKey(key)) {
                return intConstants.get(key);
            }
            Design.Generic g = design.generics.get(key);
            if (g == null) {
                return null;
            }
            if (g.value() == null) {
                throw new ConstEval.Failure(g.problem() != null ? g.problem()
                        : "el genérico '" + g.name() + "' no es un entero");
            }
            return g.value();
        }

        /**
         * Rango de un puerto o señal ya declarado. En la lista de puertos no se
         * puede usar otro puerto (VHDL no lo permite: GHDL dice "not visible here").
         */
        Design.Range rangeOf(String key, String name) throws ConstEval.Failure {
            Decl d = findDecl(key);
            if (d == null) {
                throw new ConstEval.Failure("'" + name + "' no está declarado antes");
            }
            if (!constants) {
                throw new ConstEval.Failure("en la lista de puertos no se puede usar otro puerto ('"
                        + name + "')");
            }
            if (d.range() == null) {
                throw new ConstEval.Failure("no se conoce el rango de '" + name + "'");
            }
            return d.range();
        }

        /** {@code x'length}, {@code x'high}, {@code x'low}, {@code x'left}, {@code x'right}. */
        @Override
        public Long attribute(String key, String attr) throws ConstEval.Failure {
            Design.Range r = rangeOf(key, key);
            return switch (attr) {
                case "length" -> r.width();
                case "left" -> r.left();
                case "right" -> r.right();
                case "high" -> Math.max(r.left(), r.right());
                case "low" -> Math.min(r.left(), r.right());
                default -> null;
            };
        }
    }

    private final Scope portScope = new Scope(false);
    private final Scope signalScope = new Scope(true);

    private static boolean isIntegerType(String type) {
        String first = type.trim().split("\\s+")[0];
        return INTEGER_TYPES.contains(first);
    }

    // ------------------------------------------------------------ nivel superior

    private void parseDesignFile() {
        while (!atEof()) {
            try {
                if (peek().is("entity") && peek(1).isName() && peek(2).is("is")) {
                    parseEntity();
                } else if (peek().is("architecture")) {
                    parseArchitecture();
                } else {
                    next();
                }
            } catch (ParseError e) {
                design.error(e.line, e.getMessage());
            }
        }
        if (design.entityName == null) {
            design.error(0, "No se encontró ninguna entidad (entity ... is ... end).");
        }
    }

    private void parseEntity() {
        Token entityTok = expect("entity");
        Token name = expectName();
        expect("is");
        boolean first = design.entityName == null;
        if (first) {
            design.entityName = name.text();
            design.entityLine = entityTok.line();
        }
        if (accept("generic")) {
            parseGenerics(first);
        }
        if (accept("port")) {
            expect("(");
            while (true) {
                List<Token> names = nameList();
                expect(":");
                Mode mode = Mode.IN;
                if (accept("out")) {
                    mode = Mode.OUT;
                } else if (accept("inout")) {
                    mode = Mode.INOUT;
                } else if (accept("buffer")) {
                    mode = Mode.BUFFER;
                } else {
                    accept("in");
                }
                Subtype type = subtype();
                if (accept(":=")) {
                    typeIndication();
                }
                if (first) {
                    for (Token t : names) {
                        String key = t.lower();
                        if (!known.add(key)) {
                            design.error(t.line(), "'" + t.text() + "' está declarado dos veces");
                            continue;
                        }
                        design.ports.add(declare(t, mode, type, portScope));
                    }
                }
                if (accept(";")) {
                    continue;
                }
                expect(")");
                break;
            }
            expect(";");
        }
        skipPast("end");
        accept("entity");
        if (peek().isName()) {
            next();
        }
        Token semi = expect(";");
        if (first) {
            design.entityEndLine = semi.line();
        }
    }

    /**
     * {@code generic ( [constant] N, M : [in] integer [:= expr] ; ... ) ;}. Si la
     * lista usa algo que no se entiende (genéricos de tipo de VHDL-2008...), se
     * avisa y se salta entera, como antes.
     */
    private void parseGenerics(boolean store) {
        if (!peek().is("(")) {
            return;
        }
        int start = pos;
        try {
            expect("(");
            while (true) {
                accept("constant");
                List<Token> names = nameList();
                expect(":");
                accept("in");
                String type = typeIndication();
                List<Token> def = null;
                if (accept(":=")) {
                    def = expressionTokens();
                }
                for (Token n : names) {
                    String key = n.lower();
                    if (!store) {
                        continue;
                    }
                    if (design.generics.containsKey(key)) {
                        design.error(n.line(), "'" + n.text() + "' está declarado dos veces");
                        continue;
                    }
                    Long value = null;
                    String problem = null;
                    if (isIntegerType(type)) {
                        if (def == null) {
                            problem = "el genérico '" + n.text() + "' no tiene valor por defecto";
                        } else {
                            try {
                                value = ConstEval.eval(def, portScope);
                            } catch (ConstEval.Failure f) {
                                problem = "el valor por defecto del genérico '" + n.text() + "' ("
                                        + ConstEval.text(def) + ") no se puede calcular: " + f.getMessage();
                            }
                        }
                    }
                    design.generics.put(key, new Design.Generic(key, n.text(), type, value,
                            def == null ? null : ConstEval.text(def), problem, n.line()));
                }
                if (accept(";")) {
                    continue;
                }
                expect(")");
                break;
            }
            accept(";");
        } catch (ParseError e) {
            design.notes.add(new Design.Message(e.line, "No se entendió la lista de genéricos ("
                    + e.getMessage() + "); se ignora.", false));
            pos = start;
            collectParens();
            accept(";");
        }
    }

    private void parseArchitecture() {
        expect("architecture");
        Token archName = expectName();
        expect("of");
        Token entName = expectName();
        expect("is");

        boolean ours = design.architectureName == null
                && (design.entityName == null || entName.text().equalsIgnoreCase(design.entityName));
        if (!ours) {
            skipBlock("architecture");
            return;
        }
        design.architectureName = archName.text();
        if (design.entityName == null) {
            design.error(entName.line(), "La entidad '" + entName.text() + "' no está declarada");
        }

        // Declaraciones
        while (!atEof() && !peek().is("begin")) {
            try {
                parseDeclaration();
            } catch (ParseError e) {
                design.error(e.line, e.getMessage());
                resync();
            }
        }
        expect("begin");

        // Sentencias concurrentes
        while (!atEof() && !peek().is("end")) {
            int before = pos;
            try {
                parseConcurrentStatement();
            } catch (ParseError e) {
                design.error(e.line, e.getMessage());
                resync();
            }
            if (pos == before) {
                next();
            }
        }
        if (atEof()) {
            design.error(peek().line(), "Falta 'end architecture;'");
            return;
        }
        expect("end");
        accept("architecture");
        if (peek().isName()) {
            next();
        }
        expect(";");
    }

    /** Recuperación tras un error: avanza hasta después de ';' sin consumir 'end'/'begin'. */
    private void resync() {
        while (!atEof() && !peek().is(";") && !peek().is("end") && !peek().is("begin")) {
            next();
        }
        accept(";");
    }

    private void parseDeclaration() {
        Token t = peek();
        if (accept("signal")) {
            List<Token> names = nameList();
            expect(":");
            Subtype type = subtype();
            if (accept(":=")) {
                parseExpression();
            }
            expect(";");
            for (Token n : names) {
                String key = n.lower();
                if (!known.add(key)) {
                    design.error(n.line(), "'" + n.text() + "' está declarado dos veces");
                    continue;
                }
                design.signals.add(declare(n, null, type, signalScope));
            }
        } else if (accept("constant")) {
            List<Token> names = nameList();
            expect(":");
            String type = typeIndication();
            Expr value = null;
            Long intValue = null;
            if (accept(":=")) {
                int start = pos;
                value = parseExpression();
                if (isIntegerType(type)) {
                    try {
                        intValue = ConstEval.eval(tokens.subList(start, pos), signalScope);
                    } catch (ConstEval.Failure f) {
                        // no es calculable: solo afecta a los rangos que la usen, que avisarán
                    }
                }
            }
            expect(";");
            for (Token n : names) {
                known.add(n.lower());
                if (value != null) {
                    design.constants.put(n.lower(), value);
                }
                if (intValue != null) {
                    intConstants.put(n.lower(), intValue);
                }
            }
        } else if (accept("component")) {
            skipBlock("component");
        } else if (t.is("function") || t.is("procedure") || t.is("pure") || t.is("impure")) {
            skipSubprogram();
        } else {
            skipPast(";");
        }
    }

    private void skipSubprogram() {
        accept("pure");
        accept("impure");
        String kind = next().lower();
        Token name = next();
        int depth = 0;
        while (!atEof()) {
            Token t = peek();
            if (depth == 0 && t.is(";")) {          // solo declaración
                next();
                return;
            }
            if (depth == 0 && t.is("is")) {
                break;
            }
            if (t.is("(")) {
                depth++;
            } else if (t.is(")")) {
                depth--;
            }
            next();
        }
        // Cuerpo: hasta "end [function|procedure] [nombre] ;" al nivel exterior.
        while (!atEof()) {
            if (peek().is("end") && (peek(1).is(kind) || peek(1).is(name.text()) || peek(1).is(";"))) {
                next();
                accept(kind);
                if (peek().isName() || peek().kind() == Kind.STRING) {
                    next();
                }
                accept(";");
                return;
            }
            next();
        }
    }

    // ----------------------------------------------------- sentencias concurrentes

    private void parseConcurrentStatement() {
        boolean labeled = false;
        if (peek().isName() && peek(1).is(":")) {
            next();
            next();
            labeled = true;
        }
        accept("postponed");
        Token t = peek();
        int line = t.line();
        if (t.is("process")) {
            int start = pos;
            skipBlock("process");
            noteSkippedTargets(start, pos);
            design.warning(line, "Los bloques 'process' aún no se dibujan (se omiten).");
        } else if (t.is("block")) {
            int start = pos;
            skipBlock("block");
            noteSkippedTargets(start, pos);
            design.warning(line, "Los bloques 'block' aún no se dibujan (se omiten).");
        } else if (t.is("for") || t.is("if") || t.is("case")) {
            int start = pos;
            skipBlock("generate");
            noteSkippedTargets(start, pos);
            design.warning(line, "Las sentencias 'generate' aún no se dibujan (se omiten).");
        } else if (t.is("entity") || t.is("component") || t.is("configuration")
                || (labeled && t.isName() && (peek(1).is("port") || peek(1).is("generic")))) {
            skipInstantiation();
            design.warning(line, "La instanciación de componentes aún no se dibuja (se omite).");
        } else if (t.is("assert")) {
            skipPast(";");
        } else if (t.is("with")) {
            parseSelectedAssignment();
        } else if (t.isName()) {
            parseConditionalAssignment();
        } else {
            throw new ParseError(line, "sentencia no reconocida: '" + t.text() + "'");
        }
    }

    /** Tokens tras los que empieza una sentencia: el {@code <=} que sigue a un nombre ahí es una asignación. */
    private static final Set<String> STATEMENT_START = Set.of(";", "begin", "then", "else", "loop", "=>", ":",
            "generate");

    /**
     * Anota en {@link Design#assignedInSkipped} las señales que se asignan entre los
     * tokens {@code from} y {@code to} (un bloque que no se dibuja). Una asignación es
     * {@code nombre [(...)] [.campo] <=} al principio de una sentencia; así no se
     * confunde con la comparación {@code a <= b} de un {@code if}.
     */
    private void noteSkippedTargets(int from, int to) {
        for (int i = from + 1; i < to && i < tokens.size(); i++) {
            if (!tokens.get(i).is("<=")) {
                continue;
            }
            int j = i - 1;
            while (j > from && (tokens.get(j).is(")") || tokens.get(j - 1).is("."))) {
                if (tokens.get(j).is(")")) {                // nombre(…): saltar el paréntesis
                    int depth = 0;
                    for (; j > from; j--) {
                        if (tokens.get(j).is(")")) {
                            depth++;
                        } else if (tokens.get(j).is("(") && --depth == 0) {
                            break;
                        }
                    }
                    j--;
                } else {
                    j -= 2;                                 // registro.campo
                }
            }
            if (j <= from || !tokens.get(j).isName() || !STATEMENT_START.contains(tokens.get(j - 1).lower())) {
                continue;
            }
            String key = tokens.get(j).lower();
            if (known.contains(key)) {
                design.assignedInSkipped.putIfAbsent(key, tokens.get(j).line());
            }
        }
    }

    private void skipInstantiation() {
        int depth = 0;
        while (!atEof()) {
            Token t = next();
            if (t.is("(")) {
                depth++;
            } else if (t.is(")")) {
                depth--;
            } else if (t.is(";") && depth <= 0) {
                return;
            }
        }
    }

    private record Target(Token name, boolean indexed) {
    }

    private Target parseTarget() {
        Token name = expectName();
        boolean indexed = false;
        if (peek().is("(")) {
            collectParens();
            indexed = true;
        }
        if (!known.contains(name.lower())) {
            design.warning(name.line(), "'" + name.text() + "' no está declarado");
        }
        expect("<=");
        accept("guarded");
        if (accept("transport")) {
            // nada
        } else if (accept("reject")) {
            while (!atEof() && !peek().is("inertial") && !peek().is(";")) {
                next();
            }
            accept("inertial");
        } else {
            accept("inertial");
        }
        return new Target(name, indexed);
    }

    private void addAssignment(Target target, Expr expr) {
        Token n = target.name();
        if (target.indexed()) {
            design.warning(n.line(), "Las asignaciones a bits sueltos (" + n.text()
                    + "(i) <= ...) se dibujan como si fueran a la señal completa.");
        }
        design.assignments.add(new Design.Assignment(n.lower(), n.text(), target.indexed(), expr, n.line()));
    }

    /** {@code y <= a and b;} o {@code y <= a when c else b;} */
    private void parseConditionalAssignment() {
        Target target = parseTarget();
        Expr first = parseWaveform(true);
        if (!peek().is("when")) {
            expect(";");
            addAssignment(target, first);
            return;
        }
        List<Expr> values = new ArrayList<>();
        List<Expr> conds = new ArrayList<>();
        values.add(first);
        Expr elseValue = null;
        while (accept("when")) {
            conds.add(parseExpression());
            if (!accept("else")) {
                break;
            }
            Expr v = parseWaveform(true);
            if (peek().is("when")) {
                values.add(v);
            } else {
                elseValue = v;
                break;
            }
        }
        expect(";");
        addAssignment(target, new Expr.Cond(values, conds, elseValue));
    }

    /** {@code with s select y <= a when '0', b when others;} */
    private void parseSelectedAssignment() {
        expect("with");
        Expr selector = parseExpression();
        expect("select");
        accept("?");
        Target target = parseTarget();
        List<Expr> values = new ArrayList<>();
        List<String> choices = new ArrayList<>();
        while (true) {
            values.add(parseWaveform(false));
            expect("when");
            StringBuilder sb = new StringBuilder();
            int depth = 0;
            while (!atEof()) {
                Token t = peek();
                if (depth == 0 && (t.is(",") || t.is(";"))) {
                    break;
                }
                if (t.is("(")) {
                    depth++;
                } else if (t.is(")")) {
                    depth--;
                }
                appendToken(sb, next());
            }
            choices.add(sb.toString());
            if (!accept(",")) {
                break;
            }
        }
        expect(";");
        addAssignment(target, new Expr.Select(selector, values, choices));
    }

    /** Valor con retardos opcionales: {@code a after 5 ns, b after 10 ns}. Se dibuja el primero. */
    private Expr parseWaveform(boolean allowMultiple) {
        Expr value = peek().is("unaffected") ? new Expr.Lit(next().text()) : parseExpression();
        skipAfter();
        while (allowMultiple && accept(",")) {
            parseExpression();
            skipAfter();
        }
        return value;
    }

    private void skipAfter() {
        if (accept("after")) {
            while (!atEof() && !peek().is(",") && !peek().is(";") && !peek().is("when") && !peek().is("else")) {
                next();
            }
        }
    }

    // ------------------------------------------------------------- expresiones

    private Expr parseExpression() {
        Expr left = parseRelation();
        if (!LOGICAL.contains(peek().lower()) || peek().kind() != Kind.IDENT) {
            return left;
        }
        String op = peek().lower();
        List<Expr> args = new ArrayList<>();
        args.add(left);
        while (peek().kind() == Kind.IDENT && LOGICAL.contains(peek().lower())) {
            Token opTok = next();
            String o = opTok.lower();
            if (!o.equals(op)) {
                design.warning(opTok.line(), "VHDL exige paréntesis al mezclar operadores lógicos distintos ('"
                        + op + "' y '" + o + "').");
                args = new ArrayList<>(List.of(new Expr.Op(op, args)));
                op = o;
            } else if ((o.equals("nand") || o.equals("nor")) && args.size() > 1) {
                design.warning(opTok.line(), "VHDL no permite encadenar '" + o + "' sin paréntesis.");
            }
            args.add(parseRelation());
        }
        return new Expr.Op(op, args);
    }

    private Expr parseRelation() {
        Expr left = parseShift();
        if (peek().kind() == Kind.SYMBOL && RELATIONAL.contains(peek().text())) {
            String op = next().text();
            return new Expr.Op(op, List.of(left, parseShift()));
        }
        return left;
    }

    private Expr parseShift() {
        Expr left = parseSimple();
        if (peek().kind() == Kind.IDENT && SHIFT.contains(peek().lower())) {
            String op = next().lower();
            return new Expr.Op(op, List.of(left, parseSimple()));
        }
        return left;
    }

    private Expr parseSimple() {
        Expr left;
        if (accept("-")) {
            left = new Expr.Op("-", List.of(parseTerm()));
        } else {
            accept("+");
            left = parseTerm();
        }
        while (peek().is("+") || peek().is("-") || peek().is("&")) {
            String op = next().text();
            left = binary(op, left, parseTerm(), !op.equals("-"));
        }
        return left;
    }

    private Expr parseTerm() {
        Expr left = parseFactor();
        while (peek().is("*") || peek().is("/") || peek().is("mod") || peek().is("rem")) {
            String op = next().lower();
            left = binary(op, left, parseFactor(), op.equals("*"));
        }
        return left;
    }

    private static Expr binary(String op, Expr left, Expr right, boolean flatten) {
        if (flatten && left instanceof Expr.Op(String lop, List<Expr> largs) && lop.equals(op)) {
            List<Expr> args = new ArrayList<>(largs);
            args.add(right);
            return new Expr.Op(op, args);
        }
        return new Expr.Op(op, List.of(left, right));
    }

    private Expr parseFactor() {
        if (accept("not")) {
            return new Expr.Op("not", List.of(parsePrimary()));
        }
        if (accept("abs")) {
            return new Expr.Op("abs", List.of(parsePrimary()));
        }
        Expr p = parsePrimary();
        if (accept("**")) {
            return new Expr.Op("**", List.of(p, parsePrimary()));
        }
        return p;
    }

    private Expr parsePrimary() {
        Token t = peek();
        if (t.is("(")) {
            if (isAggregate()) {
                return new Expr.Lit(collectParens());
            }
            next();
            Expr e = parseExpression();
            expect(")");
            return e;
        }
        if (t.kind() == Kind.CHAR || t.kind() == Kind.STRING || t.kind() == Kind.NUMBER) {
            next();
            return new Expr.Lit(t.text());
        }
        if (t.isName()) {
            next();
            String key = t.lower();
            Expr result;
            if (peek().is("(") && known.contains(key)) {              // a(0), a(3 downto 0)
                String index = collectParens();
                result = new Expr.Ref(key, t.text(), index);
            } else if (peek().is("(")) {                              // llamada a función
                next();
                List<Expr> args = new ArrayList<>();
                if (!peek().is(")")) {
                    do {
                        if (peek().isName() && peek(1).is("=>")) {
                            next();
                            next();
                        }
                        args.add(parseExpression());
                    } while (accept(","));
                }
                expect(")");
                result = new Expr.Op(key, args);
            } else if (known.contains(key) || !Set.of("true", "false").contains(key)) {
                result = new Expr.Ref(key, t.text(), null);
            } else {
                result = new Expr.Lit(t.text());
            }
            if (peek().is("'") && peek(1).kind() == Kind.IDENT) {     // atributo: clk'event
                next();
                String attr = next().lower();
                result = new Expr.Op("'" + attr, List.of(result));
            }
            return result;
        }
        throw new ParseError(t.line(), "expresión no válida cerca de '" + t.text() + "'");
    }

    /** ¿El paréntesis actual abre un agregado como (others => '0')? */
    private boolean isAggregate() {
        int depth = 0;
        for (int i = pos; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.is("(")) {
                depth++;
            } else if (t.is(")")) {
                if (--depth == 0) {
                    return false;
                }
            } else if (depth == 1 && (t.is("=>") || t.is(",") || t.is("others"))) {
                return true;
            } else if (t.is(";") || t.kind() == Kind.EOF) {
                return false;
            }
        }
        return false;
    }
}
