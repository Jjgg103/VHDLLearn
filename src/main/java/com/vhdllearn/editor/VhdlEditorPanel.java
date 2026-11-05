package com.vhdllearn.editor;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.event.ActionEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
    };
    private final UndoManager undoManager = new UndoManager();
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
            undoManager.addEdit(e.getEdit());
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

    public int getLineCount() {
        return textPane.getDocument().getDefaultRootElement().getElementCount();
    }
}
