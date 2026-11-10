package com.vhdllearn.vhdl;

import com.vhdllearn.vhdl.VhdlLexer.Kind;
import com.vhdllearn.vhdl.VhdlLexer.Token;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Evalúa expresiones enteras constantes de VHDL, como los límites de un rango
 * ({@code WIDTH-1 downto 0}) o el valor por defecto de un genérico.
 *
 * <p>Admite literales decimales y con base ({@code 1_000}, {@code 16#FF#}),
 * nombres (que resuelve {@code lookup}), paréntesis, los operadores
 * {@code + - * / mod rem ** abs} con la precedencia de VHDL. Lo que no
 * entiende lo rechaza con {@link Failure}, nunca lo adivina.
 */
public final class ConstEval {

    /** La expresión no es una constante entera que se pueda calcular. */
    public static final class Failure extends Exception {
        public Failure(String message) {
            super(message, null, false, false);
        }
    }

    /**
     * Resuelve un nombre a su valor. Devuelve {@code null} si no es una
     * constante conocida, o lanza {@link Failure} con un motivo más preciso
     * (p. ej. un genérico sin valor por defecto).
     */
    @FunctionalInterface
    public interface Lookup {
        Long value(String lowerName) throws Failure;

        /** Valor de {@code nombre'atributo} ({@code length}, {@code high}...), o {@code null}. */
        default Long attribute(String lowerName, String lowerAttr) throws Failure {
            return null;
        }
    }

    private final List<Token> tokens;
    private final Lookup lookup;
    private int pos;

    private ConstEval(List<Token> tokens, Lookup lookup) {
        this.tokens = tokens;
        this.lookup = lookup;
    }

    /** Evalúa la secuencia completa de tokens (sin EOF). */
    public static long eval(List<Token> tokens, Lookup lookup) throws Failure {
        if (tokens.isEmpty()) {
            throw new Failure("expresión vacía");
        }
        ConstEval e = new ConstEval(tokens, lookup);
        try {
            long v = e.expression();
            if (e.pos < tokens.size()) {
                throw new Failure("no se entiende '" + tokens.get(e.pos).text() + "'");
            }
            return v;
        } catch (ArithmeticException ex) {
            throw new Failure("desbordamiento al calcular la expresión");
        }
    }

    /** Atajo para pruebas: tokeniza y evalúa un texto. */
    public static long eval(String text, Function<String, Long> lookup) throws Failure {
        List<Token> t = VhdlLexer.tokenize(text);
        return eval(t.subList(0, t.size() - 1), lookup::apply);
    }

    /** Une los tokens en texto legible, para los mensajes. */
    public static String text(List<Token> tokens) {
        StringBuilder sb = new StringBuilder();
        for (Token t : tokens) {
            char last = sb.isEmpty() ? '(' : sb.charAt(sb.length() - 1);
            if (last != '(' && last != '\'' && !t.is(")") && !t.is(",") && !t.is("'")) {
                sb.append(' ');
            }
            sb.append(t.text());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ gramática

    private Token peek() {
        return pos < tokens.size() ? tokens.get(pos) : null;
    }

    private boolean accept(String s) {
        Token t = peek();
        if (t != null && t.is(s)) {
            pos++;
            return true;
        }
        return false;
    }

    // simple_expression ::= [+|-] term { (+|-) term }
    private long expression() throws Failure {
        long v;
        if (accept("-")) {
            v = negate(term());
        } else {
            accept("+");
            v = term();
        }
        while (true) {
            if (accept("+")) {
                v = Math.addExact(v, term());
            } else if (accept("-")) {
                v = Math.subtractExact(v, term());
            } else {
                return v;
            }
        }
    }

    private long term() throws Failure {
        long v = factor();
        while (true) {
            if (accept("*")) {
                v = multiply(v, factor());
            } else if (accept("/")) {
                long d = nonZero(factor());
                v = v / d;                                 // VHDL trunca hacia cero, como Java
            } else if (accept("rem")) {
                v = v % nonZero(factor());                 // signo del dividendo, como Java
            } else if (accept("mod")) {
                v = Math.floorMod(v, nonZero(factor()));   // signo del divisor
            } else {
                return v;
            }
        }
    }

    private long factor() throws Failure {
        if (accept("abs")) {
            return Math.absExact(primary());
        }
        long base = primary();
        if (accept("**")) {
            long exp = primary();
            if (exp < 0) {
                throw new Failure("exponente negativo en una expresión entera");
            }
            long r = 1;
            for (long i = 0; i < exp; i++) {
                r = multiply(r, base);
            }
            return r;
        }
        return base;
    }

    private long primary() throws Failure {
        Token t = peek();
        if (t == null) {
            throw new Failure("expresión incompleta");
        }
        if (accept("(")) {
            long v = expression();
            if (!accept(")")) {
                throw new Failure("falta ')'");
            }
            return v;
        }
        if (t.kind() == Kind.NUMBER) {
            pos++;
            return number(t.text());
        }
        if (t.isName()) {
            pos++;
            if (peek() != null && peek().is("'") && pos + 1 < tokens.size()
                    && tokens.get(pos + 1).kind() == Kind.IDENT) {
                String attr = tokens.get(pos + 1).lower();
                pos += 2;
                Long v = lookup.attribute(t.lower(), attr);
                if (v == null) {
                    throw new Failure("no se puede calcular " + t.text() + "'" + attr);
                }
                return v;
            }
            if (peek() != null && peek().is("(")) {
                throw new Failure("no se calculan llamadas a función ('" + t.text() + "(...)')");
            }
            Long v = lookup.value(t.lower());
            if (v == null) {
                throw new Failure("'" + t.text() + "' no es una constante entera conocida");
            }
            return v;
        }
        throw new Failure("no se entiende '" + t.text() + "'");
    }

    private static long number(String text) throws Failure {
        String s = text.replace("_", "").toLowerCase(Locale.ROOT);
        try {
            int hash = s.indexOf('#');
            if (hash > 0 && s.endsWith("#")) {
                int base = Integer.parseInt(s.substring(0, hash));
                if (base < 2 || base > 16) {
                    throw new Failure("base " + base + " no válida");
                }
                return Long.parseLong(s.substring(hash + 1, s.length() - 1), base);
            }
            if (s.contains(".") || s.contains("#")) {
                throw new Failure("'" + text + "' no es un entero");
            }
            int e = s.indexOf('e');                         // 1e3 es un entero en VHDL
            if (e > 0) {
                long m = Long.parseLong(s.substring(0, e));
                int exp = Integer.parseInt(s.substring(e + 1).replace("+", ""));
                if (exp < 0) {
                    throw new Failure("'" + text + "' no es un entero");
                }
                for (int i = 0; i < exp; i++) {
                    m = Math.multiplyExact(m, 10);
                }
                return m;
            }
            return Long.parseLong(s);
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new Failure("literal numérico no válido: '" + text + "'");
        }
    }

    private static long multiply(long a, long b) throws Failure {
        try {
            return Math.multiplyExact(a, b);
        } catch (ArithmeticException ex) {
            throw new Failure("desbordamiento al calcular la expresión");
        }
    }

    private static long negate(long a) throws Failure {
        try {
            return Math.negateExact(a);
        } catch (ArithmeticException ex) {
            throw new Failure("desbordamiento al calcular la expresión");
        }
    }

    private static long nonZero(long d) throws Failure {
        if (d == 0) {
            throw new Failure("división por cero");
        }
        return d;
    }
}
