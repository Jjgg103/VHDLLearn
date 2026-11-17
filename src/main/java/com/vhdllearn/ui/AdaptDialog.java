package com.vhdllearn.ui;

import com.vhdllearn.ufbr.adapt.Adaptation;
import com.vhdllearn.ufbr.adapt.Adapter;
import com.vhdllearn.ufbr.adapt.LineDiff;
import com.vhdllearn.ufbr.board.Problem;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

/**
 * Vista previa de «Adaptar»: qué cambia y por qué, lo que no se pudo hacer, y
 * las líneas antes/después. «Aplicar al editor» sustituye el texto (se deshace
 * con Ctrl+Z).
 */
final class AdaptDialog extends JDialog {

    private static final Color OK = new Color(0x166534);
    private static final Color BAD = new Color(0xB91C1C);
    private static final Color ADDED_BG = new Color(0xDCFCE7);
    private static final Color REMOVED_BG = new Color(0xFEE2E2);
    private static final Color GAP_FG = new Color(0x6B7280);

    /**
     * @param boardName nombre legible de la tarjeta
     * @param apply     recibe el texto adaptado al pulsar «Aplicar al editor»
     */
    AdaptDialog(Window owner, String boardName, String fileName, Adaptation a, Consumer<String> apply) {
        super(owner, "Adaptar " + fileName + " a " + boardName, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        Adapter.Result r = a.result();

        JLabel status = new JLabel();
        status.setFont(status.getFont().deriveFont(Font.BOLD, status.getFont().getSize2D() + 1f));
        status.setBorder(BorderFactory.createEmptyBorder(10, 12, 6, 12));
        if (!r.changed() && a.ready()) {
            status.setText("No hay nada que adaptar: el diseño ya se conecta a " + boardName + ".");
            status.setForeground(OK);
        } else if (a.ready()) {
            status.setText("✔ Con estos cambios el diseño se puede compilar y cargar en " + boardName + ".");
            status.setForeground(OK);
        } else {
            status.setText(r.changed() ? "✘ Aun con estos cambios quedan problemas (abajo): adapta el resto a mano."
                    : "✘ No se pudo adaptar solo: los motivos están abajo.");
            status.setForeground(BAD);
        }

        JEditorPane summary = new JEditorPane("text/html", summaryHtml(a));
        summary.setEditable(false);
        summary.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        summary.setFont(getFont());
        summary.setCaretPosition(0);

        JTextPane diff = new JTextPane();
        diff.setEditable(false);
        diff.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        fillDiff(diff.getStyledDocument(), LineDiff.of(r.original(), r.adapted()));
        diff.setCaretPosition(0);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(summary),
                new JScrollPane(diff));
        split.setResizeWeight(0.35);
        split.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));

        JButton applyBtn = new JButton("Aplicar al editor");
        applyBtn.setEnabled(r.changed());
        applyBtn.setToolTipText("Sustituye el código del editor por el adaptado (Ctrl+Z lo deshace)");
        applyBtn.addActionListener(e -> {
            apply.accept(r.adapted());
            dispose();
        });
        JButton cancel = new JButton(r.changed() ? "Cancelar" : "Cerrar");
        cancel.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(cancel);
        buttons.add(applyBtn);
        getRootPane().setDefaultButton(r.changed() ? applyBtn : cancel);

        JPanel root = new JPanel(new BorderLayout());
        root.add(status, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        root.add(buttons, BorderLayout.SOUTH);
        setContentPane(root);
        setSize(new Dimension(900, 640));
        setLocationRelativeTo(owner);
    }

    private static String summaryHtml(Adaptation a) {
        StringBuilder sb = new StringBuilder("<html><body style='margin:6px'>");
        List<Adapter.Change> changes = a.result().changes();
        if (!changes.isEmpty()) {
            sb.append("<b>Cambios</b><table cellspacing='0' cellpadding='2'>");
            for (Adapter.Change c : changes) {
                sb.append("<tr><td valign='top' style='color:#6b7280'>línea&nbsp;").append(c.line())
                        .append("</td><td valign='top'><b>").append(esc(c.kind().label)).append("</b></td><td>")
                        .append(esc(c.text())).append("</td></tr>");
            }
            sb.append("</table>");
        }
        problems(sb, "No se pudo adaptar solo (líneas del original)", a.notDone().stream()
                .filter(p -> p.severity() != Problem.Severity.NOTE).toList());
        problems(sb, "Notas", a.notDone().stream().filter(p -> p.severity() == Problem.Severity.NOTE).toList());
        problems(sb, a.result().changed() ? "Queda en el código adaptado" : "Problemas del código", a.remaining());
        if (a.ready() && a.mapping() != null) {
            sb.append("<p style='color:#166534'>").append(a.mapping().assignments().size())
                    .append(" bit(s) conectados a pines verificados de la tarjeta.</p>");
        }
        return sb.append("</body></html>").toString();
    }

    private static void problems(StringBuilder sb, String title, List<Problem> ps) {
        List<Problem> shown = ps.stream().filter(p -> p.severity() != Problem.Severity.NOTE || title.equals("Notas"))
                .toList();
        if (shown.isEmpty()) {
            return;
        }
        sb.append("<p><b>").append(esc(title)).append("</b></p><ul style='margin-top:0'>");
        for (Problem p : shown) {
            String color = switch (p.severity()) {
                case ERROR -> "#b91c1c";
                case WARNING -> "#92400e";
                case NOTE -> "#374151";
            };
            String where = p.location().contains(":") ? "línea " + p.location().substring(p.location().lastIndexOf(':') + 1)
                    + ": " : "";
            if (!where.matches("línea \\d+: ")) {
                where = "";
            }
            sb.append("<li style='color:").append(color).append("'>").append(esc(where + p.message())).append("</li>");
        }
        sb.append("</ul>");
    }

    private static void fillDiff(StyledDocument doc, List<LineDiff.Line> diff) {
        SimpleAttributeSet same = new SimpleAttributeSet();
        SimpleAttributeSet added = new SimpleAttributeSet();
        StyleConstants.setBackground(added, ADDED_BG);
        StyleConstants.setForeground(added, OK);
        SimpleAttributeSet removed = new SimpleAttributeSet();
        StyleConstants.setBackground(removed, REMOVED_BG);
        StyleConstants.setForeground(removed, BAD);
        StyleConstants.setStrikeThrough(removed, true);
        SimpleAttributeSet gap = new SimpleAttributeSet();
        StyleConstants.setForeground(gap, GAP_FG);
        StyleConstants.setItalic(gap, true);

        boolean[] show = new boolean[diff.size()];
        for (int k = 0; k < diff.size(); k++) {
            if (diff.get(k).op() != LineDiff.Op.SAME) {
                for (int d = Math.max(0, k - 3); d <= Math.min(diff.size() - 1, k + 3); d++) {
                    show[d] = true;
                }
            }
        }
        try {
            boolean skipped = false;
            for (int k = 0; k < diff.size(); k++) {
                LineDiff.Line l = diff.get(k);
                if (!show[k]) {
                    skipped = true;
                    continue;
                }
                if (skipped) {
                    doc.insertString(doc.getLength(), "      ⋯\n", gap);
                    skipped = false;
                }
                String no = l.newLine() > 0 ? String.format("%4d", l.newLine()) : "    ";
                String mark = switch (l.op()) {
                    case SAME -> "  ";
                    case ADDED -> "+ ";
                    case REMOVED -> "- ";
                };
                doc.insertString(doc.getLength(), no + " " + mark + l.text() + "\n", switch (l.op()) {
                    case SAME -> same;
                    case ADDED -> added;
                    case REMOVED -> removed;
                });
            }
            if (skipped) {
                doc.insertString(doc.getLength(), "      ⋯\n", gap);
            }
            if (diff.stream().allMatch(l -> l.op() == LineDiff.Op.SAME)) {
                doc.insertString(doc.getLength(), "(el código no cambia)\n", gap);
            }
        } catch (BadLocationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
