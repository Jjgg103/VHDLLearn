package com.vhdllearn.vhdl;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Analizador léxico de VHDL. Elimina comentarios y produce tokens. Las
 * palabras reservadas se devuelven como {@link Kind#IDENT}.
 */
public final class VhdlLexer {

    public enum Kind { IDENT, NUMBER, CHAR, STRING, SYMBOL, EOF }

    public record Token(Kind kind, String text, int line) {

        /** Compara sin distinguir mayúsculas (VHDL no las distingue). */
        public boolean is(String s) {
            return (kind == Kind.IDENT || kind == Kind.SYMBOL) && text.equalsIgnoreCase(s);
        }

        public String lower() {
            return text.toLowerCase(Locale.ROOT);
        }

        public boolean isName() {
            return kind == Kind.IDENT && !RESERVED.contains(lower());
        }
    }

    public static final Set<String> RESERVED = Set.of(
            "abs", "access", "after", "alias", "all", "and", "architecture", "array", "assert",
            "attribute", "begin", "block", "body", "buffer", "bus", "case", "component",
            "configuration", "constant", "context", "disconnect", "downto", "else", "elsif", "end",
            "entity", "exit", "file", "for", "force", "function", "generate", "generic", "group",
            "guarded", "if", "impure", "in", "inertial", "inout", "is", "label", "library",
            "linkage", "literal", "loop", "map", "mod", "nand", "new", "next", "nor", "not", "null",
            "of", "on", "open", "or", "others", "out", "package", "port", "postponed", "procedure",
            "process", "protected", "pure", "range", "record", "register", "reject", "release",
            "rem", "report", "return", "rol", "ror", "select", "severity", "shared", "signal",
            "sla", "sll", "sra", "srl", "subtype", "then", "to", "transport", "type", "unaffected",
            "units", "until", "use", "variable", "wait", "when", "while", "with", "xnor", "xor");

    private static final String[] TWO_CHAR = {"<=", "=>", "/=", ":=", ">=", "**", "<>", "?="};

    private VhdlLexer() {
    }

    public static List<Token> tokenize(String src) {
        List<Token> out = new ArrayList<>();
        int n = src.length();
        int i = 0;
        int line = 1;
        while (i < n) {
            char c = src.charAt(i);
            char next = i + 1 < n ? src.charAt(i + 1) : '\0';

            if (c == '\n') {
                line++;
                i++;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '-' && next == '-') {
                while (i < n && src.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && next == '*') {
                i += 2;
                while (i < n && !(src.charAt(i) == '*' && i + 1 < n && src.charAt(i + 1) == '/')) {
                    if (src.charAt(i) == '\n') {
                        line++;
                    }
                    i++;
                }
                i = Math.min(n, i + 2);
            } else if (Character.isLetter(c)) {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) {
                    j++;
                }
                if (j < n && src.charAt(j) == '"' && j - i <= 2) {     // literal de bits: x"FF"
                    int end = endOfString(src, j);
                    out.add(new Token(Kind.STRING, src.substring(i, end), line));
                    i = end;
                } else {
                    out.add(new Token(Kind.IDENT, src.substring(i, j), line));
                    i = j;
                }
            } else if (c == '\\') {                                       // identificador extendido
                int j = src.indexOf('\\', i + 1);
                j = j < 0 ? n : j + 1;
                out.add(new Token(Kind.IDENT, src.substring(i, j), line));
                i = j;
            } else if (Character.isDigit(c)) {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || "_.#".indexOf(src.charAt(j)) >= 0)) {
                    j++;
                }
                out.add(new Token(Kind.NUMBER, src.substring(i, j), line));
                i = j;
            } else if (c == '"') {
                int end = endOfString(src, i);
                out.add(new Token(Kind.STRING, src.substring(i, end), line));
                i = end;
            } else if (c == '\'' && i + 2 < n && src.charAt(i + 2) == '\'' && !isAttributeTick(out)) {
                out.add(new Token(Kind.CHAR, src.substring(i, i + 3), line));
                i += 3;
            } else {
                String sym = String.valueOf(c);
                for (String two : TWO_CHAR) {
                    if (src.startsWith(two, i)) {
                        sym = two;
                        break;
                    }
                }
                out.add(new Token(Kind.SYMBOL, sym, line));
                i += sym.length();
            }
        }
        out.add(new Token(Kind.EOF, "<fin>", line));
        return out;
    }

    /** clk'event es un atributo; '1' es un literal de carácter. */
    private static boolean isAttributeTick(List<Token> out) {
        if (out.isEmpty()) {
            return false;
        }
        Token prev = out.get(out.size() - 1);
        return prev.isName() || prev.is(")");
    }

    private static int endOfString(String s, int start) {
        int j = start + 1;
        while (j < s.length() && s.charAt(j) != '"' && s.charAt(j) != '\n') {
            j++;
        }
        return j < s.length() && s.charAt(j) == '"' ? j + 1 : j;
    }
}
