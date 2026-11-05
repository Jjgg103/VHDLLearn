package com.vhdllearn.vhdl;

import com.vhdllearn.vhdl.Design.Decl;
import com.vhdllearn.vhdl.Design.Mode;
import com.vhdllearn.vhdl.VhdlLexer.Kind;
import com.vhdllearn.vhdl.VhdlLexer.Token;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
        expect("entity");
        Token name = expectName();
        expect("is");
        boolean first = design.entityName == null;
        if (first) {
            design.entityName = name.text();
        }
        if (accept("generic")) {
            if (peek().is("(")) {
                collectParens();
            }
            accept(";");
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
                String type = typeIndication();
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
                        design.ports.add(new Decl(key, t.text(), mode, isBus(type), t.line()));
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
        expect(";");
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
            String type = typeIndication();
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
                design.signals.add(new Decl(key, n.text(), null, isBus(type), n.line()));
            }
        } else if (accept("constant")) {
            List<Token> names = nameList();
            expect(":");
            typeIndication();
            Expr value = null;
            if (accept(":=")) {
                value = parseExpression();
            }
            expect(";");
            for (Token n : names) {
                known.add(n.lower());
                if (value != null) {
                    design.constants.put(n.lower(), value);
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
            skipBlock("process");
            design.warning(line, "Los bloques 'process' aún no se dibujan (se omiten).");
        } else if (t.is("block")) {
            skipBlock("block");
            design.warning(line, "Los bloques 'block' aún no se dibujan (se omiten).");
        } else if (t.is("for") || t.is("if") || t.is("case")) {
            skipBlock("generate");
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
