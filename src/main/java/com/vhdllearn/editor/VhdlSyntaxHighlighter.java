package com.vhdllearn.editor;

import java.awt.Color;
import java.util.Locale;
import java.util.Set;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

/**
 * Resaltado de sintaxis VHDL (no distingue mayúsculas/minúsculas, como el
 * propio lenguaje). Recolorea el documento tras cada edición.
 */
class VhdlSyntaxHighlighter implements DocumentListener {

    private static final Set<String> KEYWORDS = Set.of(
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

    private static final Set<String> TYPES = Set.of(
            "bit", "bit_vector", "boolean", "character", "integer", "natural", "positive", "real",
            "string", "time", "line", "text", "std_logic", "std_logic_vector", "std_ulogic",
            "std_ulogic_vector", "signed", "unsigned", "ieee", "std", "work",
            "std_logic_1164", "numeric_std", "numeric_bit", "textio", "std_logic_textio",
            "rising_edge", "falling_edge", "to_integer", "to_unsigned", "to_signed",
            "resize", "true", "false", "note", "warning", "error", "failure",
            "fs", "ps", "ns", "us", "ms", "sec", "min", "hr");

    private final StyledDocument doc;
    private final SimpleAttributeSet normal = style(new Color(0x1E1E1E), false, false);
    private final SimpleAttributeSet keyword = style(new Color(0x0033B3), true, false);
    private final SimpleAttributeSet type = style(new Color(0x267F99), false, false);
    private final SimpleAttributeSet comment = style(new Color(0x6A8759), false, true);
    private final SimpleAttributeSet string = style(new Color(0xA31515), false, false);
    private final SimpleAttributeSet number = style(new Color(0x098658), false, false);
    private boolean pending;

    VhdlSyntaxHighlighter(JTextPane pane) {
        this.doc = pane.getStyledDocument();
        doc.addDocumentListener(this);
    }

    private static SimpleAttributeSet style(Color c, boolean bold, boolean italic) {
        SimpleAttributeSet s = new SimpleAttributeSet();
        StyleConstants.setForeground(s, c);
        StyleConstants.setBold(s, bold);
        StyleConstants.setItalic(s, italic);
        return s;
    }

    @Override
    public void insertUpdate(DocumentEvent e) {
        schedule();
    }

    @Override
    public void removeUpdate(DocumentEvent e) {
        schedule();
    }

    @Override
    public void changedUpdate(DocumentEvent e) {
        // cambios de estilo: los provocamos nosotros mismos
    }

    private void schedule() {
        if (!pending) {
            pending = true;
            SwingUtilities.invokeLater(this::highlight);
        }
    }

    private void highlight() {
        pending = false;
        String text;
        try {
            text = doc.getText(0, doc.getLength());
        } catch (BadLocationException e) {
            return;
        }
        int n = text.length();
        doc.setCharacterAttributes(0, n, normal, true);

        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            char next = i + 1 < n ? text.charAt(i + 1) : '\0';

            if (c == '-' && next == '-') {                       // comentario de línea
                int end = text.indexOf('\n', i);
                end = end < 0 ? n : end;
                apply(i, end, comment);
                i = end;
            } else if (c == '/' && next == '*') {                // comentario de bloque (VHDL-2008)
                int end = text.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                apply(i, end, comment);
                i = end;
            } else if (c == '"') {                               // cadena
                int end = endOfString(text, i);
                apply(i, end, string);
                i = end;
            } else if (c == '\'' && i + 2 < n && text.charAt(i + 2) == '\'' && !isAttributeTick(text, i)) {
                apply(i, i + 3, string);                         // carácter: '0', '1', 'Z'...
                i += 3;
            } else if (Character.isLetter(c)) {                  // identificador / palabra clave
                int j = i;
                while (j < n && isIdentChar(text.charAt(j))) {
                    j++;
                }
                if (j < n && text.charAt(j) == '"' && j - i <= 2) { // literal de bits: x"FF", b"0101"
                    int end = endOfString(text, j);
                    apply(i, end, number);
                    i = end;
                    continue;
                }
                String word = text.substring(i, j).toLowerCase(Locale.ROOT);
                if (KEYWORDS.contains(word)) {
                    apply(i, j, keyword);
                } else if (TYPES.contains(word)) {
                    apply(i, j, type);
                }
                i = j;
            } else if (Character.isDigit(c)) {                   // número: 10, 3.14, 16#FF#, 1e3
                int j = i;
                while (j < n && (isIdentChar(text.charAt(j)) || text.charAt(j) == '.' || text.charAt(j) == '#')) {
                    j++;
                }
                apply(i, j, number);
                i = j;
            } else {
                i++;
            }
        }
    }

    private static int endOfString(String text, int start) {
        int j = start + 1;
        while (j < text.length() && text.charAt(j) != '"' && text.charAt(j) != '\n') {
            j++;
        }
        return j < text.length() && text.charAt(j) == '"' ? j + 1 : j;
    }

    /** Distingue clk'event (atributo) de '1' (literal de carácter). */
    private static boolean isAttributeTick(String text, int i) {
        if (i == 0) {
            return false;
        }
        char prev = text.charAt(i - 1);
        return Character.isLetterOrDigit(prev) || prev == '_' || prev == ')';
    }

    private static boolean isIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private void apply(int start, int end, SimpleAttributeSet style) {
        doc.setCharacterAttributes(start, end - start, style, true);
    }
}
