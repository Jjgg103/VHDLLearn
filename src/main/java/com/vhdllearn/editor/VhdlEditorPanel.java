package com.vhdllearn.editor;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.event.ActionEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import com.vhdllearn.ghdl.GhdlDiagnostic;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.UndoableEditEvent;
import javax.swing.text.AbstractDocument;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.Highlighter;
import javax.swing.text.JTextComponent;
import javax.swing.text.LayeredHighlighter;
import javax.swing.text.Position;
import javax.swing.text.View;
import javax.swing.undo.UndoManager;

/**
 * Panel izquierdo: editor de código VHDL con números de línea, resaltado de
 * sintaxis, sangría automática y deshacer/rehacer.
 */
public class VhdlEditorPanel extends JPanel {

    private static final String INDENT = "    ";

    private static final String TEMPLATE = """
            library ieee;
            use ieee.std_logic_1164.all;

            entity compuerta_and is
                port (
                    a : in  std_logic;
                    b : in  std_logic;
                    y : out std_logic
                );
            end entity compuerta_and;

            architecture rtl of compuerta_and is
            begin
                y <= a and b;
            end architecture rtl;
            """;

    private final JTextPane textPane = new JTextPane() {
        // Sin ajuste de línea: las líneas largas generan scroll horizontal.
        @Override
        public boolean getScrollableTracksViewportWidth() {
            return getUI().getPreferredSize(this).width <= getParent().getSize().width;
        }

        // Al pasar el ratón sobre un subrayado se muestra el mensaje de GHDL.
        @Override
        public String getToolTipText(MouseEvent e) {
            return diagnosticTooltip(viewToModel2D(e.getPoint()));
        }
    };
    /** Subrayados activos: posición en el documento y mensaje. */
    private record Mark(Position start, Position end, GhdlDiagnostic diag, Object tag) { }
    private final List<Mark> marks = new ArrayList<>();
    private final UndoManager undoManager = new UndoManager();
    /** Mientras no es {@code null}, las ediciones se juntan en una sola (ver {@link #replaceText}). */
    private javax.swing.undo.CompoundEdit compound;
    private File file;
    private boolean modified;
    private Runnable onStateChange = () -> { };
    private Runnable onTextChange = () -> { };

    public VhdlEditorPanel() {
        super(new BorderLayout());

        Font font = new Font(pickMonospaceFont(), Font.PLAIN, 14);
        textPane.setFont(font);
        textPane.setBackground(Color.WHITE);
        textPane.setCaretColor(Color.BLACK);
        textPane.setSelectionColor(new Color(0xADD6FF));
        textPane.setMargin(new java.awt.Insets(4, 6, 4, 6));

        new VhdlSyntaxHighlighter(textPane);
        javax.swing.ToolTipManager.sharedInstance().registerComponent(textPane);

        JScrollPane scroll = new JScrollPane(textPane);
        scroll.setRowHeaderView(new LineNumberGutter(textPane));
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        add(scroll, BorderLayout.CENTER);
        setMinimumSize(new Dimension(200, 100));

        installKeyBindings();
        installListeners();

        textPane.setText(TEMPLATE);
        textPane.setCaretPosition(0);
        undoManager.discardAllEdits();
        modified = false;
    }

    private static String pickMonospaceFont() {
        Set<String> available = Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getAvailableFontFamilyNames());
        for (String candidate : new String[]{"JetBrains Mono", "Fira Code", "DejaVu Sans Mono",
                "Liberation Mono", "Consolas", "Menlo"}) {
            if (available.contains(candidate)) {
                return candidate;
            }
        }
        return Font.MONOSPACED;
    }

    private void installListeners() {
        AbstractDocument doc = (AbstractDocument) textPane.getDocument();

        // Solo registrar ediciones de texto, no los cambios de estilo del resaltado.
        doc.addUndoableEditListener((UndoableEditEvent e) -> {
            if (e.getEdit() instanceof AbstractDocument.DefaultDocumentEvent de
                    && de.getType() == DocumentEvent.EventType.CHANGE) {
                return;
            }
            if (compound != null) {
                compound.addEdit(e.getEdit());
            } else {
                undoManager.addEdit(e.getEdit());
            }
        });

        doc.addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                markModified();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                markModified();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });

        textPane.addCaretListener(e -> onStateChange.run());
    }

    private void installKeyBindings() {
        // Tab inserta espacios.
        textPane.getInputMap().put(KeyStroke.getKeyStroke("TAB"), "vhdl-indent");
        textPane.getActionMap().put("vhdl-indent", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                textPane.replaceSelection(INDENT);
            }
        });

        // Enter mantiene la sangría de la línea actual.
        textPane.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "vhdl-newline");
        textPane.getActionMap().put("vhdl-newline", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                textPane.replaceSelection("\n" + leadingWhitespaceOfCaretLine());
            }
        });
    }

    private String leadingWhitespaceOfCaretLine() {
        try {
            Element root = textPane.getDocument().getDefaultRootElement();
            Element line = root.getElement(root.getElementIndex(textPane.getSelectionStart()));
            int start = line.getStartOffset();
            int len = textPane.getSelectionStart() - start;
            String text = textPane.getDocument().getText(start, len);
            int i = 0;
            while (i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
                i++;
            }
            return text.substring(0, i);
        } catch (BadLocationException ex) {
            return "";
        }
    }

    private void markModified() {
        modified = true;
        onStateChange.run();
        onTextChange.run();
    }

    // ------------------------------------------------------------ API pública

    public void setOnStateChange(Runnable r) {
        this.onStateChange = r == null ? () -> { } : r;
    }

    /** Se invoca cada vez que cambia el texto del editor. */
    public void setOnTextChange(Runnable r) {
        this.onTextChange = r == null ? () -> { } : r;
    }

    public void newFile() {
        loadText("", null);
    }

    public void open(File f) throws IOException {
        String text = Files.readString(f.toPath(), StandardCharsets.UTF_8)
                .replace("\r\n", "\n").replace('\r', '\n');
        loadText(text, f);
    }

    public void save(File f) throws IOException {
        Files.writeString(f.toPath(), textPane.getText(), StandardCharsets.UTF_8);
        this.file = f;
        this.modified = false;
        onStateChange.run();
    }

    private void loadText(String text, File f) {
        textPane.setText(text);
        textPane.setCaretPosition(0);
        undoManager.discardAllEdits();
        this.file = f;
        this.modified = false;
        onStateChange.run();
    }

    /**
     * Sustituye todo el texto como una sola edición: un Ctrl+Z la deshace entera.
     * Solo cambia las líneas que difieren, y el cursor se queda en la misma línea.
     */
    public void replaceText(String text) {
        String old = textPane.getText();
        if (old.equals(text)) {
            return;
        }
        // prefijo y sufijo comunes: solo se reescribe el trozo del medio
        int start = 0;
        int max = Math.min(old.length(), text.length());
        while (start < max && old.charAt(start) == text.charAt(start)) {
            start++;
        }
        int endOld = old.length();
        int endNew = text.length();
        while (endOld > start && endNew > start && old.charAt(endOld - 1) == text.charAt(endNew - 1)) {
            endOld--;
            endNew--;
        }
        int line = getCaretLine();
        compound = new javax.swing.undo.CompoundEdit();
        try {
            javax.swing.text.Document doc = textPane.getDocument();
            doc.remove(start, endOld - start);
            doc.insertString(start, text.substring(start, endNew), null);
        } catch (javax.swing.text.BadLocationException ex) {
            throw new IllegalStateException(ex);
        } finally {
            compound.end();
            undoManager.addEdit(compound);
            compound = null;
        }
        javax.swing.text.Element root = textPane.getDocument().getDefaultRootElement();
        int l = Math.min(Math.max(1, line), root.getElementCount());
        textPane.setCaretPosition(root.getElement(l - 1).getStartOffset());
    }

    /** Código VHDL actual del editor (lo usará el simulador). */
    public String getText() {
        return textPane.getText();
    }

    public File getFile() {
        return file;
    }

    public String getDisplayName() {
        return file == null ? "sin_titulo.vhd" : file.getName();
    }

    public boolean isModified() {
        return modified;
    }

    public void undo() {
        if (undoManager.canUndo()) {
            undoManager.undo();
        }
    }

    public void redo() {
        if (undoManager.canRedo()) {
            undoManager.redo();
        }
    }

    public void selectAll() {
        textPane.selectAll();
    }

    public void focusEditor() {
        textPane.requestFocusInWindow();
    }

    public int getCaretLine() {
        Element root = textPane.getDocument().getDefaultRootElement();
        return root.getElementIndex(textPane.getCaretPosition()) + 1;
    }

    public int getCaretColumn() {
        Element root = textPane.getDocument().getDefaultRootElement();
        int pos = textPane.getCaretPosition();
        return pos - root.getElement(root.getElementIndex(pos)).getStartOffset() + 1;
    }

    // ------------------------------------------------------ diagnósticos GHDL

    /** Sustituye los subrayados de error/aviso por los indicados. */
    public void setDiagnostics(List<GhdlDiagnostic> diagnostics) {
        Highlighter h = textPane.getHighlighter();
        for (Mark m : marks) {
            h.removeHighlight(m.tag());
        }
        marks.clear();
        for (GhdlDiagnostic d : diagnostics) {
            if (d.severity() == GhdlDiagnostic.Severity.NOTE) {
                continue;
            }
            int[] range = tokenRange(d.line(), d.column());
            if (range == null) {
                continue;
            }
            Color c = d.isError() ? new Color(0xE53935) : new Color(0xF0A000);
            try {
                Object tag = h.addHighlight(range[0], range[1], new SquigglePainter(c));
                marks.add(new Mark(textPane.getDocument().createPosition(range[0]),
                        textPane.getDocument().createPosition(range[1]), d, tag));
            } catch (BadLocationException ignored) {
                // posición fuera del texto actual
            }
        }
        textPane.repaint();
    }

    /** Coloca el cursor en la línea/columna indicadas (columna con tabuladores de 8, como GHDL). */
    public void goTo(int line, int ghdlColumn) {
        Element root = textPane.getDocument().getDefaultRootElement();
        if (line < 1 || line > root.getElementCount()) {
            return;
        }
        int offset = offsetOf(root.getElement(line - 1), ghdlColumn);
        textPane.setCaretPosition(offset);
        textPane.requestFocusInWindow();
        try {
            Rectangle2D r = textPane.modelToView2D(offset);
            if (r != null) {
                Rectangle vis = r.getBounds();
                vis.grow(0, textPane.getVisibleRect().height / 3);
                textPane.scrollRectToVisible(vis);
            }
        } catch (BadLocationException ignored) {
            // nada que desplazar
        }
    }

    /** Desde la columna de GHDL hasta el final de la palabra (o un carácter si no hay palabra). */
    private int[] tokenRange(int line, int ghdlColumn) {
        Element root = textPane.getDocument().getDefaultRootElement();
        if (line < 1 || line > root.getElementCount()) {
            return null;
        }
        Element el = root.getElement(line - 1);
        int start = offsetOf(el, ghdlColumn);
        int lineEnd = el.getEndOffset() - 1;
        try {
            String rest = textPane.getDocument().getText(start, Math.max(0, lineEnd - start));
            int n = 0;
            while (n < rest.length() && (Character.isLetterOrDigit(rest.charAt(n)) || rest.charAt(n) == '_')) {
                n++;
            }
            if (n == 0) {
                if (start >= lineEnd && start > el.getStartOffset()) {
                    start--;              // p. ej. "falta ';'" al final de la línea
                }
                n = 1;
            }
            return new int[]{start, Math.min(start + n, el.getEndOffset())};
        } catch (BadLocationException ex) {
            return null;
        }
    }

    private int offsetOf(Element lineEl, int ghdlColumn) {
        int start = lineEl.getStartOffset();
        int end = lineEl.getEndOffset() - 1;
        try {
            String text = textPane.getDocument().getText(start, end - start);
            int col = 1;
            int i = 0;
            while (i < text.length() && col < ghdlColumn) {
                col = text.charAt(i) == '\t' ? ((col - 1) / 8 + 1) * 8 + 1 : col + 1;
                i++;
            }
            return start + i;
        } catch (BadLocationException ex) {
            return start;
        }
    }

    private String diagnosticTooltip(int pos) {
        StringBuilder sb = new StringBuilder();
        for (Mark m : marks) {
            if (pos >= m.start().getOffset() && pos <= m.end().getOffset()) {
                sb.append(sb.isEmpty() ? "<html>" : "<br>")
                        .append(m.diag().isError() ? "✖ " : "⚠ ")
                        .append(m.diag().message().replace("&", "&amp;").replace("<", "&lt;"));
            }
        }
        return sb.isEmpty() ? null : sb.append("</html>").toString();
    }

    /** Subrayado ondulado estilo IDE. */
    private static final class SquigglePainter extends LayeredHighlighter.LayerPainter {
        private final Color color;

        SquigglePainter(Color color) {
            this.color = color;
        }

        @Override
        public void paint(Graphics g, int p0, int p1, Shape bounds, JTextComponent c) {
            // solo se usa paintLayer
        }

        @Override
        public Shape paintLayer(Graphics g, int p0, int p1, Shape viewBounds, JTextComponent c, View view) {
            try {
                Shape s = view.modelToView(p0, Position.Bias.Forward, p1, Position.Bias.Backward, viewBounds);
                Rectangle r = s.getBounds();
                g.setColor(color);
                int y = r.y + r.height - 2;
                int w = Math.max(r.width, 6);
                for (int x = r.x; x < r.x + w; x += 4) {
                    g.drawLine(x, y, x + 2, y - 2);
                    g.drawLine(x + 2, y - 2, x + 4, y);
                }
                return r;
            } catch (BadLocationException ex) {
                return null;
            }
        }
    }

    public int getLineCount() {
        return textPane.getDocument().getDefaultRootElement().getElementCount();
    }
}
