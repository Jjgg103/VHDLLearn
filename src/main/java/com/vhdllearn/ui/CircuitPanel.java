package com.vhdllearn.ui;

import com.vhdllearn.circuit.CircuitLayout;
import com.vhdllearn.circuit.Netlist;
import com.vhdllearn.circuit.NetlistBuilder;
import com.vhdllearn.vhdl.Design;
import com.vhdllearn.vhdl.VhdlParser;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.Insets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Panel derecho: circuito lógico generado a partir del código, actualizado
 * en tiempo real mientras se escribe.
 */
public class CircuitPanel extends JPanel {

    private static final int DELAY_MS = 250;
    private static final int MAX_MESSAGES = 4;

    private final CircuitView view = new CircuitView();
    private final JLabel info = new JLabel(" ");
    private final JLabel messages = new JLabel();
    private final Timer timer;
    private Supplier<String> source = () -> "";
    private CircuitLayout lastGood;
    private final AtomicLong generation = new AtomicLong();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "dibujo-circuito");
        t.setDaemon(true);
        return t;
    });

    public CircuitPanel() {
        super(new BorderLayout());

        JLabel title = new JLabel("Circuito lógico");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 13f));
        info.setForeground(new Color(0x6B7280));
        info.setFont(info.getFont().deriveFont(Font.PLAIN, 12f));

        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.X_AXIS));
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xD0D3D8)),
                BorderFactory.createEmptyBorder(4, 10, 4, 6)));
        header.add(title);
        header.add(Box.createHorizontalStrut(12));
        header.add(info);
        header.add(Box.createHorizontalGlue());
        header.add(button("−", "Alejar", view::zoomOut));
        header.add(button("+", "Acercar", view::zoomIn));
        header.add(button("Ajustar", "Ajustar el circuito a la ventana (o doble clic)", view::fitToWindow));
        add(header, BorderLayout.NORTH);

        add(view, BorderLayout.CENTER);

        messages.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(0xD0D3D8)),
                BorderFactory.createEmptyBorder(5, 10, 5, 10)));
        messages.setFont(messages.getFont().deriveFont(Font.PLAIN, 12f));
        messages.setVisible(false);
        add(messages, BorderLayout.SOUTH);

        timer = new Timer(DELAY_MS, e -> refresh());
        timer.setRepeats(false);
    }

    private static JButton button(String text, String tip, Runnable r) {
        JButton b = new JButton(text);
        b.setToolTipText(tip);
        b.setMargin(new Insets(2, 8, 2, 8));
        b.setFocusable(false);
        b.addActionListener(e -> r.run());
        return b;
    }

    /** Origen del código VHDL (el editor). */
    public void setSource(Supplier<String> source) {
        this.source = source;
    }

    /** Llamar en cada cambio del código: redibuja tras una breve pausa al escribir. */
    public void scheduleRefresh() {
        timer.restart();
    }

    /**
     * Analiza el código y coloca el circuito en un hilo de fondo para no
     * bloquear el editor. Si mientras tanto el código vuelve a cambiar, el
     * resultado antiguo se descarta.
     */
    public void refresh() {
        timer.stop();
        String code = source.get();
        long gen = generation.incrementAndGet();
        worker.submit(() -> {
            if (gen != generation.get()) {
                return;
            }
            Design design;
            Netlist netlist;
            CircuitLayout layout;
            try {
                design = VhdlParser.parse(code);
                netlist = NetlistBuilder.build(design);
                layout = netlist.isEmpty() ? null : CircuitLayout.compute(netlist);
            } catch (RuntimeException | StackOverflowError ex) {
                SwingUtilities.invokeLater(() -> {
                    if (gen == generation.get()) {
                        info.setText("no se pudo dibujar: " + ex);
                    }
                });
                return;
            }
            SwingUtilities.invokeLater(() -> {
                if (gen == generation.get()) {
                    show(design, netlist, layout);
                }
            });
        });
    }

    private void show(Design design, Netlist netlist, CircuitLayout layout) {
        showMessages(netlist.messages);
        if (layout == null) {
            if (lastGood != null && netlist.hasErrors()) {
                view.setLayout(lastGood, true);           // conservar el último circuito válido
                info.setText("código con errores — se muestra el último circuito válido");
            } else {
                view.setEmptyMessage(design.entityName == null
                        ? "Escribe una entidad VHDL para ver su circuito."
                        : "La entidad '" + design.entityName + "' no tiene puertos.");
                view.setLayout(null, false);
                info.setText(" ");
            }
            return;
        }
        lastGood = layout;
        view.setLayout(layout, false);
        info.setText(String.format("%s  ·  %d compuerta%s  ·  %d cruce%s",
                netlist.entityName, netlist.gateCount(), netlist.gateCount() == 1 ? "" : "s",
                layout.crossings, layout.crossings == 1 ? "" : "s"));
    }

    private void showMessages(List<Design.Message> list) {
        if (list.isEmpty()) {
            messages.setVisible(false);
            return;
        }
        StringBuilder sb = new StringBuilder("<html>");
        int shown = 0;
        for (Design.Message m : list.stream().sorted((a, b) -> Boolean.compare(b.error(), a.error())).toList()) {
            if (shown++ == MAX_MESSAGES) {
                sb.append("<span style='color:#6B7280'>… y ").append(list.size() - MAX_MESSAGES)
                        .append(" más</span>");
                break;
            }
            sb.append(m.error() ? "<span style='color:#C62828'>✖ " : "<span style='color:#B26A00'>⚠ ")
                    .append(escape(m.toString())).append("</span><br>");
        }
        messages.setText(sb.append("</html>").toString());
        messages.setVisible(true);
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
