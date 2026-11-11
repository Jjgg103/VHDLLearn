package com.vhdllearn.ufbr.litex;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lector del subconjunto de Python con el que se escriben las plataformas de
 * LiteX-boards: asignaciones de módulo con listas, tuplas, diccionarios,
 * cadenas y llamadas ({@code Pins("R14")}), clases con atributos y el
 * {@code __init__} que llama al constructor de la plataforma.
 *
 * <p><b>No ejecuta nada</b>: construye un árbol de valores y deja como
 * {@link Opaque} lo que no entiende (comprensiones, condicionales,
 * lambdas...). Cada valor guarda su línea para poder citarla.
 */
public final class Py {

    // ------------------------------------------------------------------ valores

    /** Valor de una expresión, con la línea donde empieza. */
    public sealed interface Value permits Str, Num, Seq, Dict, Call, Name, Bin, Sub, FStr, Opaque {
        int line();
    }

    /** Cadena; {@code lines} son las líneas físicas de sus trozos ({@code "A B" "C D"} en dos líneas). */
    public record Str(String text, int line, List<Integer> lines) implements Value {
        public Str(String text, int line) {
            this(text, line, List.of(line));
        }
    }

    public record Num(double value, String text, int line) implements Value {
    }

    /** Lista ({@code tuple = false}) o tupla. */
    public record Seq(List<Value> items, boolean tuple, int line) implements Value {
    }

    public record Dict(List<Value> keys, List<Value> values, int line) implements Value {
    }

    /** Llamada: {@code func} es el nombre con puntos ({@code Pins}, {@code Xilinx7SeriesPlatform.__init__}). */
    public record Call(String func, List<Value> args, Map<String, Value> kwargs, int line) implements Value {
    }

    /** Nombre con puntos ({@code _io}, {@code self.toolchain}). */
    public record Name(String name, int line) implements Value {
    }

    public record Bin(String op, Value left, Value right, int line) implements Value {
    }

    /** Subíndice: {@code {...}[variant]}. */
    public record Sub(Value target, Value index, int line) implements Value {
    }

    /** f-string: cada parte es un {@link String} literal o un {@link Name}. */
    public record FStr(List<Object> parts, int line) implements Value {
    }

    /** Algo que este lector no interpreta, con el motivo. */
    public record Opaque(String why, int line) implements Value {
    }

    // ------------------------------------------------------------------ módulo

    /** Asignación {@code nombre = valor} (o {@code +=}). */
    public record Assign(String name, Value value, boolean augmented, int line) {
    }

    /** Parámetro de una función con su valor por defecto (o {@code null}). */
    public record Param(String name, Value defaultValue) {
    }

    /** Llamada que aparece como sentencia dentro de una función. */
    public record CallStmt(Call call, int line) {
    }

    /** {@code assert nombre in [...]}. */
    public record AssertIn(String name, Value choices, int line) {
    }

    public static final class Function {
        public final String name;
        public final List<Param> params;
        public final int line;
        public final List<Assign> assigns = new ArrayList<>();
        public final List<CallStmt> calls = new ArrayList<>();
        public final List<AssertIn> asserts = new ArrayList<>();

        Function(String name, List<Param> params, int line) {
            this.name = name;
            this.params = params;
            this.line = line;
        }

        public Value paramDefault(String n) {
            for (Param p : params) {
                if (p.name().equals(n)) {
                    return p.defaultValue();
                }
            }
            return null;
        }
    }

    public static final class ClassDef {
        public final String name;
        public final List<String> bases;
        public final int line;
        public final Map<String, Assign> attributes = new LinkedHashMap<>();
        public final Map<String, Function> methods = new LinkedHashMap<>();

        ClassDef(String name, List<String> bases, int line) {
            this.name = name;
            this.bases = bases;
            this.line = line;
        }
    }

    /** Resultado de leer un archivo. */
    public static final class Module {
        public final List<Assign> assigns = new ArrayList<>();
        public final Map<String, ClassDef> classes = new LinkedHashMap<>();
        /** Sentencias que no se pudieron leer: línea → motivo. */
        public final Map<Integer, String> skipped = new LinkedHashMap<>();

        /** Última asignación de módulo a {@code name}, sin contar los {@code +=}. */
        public Assign global(String name) {
            Assign found = null;
            for (Assign a : assigns) {
                if (a.name().equals(name) && !a.augmented()) {
                    found = a;
                }
            }
            return found;
        }

        /** Los {@code name += ...} de módulo, en orden. */
        public List<Assign> augmentations(String name) {
            return assigns.stream().filter(a -> a.name().equals(name) && a.augmented()).toList();
        }
    }

    private Py() {
    }

    public static Module parse(String source) {
        List<List<Tok>> lines = Lexer.logicalLines(source);
        Module m = new Module();
        // pila de ámbitos por sangría
        ClassDef cls = null;
        int clsIndent = -1;
        Function fn = null;
        int fnIndent = -1;
        for (List<Tok> line : lines) {
            int indent = line.getFirst().col;
            if (fn != null && indent <= fnIndent) {
                fn = null;
            }
            if (cls != null && indent <= clsIndent) {
                cls = null;
                fn = null;
            }
            Tok first = line.getFirst();
            try {
                if (first.is("class")) {
                    if (indent == 0) {
                        ClassDef c = classHeader(line);
                        m.classes.put(c.name, c);
                        cls = c;
                        clsIndent = indent;
                    }
                    continue;
                }
                if (first.is("def")) {
                    Function f = defHeader(line);
                    if (cls != null && indent > clsIndent && fn == null) {
                        cls.methods.put(f.name, f);
                        fn = f;
                        fnIndent = indent;
                    }
                    continue;
                }
                if (fn != null) {
                    statementInFunction(line, fn);
                } else if (cls != null) {
                    Assign a = assignment(line);
                    if (a != null) {
                        cls.attributes.put(a.name(), a);
                    }
                } else if (indent == 0) {
                    Assign a = assignment(line);
                    if (a != null) {
                        m.assigns.add(a);
                    }
                }
            } catch (Fail ex) {
                m.skipped.put(first.line, ex.getMessage());
            }
        }
        return m;
    }

    private static ClassDef classHeader(List<Tok> line) {
        Parser p = new Parser(line, 1);
        String name = p.expectName();
        List<String> bases = new ArrayList<>();
        if (p.accept("(")) {
            while (!p.accept(")")) {
                Value v = p.expr();
                if (v instanceof Name n) {
                    bases.add(n.name());
                }
                p.accept(",");
            }
        }
        return new ClassDef(name, bases, line.getFirst().line);
    }

    private static Function defHeader(List<Tok> line) {
        Parser p = new Parser(line, 1);
        String name = p.expectName();
        p.expect("(");
        List<Param> params = new ArrayList<>();
        while (!p.accept(")")) {
            if (p.accept("*") || p.accept("**")) {
                if (p.peek().type == T.NAME) {
                    p.next();
                }
            } else {
                String pn = p.expectName();
                if (p.accept(":")) {
                    p.expr();             // anotación de tipo
                }
                Value def = p.accept("=") ? p.expr() : null;
                params.add(new Param(pn, def));
            }
            p.accept(",");
        }
        return new Function(name, params, line.getFirst().line);
    }

    private static void statementInFunction(List<Tok> line, Function fn) {
        Tok first = line.getFirst();
        if (first.is("assert")) {
            Parser p = new Parser(line, 1);
            if (p.peek().type == T.NAME) {
                String n = p.next().text;
                if (p.accept("in")) {
                    fn.asserts.add(new AssertIn(n, p.expr(), first.line));
                }
            }
            return;
        }
        Assign a = assignment(line);
        if (a != null) {
            fn.assigns.add(a);
            return;
        }
        if (first.type == T.NAME) {
            Parser p = new Parser(line, 0);
            Value v = p.expr();
            if (v instanceof Call c && p.atEnd()) {
                fn.calls.add(new CallStmt(c, first.line));
            }
        }
    }

    /** {@code nombre = expr} o {@code nombre += expr}; {@code null} si la línea es otra cosa. */
    private static Assign assignment(List<Tok> line) {
        if (line.size() < 3 || line.getFirst().type != T.NAME) {
            return null;
        }
        Tok op = line.get(1);
        boolean aug = op.is("+=");
        if (!op.is("=") && !aug) {
            return null;
        }
        Parser p = new Parser(line, 2);
        Value v = p.expr();
        if (!p.atEnd()) {
            v = new Opaque("expresión no reconocida tras '" + line.getFirst().text + " ='", line.getFirst().line);
        }
        return new Assign(line.getFirst().text, v, aug, line.getFirst().line);
    }

    // ------------------------------------------------------------------ léxico

    enum T { NAME, NUMBER, STRING, FSTRING, OP }

    static final class Tok {
        final T type;
        final String text;
        final int line;
        final int col;

        Tok(T type, String text, int line, int col) {
            this.type = type;
            this.text = text;
            this.line = line;
            this.col = col;
        }

        boolean is(String s) {
            return (type == T.OP || type == T.NAME) && text.equals(s);
        }

        @Override
        public String toString() {
            return text + "@" + line;
        }
    }

    static final class Fail extends RuntimeException {
        Fail(String msg) {
            super(msg);
        }
    }

    static final class Lexer {
        private final String s;
        private int i;
        private int line = 1;
        private int lineStart;

        private Lexer(String s) {
            this.s = s;
        }

        /** Tokens agrupados en líneas lógicas (las líneas físicas se unen dentro de paréntesis). */
        static List<List<Tok>> logicalLines(String src) {
            Lexer lx = new Lexer(src);
            List<List<Tok>> out = new ArrayList<>();
            List<Tok> cur = new ArrayList<>();
            int depth = 0;
            while (true) {
                Tok t = lx.next(depth);
                if (t == null) {
                    break;
                }
                if (t.type == T.OP && t.text.equals("\n")) {
                    if (depth == 0 && !cur.isEmpty()) {
                        out.add(cur);
                        cur = new ArrayList<>();
                    }
                    continue;
                }
                if (t.type == T.OP) {
                    switch (t.text) {
                        case "(", "[", "{" -> depth++;
                        case ")", "]", "}" -> depth = Math.max(0, depth - 1);
                        default -> {
                        }
                    }
                }
                cur.add(t);
            }
            if (!cur.isEmpty()) {
                out.add(cur);
            }
            return out;
        }

        private Tok next(int depth) {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '\n') {
                    i++;
                    Tok nl = new Tok(T.OP, "\n", line, 0);
                    line++;
                    lineStart = i;
                    return nl;
                }
                if (c == ' ' || c == '\t' || c == '\r' || c == '\f') {
                    i++;
                    continue;
                }
                if (c == '#') {
                    while (i < s.length() && s.charAt(i) != '\n') {
                        i++;
                    }
                    continue;
                }
                if (c == '\\' && i + 1 < s.length() && (s.charAt(i + 1) == '\n' || s.charAt(i + 1) == '\r')) {
                    i++;
                    if (s.charAt(i) == '\r') {
                        i++;
                    }
                    if (i < s.length() && s.charAt(i) == '\n') {
                        i++;
                    }
                    line++;
                    lineStart = i;
                    continue;
                }
                int col = i - lineStart;
                int startLine = line;
                if (Character.isLetter(c) || c == '_') {
                    int j = i;
                    while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) {
                        j++;
                    }
                    String word = s.substring(i, j);
                    if (j < s.length() && (s.charAt(j) == '"' || s.charAt(j) == '\'')
                            && word.matches("(?i)[rbuf]{1,2}")) {
                        i = j;
                        String body = string(word.toLowerCase().contains("r"));
                        return new Tok(word.toLowerCase().contains("f") ? T.FSTRING : T.STRING, body, startLine, col);
                    }
                    i = j;
                    return new Tok(T.NAME, word, startLine, col);
                }
                if (Character.isDigit(c) || (c == '.' && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1)))) {
                    int j = i;
                    while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '.'
                            || s.charAt(j) == '_'
                            || ((s.charAt(j) == '+' || s.charAt(j) == '-')
                            && (s.charAt(j - 1) == 'e' || s.charAt(j - 1) == 'E')
                            && !s.substring(i, j).startsWith("0x")))) {
                        j++;
                    }
                    String num = s.substring(i, j);
                    i = j;
                    return new Tok(T.NUMBER, num, startLine, col);
                }
                if (c == '"' || c == '\'') {
                    return new Tok(T.STRING, string(false), startLine, col);
                }
                for (String op : new String[]{"**=", "//=", "->", "**", "//", "==", "!=", "<=", ">=", "+=", "-=",
                        "*=", "/=", "|=", "&=", ":="}) {
                    if (s.startsWith(op, i)) {
                        i += op.length();
                        return new Tok(T.OP, op, startLine, col);
                    }
                }
                i++;
                return new Tok(T.OP, String.valueOf(c), startLine, col);
            }
            return null;
        }

        /** Lee una cadena (simple o triple) desde la comilla de apertura. */
        private String string(boolean raw) {
            char q = s.charAt(i);
            boolean triple = s.startsWith(String.valueOf(q).repeat(3), i);
            int len = triple ? 3 : 1;
            i += len;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i);
                if (triple ? s.startsWith(String.valueOf(q).repeat(3), i) : c == q) {
                    i += len;
                    return sb.toString();
                }
                if (c == '\n') {
                    if (!triple) {
                        throw new Fail("cadena sin cerrar en la línea " + line);
                    }
                    line++;
                    lineStart = i + 1;
                }
                if (c == '\\' && !raw && i + 1 < s.length()) {
                    char e = s.charAt(i + 1);
                    sb.append(switch (e) {
                        case 'n' -> '\n';
                        case 't' -> '\t';
                        default -> e;
                    });
                    if (e == '\n') {
                        line++;
                        lineStart = i + 2;
                    }
                    i += 2;
                    continue;
                }
                sb.append(c);
                i++;
            }
            throw new Fail("cadena sin cerrar");
        }
    }

    // ------------------------------------------------------------------ expresiones

    static final class Parser {
        private final List<Tok> toks;
        private int pos;

        Parser(List<Tok> toks, int pos) {
            this.toks = toks;
            this.pos = pos;
        }

        boolean atEnd() {
            return pos >= toks.size();
        }

        Tok peek() {
            return atEnd() ? new Tok(T.OP, "<fin>", toks.getLast().line, 0) : toks.get(pos);
        }

        Tok next() {
            if (atEnd()) {
                throw new Fail("fin inesperado de la expresión");
            }
            return toks.get(pos++);
        }

        boolean accept(String s) {
            if (!atEnd() && peek().is(s)) {
                pos++;
                return true;
            }
            return false;
        }

        void expect(String s) {
            if (!accept(s)) {
                throw new Fail("se esperaba '" + s + "' y hay '" + peek().text + "' (línea " + peek().line + ")");
            }
        }

        String expectName() {
            Tok t = next();
            if (t.type != T.NAME) {
                throw new Fail("se esperaba un nombre y hay '" + t.text + "' (línea " + t.line + ")");
            }
            return t.text;
        }

        Value expr() {
            int line = peek().line;
            if (peek().is("lambda") || peek().is("not") || peek().is("yield")) {
                return opaqueToDelimiter("'" + peek().text + "'", line);
            }
            Value v = arith();
            if (!atEnd() && (peek().is("if") || peek().is("and") || peek().is("or") || peek().is("==")
                    || peek().is("!=") || peek().is("<") || peek().is(">") || peek().is("is")
                    || peek().is("<=") || peek().is(">=") || peek().is("in"))) {
                return opaqueToDelimiter("expresión condicional o lógica", line);
            }
            return v;
        }

        /** Descarta hasta la próxima coma o cierre del nivel actual. */
        private Value opaqueToDelimiter(String why, int line) {
            int depth = 0;
            while (!atEnd()) {
                Tok t = peek();
                if (t.type == T.OP) {
                    if (t.text.equals("(") || t.text.equals("[") || t.text.equals("{")) {
                        depth++;
                    } else if (t.text.equals(")") || t.text.equals("]") || t.text.equals("}")) {
                        if (depth == 0) {
                            break;
                        }
                        depth--;
                    } else if ((t.text.equals(",") || t.text.equals(":")) && depth == 0) {
                        break;
                    }
                }
                pos++;
            }
            return new Opaque(why, line);
        }

        private Value arith() {
            Value v = term();
            while (!atEnd() && (peek().is("+") || peek().is("-"))) {
                Tok op = next();
                v = new Bin(op.text, v, term(), op.line);
            }
            return v;
        }

        private Value term() {
            Value v = unary();
            while (!atEnd() && (peek().is("*") || peek().is("/") || peek().is("//") || peek().is("%")
                    || peek().is("**"))) {
                Tok op = next();
                v = new Bin(op.text, v, unary(), op.line);
            }
            return v;
        }

        private Value unary() {
            if (peek().is("-")) {
                Tok op = next();
                Value v = unary();
                if (v instanceof Num n) {
                    return new Num(-n.value(), "-" + n.text(), op.line);
                }
                return new Bin("-", new Num(0, "0", op.line), v, op.line);
            }
            if (peek().is("+")) {
                next();
                return unary();
            }
            return postfix();
        }

        private Value postfix() {
            Value v = atom();
            while (!atEnd()) {
                Tok t = peek();
                if (t.is("(")) {
                    v = call(v);
                } else if (t.is("[")) {
                    next();
                    Value idx = bracketed("]", this::expr);
                    v = new Sub(v, idx, t.line);
                } else if (t.is(".")) {
                    next();
                    String attr = expectName();
                    v = v instanceof Name n ? new Name(n.name() + "." + attr, n.line())
                            : v instanceof Call c ? new Name(c.func() + "()." + attr, c.line())
                            : new Opaque("atributo de una expresión", t.line);
                } else {
                    break;
                }
            }
            return v;
        }

        private Value call(Value target) {
            Tok open = next();
            String func = target instanceof Name n ? n.name() : "<expr>";
            List<Value> args = new ArrayList<>();
            Map<String, Value> kwargs = new LinkedHashMap<>();
            boolean[] opaque = {false};
            Value res = bracketed(")", () -> {
                while (!peek().is(")")) {
                    if (peek().is("*") || peek().is("**")) {
                        next();
                        expr();
                        opaque[0] = true;
                    } else if (peek().type == T.NAME && pos + 1 < toks.size() && toks.get(pos + 1).is("=")) {
                        String k = next().text;
                        next();
                        kwargs.put(k, expr());
                    } else {
                        Value a = expr();
                        if (peek().is("for")) {
                            throw new Fail("generador como argumento");
                        }
                        args.add(a);
                    }
                    if (!accept(",")) {
                        break;
                    }
                }
                return null;
            });
            if (res instanceof Opaque o) {
                return o;
            }
            if (opaque[0]) {
                kwargs.put("**", new Opaque("*args / **kwargs", open.line));
            }
            return new Call(func, args, kwargs, open.line);
        }

        /**
         * Lee el contenido hasta {@code closer}. Si algo falla dentro, salta al
         * cierre correspondiente y devuelve {@link Opaque}: así un detalle que no
         * se entiende no arruina el resto del archivo.
         */
        private Value bracketed(String closer, java.util.function.Supplier<Value> body) {
            int start = pos;
            int line = peek().line;
            try {
                Value v = body.get();
                expect(closer);
                return v;
            } catch (Fail ex) {
                pos = start;
                skipTo(closer);
                return new Opaque(ex.getMessage(), line);
            }
        }

        /** Avanza hasta pasar el cierre {@code closer} del nivel actual. */
        private void skipTo(String closer) {
            int depth = 0;
            while (!atEnd()) {
                Tok t = next();
                if (t.type != T.OP) {
                    continue;
                }
                switch (t.text) {
                    case "(", "[", "{" -> depth++;
                    case ")", "]", "}" -> {
                        if (depth == 0) {
                            if (!t.text.equals(closer)) {
                                throw new Fail("paréntesis desparejados");
                            }
                            return;
                        }
                        depth--;
                    }
                    default -> {
                    }
                }
            }
            throw new Fail("falta '" + closer + "'");
        }

        private Value atom() {
            Tok t = next();
            switch (t.type) {
                case NAME -> {
                    return new Name(t.text, t.line);
                }
                case NUMBER -> {
                    return number(t);
                }
                case STRING, FSTRING -> {
                    // concatenación implícita: "abc" "def"
                    List<Tok> parts = new ArrayList<>(List.of(t));
                    while (!atEnd() && (peek().type == T.STRING || peek().type == T.FSTRING)) {
                        parts.add(next());
                    }
                    if (parts.stream().noneMatch(p -> p.type == T.FSTRING)) {
                        StringBuilder sb = new StringBuilder();
                        parts.forEach(p -> sb.append(p.text));
                        return new Str(sb.toString(), t.line, parts.stream().map(p -> p.line).distinct().toList());
                    }
                    List<Object> out = new ArrayList<>();
                    for (Tok p : parts) {
                        if (p.type == T.STRING) {
                            out.add(p.text);
                        } else if (!fstring(p.text, p.line, out)) {
                            return new Opaque("f-string con expresiones", t.line);
                        }
                    }
                    return new FStr(out, t.line);
                }
                case OP -> {
                    switch (t.text) {
                        case "(" -> {
                            Value v = bracketed(")", () -> sequence(")", true, t.line));
                            return v;
                        }
                        case "[" -> {
                            return bracketed("]", () -> sequence("]", false, t.line));
                        }
                        case "{" -> {
                            return bracketed("}", () -> dict(t.line));
                        }
                        default -> throw new Fail("símbolo inesperado '" + t.text + "' (línea " + t.line + ")");
                    }
                }
                default -> throw new Fail("token inesperado");
            }
        }

        private Value sequence(String closer, boolean paren, int line) {
            List<Value> items = new ArrayList<>();
            boolean comma = false;
            while (!peek().is(closer)) {
                items.add(expr());
                if (peek().is("for")) {
                    throw new Fail("comprensión de lista (línea " + line + ")");
                }
                if (!accept(",")) {
                    break;
                }
                comma = true;
            }
            if (paren && items.size() == 1 && !comma) {
                return items.getFirst();              // (expr) es solo agrupación
            }
            return new Seq(items, paren, line);
        }

        private Value dict(int line) {
            List<Value> keys = new ArrayList<>();
            List<Value> vals = new ArrayList<>();
            while (!peek().is("}")) {
                if (peek().is("**")) {
                    throw new Fail("desempaquetado de diccionario");
                }
                Value k = expr();
                if (peek().is("for")) {
                    throw new Fail("comprensión de diccionario");
                }
                if (!accept(":")) {
                    throw new Fail("conjunto (set), no diccionario");
                }
                keys.add(k);
                vals.add(expr());
                if (!accept(",")) {
                    break;
                }
            }
            return new Dict(keys, vals, line);
        }

        private static Value number(Tok t) {
            String s = t.text.replace("_", "");
            try {
                if (s.startsWith("0x") || s.startsWith("0X")) {
                    return new Num(Long.parseLong(s.substring(2), 16), t.text, t.line);
                }
                if (s.startsWith("0b") || s.startsWith("0B")) {
                    return new Num(Long.parseLong(s.substring(2), 2), t.text, t.line);
                }
                return new Num(Double.parseDouble(s), t.text, t.line);
            } catch (NumberFormatException ex) {
                return new Opaque("número no reconocido '" + t.text + "'", t.line);
            }
        }

        /** Separa una f-string en literales y {@code {nombre}}; {@code false} si hay expresiones. */
        private static boolean fstring(String body, int line, List<Object> out) {
            StringBuilder lit = new StringBuilder();
            for (int k = 0; k < body.length(); k++) {
                char c = body.charAt(k);
                if (c == '{' && k + 1 < body.length() && body.charAt(k + 1) == '{') {
                    lit.append('{');
                    k++;
                } else if (c == '}' && k + 1 < body.length() && body.charAt(k + 1) == '}') {
                    lit.append('}');
                    k++;
                } else if (c == '{') {
                    int end = body.indexOf('}', k);
                    if (end < 0) {
                        return false;
                    }
                    String name = body.substring(k + 1, end).strip();
                    if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                        return false;
                    }
                    if (!lit.isEmpty()) {
                        out.add(lit.toString());
                        lit.setLength(0);
                    }
                    out.add(new Name(name, line));
                    k = end;
                } else {
                    lit.append(c);
                }
            }
            if (!lit.isEmpty()) {
                out.add(lit.toString());
            }
            return true;
        }
    }
}
