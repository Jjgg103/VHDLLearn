package com.vhdllearn.ui;

import com.vhdllearn.ghdl.GhdlDiagnostic;
import com.vhdllearn.ghdl.GhdlRunner;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Optional;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

/**
 * Panel inferior: salida de GHDL. Las líneas con posición (errores, avisos,
 * reports) se colorean y al hacer clic llevan a esa línea del editor.
 */
public class GhdlConsolePanel extends JPanel {

    private final JTextPane output = new JTextPane();
    private final JLabel status = new JLabel(" ");
    private final JPanel buttons = new JPanel();
    private Consumer<GhdlDiagnostic> onDiagnosticClicked = d -> { };

    public GhdlConsolePanel() {
        super(new BorderLayout());

        JLabel title = new JLabel("Consola GHDL");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 13f));
        status.setFont(status.getFont().deriveFont(Font.PLAIN, 12f));
        status.setForeground(new Color(0x6B7280));

        buttons.setLayout(new BoxLayout(buttons, BoxLayout.X_AXIS));
        buttons.setOpaque(false);

        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.X_AXIS));
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 1, 0, new Color(0xD0D3D8)),
                BorderFactory.createEmptyBorder(4, 10, 4, 6)));
        header.add(title);
        header.add(Box.createHorizontalStrut(12));
        header.add(status);
        header.add(Box.createHorizontalGlue());
        header.add(buttons);
        header.add(button("Limpiar", "Borrar la consola", this::clear));
        add(header, BorderLayout.NORTH);

        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        output.setMargin(new Insets(4, 8, 4, 8));
        output.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                diagnosticAt(e).ifPresent(onDiagnosticClicked);
            }
        });
        output.addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                output.setCursor(diagnosticAt(e).isPresent()
                        ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
            }
        });
        JScrollPane scroll = new JScrollPane(output);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        add(scroll, BorderLayout.CENTER);
    }

    static JButton button(String text, String tip, Runnable r) {
        JButton b = new JButton(text);
        b.setToolTipText(tip);
        b.setMargin(new Insets(2, 8, 2, 8));
        b.setFocusable(false);
        b.addActionListener(e -> r.run());
        return b;
    }

    /** Añade un botón de acción a la cabecera (Verificar, Simular, Ondas...). */
    public void addAction(JButton b) {
        buttons.add(b);
        buttons.add(Box.createHorizontalStrut(4));
    }

    public void setOnDiagnosticClicked(Consumer<GhdlDiagnostic> c) {
        this.onDiagnosticClicked = c == null ? d -> { } : c;
    }

    public void setStatus(String text, Color color) {
        status.setText(text);
        status.setForeground(color == null ? new Color(0x6B7280) : color);
    }

    public void clear() {
        output.setText("");
    }

    /** Escribe texto plano informativo (gris). */
    public void info(String text) {
        append(text, new Color(0x6B7280), false);
    }

    /** Escribe la salida de GHDL coloreando cada línea según su tipo. */
    public void appendLog(String log) {
        for (String line : log.split("\n", -1)) {
            Optional<GhdlDiagnostic> d = GhdlDiagnostic.parse(line, GhdlRunner.SOURCE_NAME);
            if (d.isPresent()) {
                Color c = switch (d.get().severity()) {
                    case ERROR -> new Color(0xC62828);
                    case WARNING -> new Color(0xB26A00);
                    case NOTE -> new Color(0x1565C0);
                };
                append(line + "\n", c, false);
            } else if (line.startsWith("$ ")) {
                append(line + "\n", new Color(0x374151), true);
            } else if (line.startsWith("ghdl:error") || line.contains("error")) {
                append(line + "\n", new Color(0xC62828), false);
            } else {
                append(line + "\n", Color.BLACK, false);
            }
        }
    }

    private void append(String text, Color color, boolean bold) {
        SimpleAttributeSet a = new SimpleAttributeSet();
        StyleConstants.setForeground(a, color);
        StyleConstants.setBold(a, bold);
        StyledDocument doc = output.getStyledDocument();
        try {
            doc.insertString(doc.getLength(), text, a);
        } catch (BadLocationException ignored) {
            // no ocurre: siempre se inserta al final
        }
        output.setCaretPosition(doc.getLength());
    }

    private Optional<GhdlDiagnostic> diagnosticAt(MouseEvent e) {
        int pos = output.viewToModel2D(e.getPoint());
        if (pos < 0) {
            return Optional.empty();
        }
        Element root = output.getDocument().getDefaultRootElement();
        Element line = root.getElement(root.getElementIndex(pos));
        try {
            String text = output.getDocument().getText(line.getStartOffset(),
                    line.getEndOffset() - line.getStartOffset()).stripTrailing();
            return GhdlDiagnostic.parse(text, GhdlRunner.SOURCE_NAME);
        } catch (BadLocationException ex) {
            return Optional.empty();
        }
    }
}
