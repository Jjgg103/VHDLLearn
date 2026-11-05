package com.vhdllearn.editor;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.JTextComponent;

/**
 * Columna de números de línea que se coloca como cabecera de filas del
 * JScrollPane del editor.
 */
class LineNumberGutter extends JComponent {

    private static final int PADDING = 10;
    private static final Color BG = new Color(0xF0F0F0);
    private static final Color FG = new Color(0x9A9A9A);
    private static final Color FG_CURRENT = new Color(0x333333);
    private static final Color BORDER = new Color(0xDDDDDD);

    private final JTextComponent text;

    LineNumberGutter(JTextComponent text) {
        this.text = text;
        setFont(text.getFont());
        setOpaque(true);

        text.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                documentChanged();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                documentChanged();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
            }
        });
        text.addCaretListener(e -> repaint());
        text.addPropertyChangeListener("font", e -> {
            setFont(text.getFont());
            revalidate();
        });
    }

    private void documentChanged() {
        // La vista del texto se actualiza después; esperamos para medir bien.
        SwingUtilities.invokeLater(() -> {
            revalidate();
            repaint();
        });
    }

    private int digits() {
        int lines = text.getDocument().getDefaultRootElement().getElementCount();
        return Math.max(3, String.valueOf(lines).length());
    }

    @Override
    public Dimension getPreferredSize() {
        FontMetrics fm = getFontMetrics(getFont());
        int width = fm.charWidth('0') * digits() + 2 * PADDING;
        return new Dimension(width, text.getPreferredSize().height);
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        Rectangle clip = g.getClipBounds();
        g2.setColor(BG);
        g2.fillRect(clip.x, clip.y, clip.width, clip.height);
        g2.setColor(BORDER);
        g2.drawLine(getWidth() - 1, clip.y, getWidth() - 1, clip.y + clip.height);

        FontMetrics fm = g2.getFontMetrics(getFont());
        Element root = text.getDocument().getDefaultRootElement();
        int caretLine = root.getElementIndex(text.getCaretPosition());

        int startLine = root.getElementIndex(text.viewToModel2D(new Point(0, clip.y)));
        int endLine = root.getElementIndex(text.viewToModel2D(new Point(0, clip.y + clip.height)));

        for (int line = startLine; line <= endLine; line++) {
            try {
                Rectangle2D r = text.modelToView2D(root.getElement(line).getStartOffset());
                if (r == null) {
                    continue;
                }
                String label = String.valueOf(line + 1);
                int x = getWidth() - PADDING - fm.stringWidth(label);
                int y = (int) (r.getY() + r.getHeight()) - fm.getDescent();
                g2.setColor(line == caretLine ? FG_CURRENT : FG);
                g2.drawString(label, x, y);
            } catch (BadLocationException ignored) {
                // línea fuera de rango durante una edición; se repinta luego
            }
        }
    }
}
