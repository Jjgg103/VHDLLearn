package com.vhdllearn.ui;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.BoardRecognizer;
import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import com.vhdllearn.ufbr.hw.UsbScanner;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;

/**
 * Ventana «Conexiones FPGA»: lista los dispositivos USB del equipo y, para el
 * seleccionado, permite leer su cadena JTAG con openFPGALoader y reconocer la
 * tarjeta con la base de UFBR.
 *
 * <p>Colores de la lista:
 * <ul>
 *   <li><b>verde</b>: adaptador ya reconocido y confirmado (está en {@link KnownProbes});</li>
 *   <li><b>ámbar</b>: su VID:PID es el de un cable JTAG que openFPGALoader sabe usar
 *       (puede ser una FPGA, pero aún no se sabe cuál);</li>
 *   <li>sin color: cualquier otro dispositivo (cámara, wifi...).</li>
 * </ul>
 *
 * <p>Toda la lógica está en {@code ufbr.hw}; esta clase solo muestra y lanza
 * el trabajo en segundo plano.
 */
public final class FpgaConnectionsDialog extends JDialog {

    static final Color KNOWN_BG = new Color(0xDCFCE7);
    static final Color KNOWN_FG = new Color(0x166534);
    static final Color JTAG_BG = new Color(0xFEF3C7);
    static final Color JTAG_FG = new Color(0x92400E);
    private static final String UDEV_URL =
            "https://raw.githubusercontent.com/trabucayre/openFPGALoader/v1.1.1/99-openfpgaloader.rules";

    enum Status { KNOWN, JTAG, OTHER }

    /** Fila de la lista. */
    record Row(UsbDevice dev, Status status, String note) {
    }

    private final DefaultListModel<Row> rows = new DefaultListModel<>();
    private final JList<Row> list = new JList<>(rows);
    private final JCheckBox showHubs = new JCheckBox("Mostrar concentradores USB");
    private final JLabel toolLabel = new JLabel(" ");

    private final JLabel title = new JLabel("Selecciona un dispositivo");
    private final JLabel vidPid = new JLabel("—");
    private final JLabel maker = new JLabel("—");
    private final JLabel product = new JLabel("—");
    private final JLabel serial = new JLabel("—");
    private final JLabel busDev = new JLabel("—");
    private final JLabel state = new JLabel("—");
    private final JComboBox<String> cable = new JComboBox<>();
    private final JButton recognize = new JButton("Reconocer");
    private final JTextArea result = new JTextArea();
    private final JComboBox<BoardRecognizer.Candidate> candidates = new JComboBox<>();
    private final JButton rememberBtn = new JButton("Recordar esta tarjeta");
    private final JButton forgetBtn = new JButton("Olvidar");

    private final KnownProbes known = KnownProbes.standard();
    private Optional<OpenFpgaLoader> ofl = Optional.empty();
    private List<OpenFpgaLoader.Cable> cables = List.of();
    private Map<Long, OpenFpgaLoader.FpgaModel> fpgas = Map.of();
    private String toolVersion = "";
    private List<UsbDevice> devices = List.of();
    private BoardRecognizer.Recognition lastRecognition;
    private UsbDevice lastRecognized;
    private String lastCable;

    public FpgaConnectionsDialog(Window owner) {
        super(owner, "Conexiones FPGA", ModalityType.MODELESS);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(1010, 560);
        setLocationRelativeTo(owner);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel(), rightPanel());
        split.setResizeWeight(0.35);
        split.setDividerLocation(375);
        split.setContinuousLayout(true);
        getContentPane().add(split, BorderLayout.CENTER);

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new RowRenderer());
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showSelected();
            }
        });
        showHubs.addActionListener(e -> fillList());
        cable.addActionListener(e -> updateButtons());
        cable.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
                super.getListCellRendererComponent(l, v, i, s, f);
                Row r = list.getSelectedValue();
                if (v != null && r != null && !v.toString().startsWith("—")) {
                    boolean matches = matchingCables(r.dev()).stream().anyMatch(c -> c.name().equals(v.toString()));
                    boolean suggested = matches && isSuggested(r.dev(), v.toString());
                    setText(v + (suggested ? "   ← sugerido por el nombre" : matches ? "   (coincide el VID:PID)" : ""));
                }
                return this;
            }
        });
        candidates.addActionListener(e -> updateButtons());
        recognize.addActionListener(e -> recognizeSelected());
        rememberBtn.addActionListener(e -> rememberSelected());
        forgetBtn.addActionListener(e -> forgetSelected());
        showSelected();
        refresh();
    }

    // ------------------------------------------------------------------ paneles

    private JPanel leftPanel() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 4));
        JLabel head = new JLabel("Dispositivos USB conectados");
        head.setFont(head.getFont().deriveFont(Font.BOLD));
        p.add(head, BorderLayout.NORTH);
        p.add(new JScrollPane(list), BorderLayout.CENTER);

        JPanel south = new JPanel();
        south.setLayout(new BoxLayout(south, BoxLayout.Y_AXIS));
        south.add(legend(KNOWN_BG, KNOWN_FG, "Tarjeta reconocida"));
        south.add(legend(JTAG_BG, JTAG_FG, "Adaptador JTAG: puede ser una FPGA"));
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        JButton refresh = new JButton("Actualizar");
        refresh.addActionListener(e -> refresh());
        row.add(refresh);
        row.add(Box.createHorizontalStrut(8));
        row.add(showHubs);
        south.add(Box.createVerticalStrut(4));
        south.add(row);
        toolLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        toolLabel.setForeground(new Color(0x6B7280));
        south.add(toolLabel);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    private static JLabel legend(Color bg, Color fg, String text) {
        JLabel l = new JLabel("  ● " + text + "  ");
        l.setOpaque(true);
        l.setBackground(bg);
        l.setForeground(fg);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setBorder(BorderFactory.createEmptyBorder(1, 0, 1, 0));
        return l;
    }

    private JPanel rightPanel() {
        JPanel p = new JPanel(new GridBagLayout());
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(2, 2, 2, 6);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        int y = 0;

        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 2f));
        title.setPreferredSize(new Dimension(60, title.getPreferredSize().height + 4));
        c.gridx = 0;
        c.gridy = y++;
        c.gridwidth = 3;
        p.add(title, c);
        c.gridwidth = 1;

        y = field(p, c, y, "VID:PID", vidPid);
        y = field(p, c, y, "Fabricante", maker);
        y = field(p, c, y, "Producto", product);
        y = field(p, c, y, "N.º de serie", serial);
        y = field(p, c, y, "Bus:dispositivo", busDev);
        y = field(p, c, y, "Estado", state);

        c.gridx = 0;
        c.gridy = y;
        c.weightx = 0;
        JLabel cl = new JLabel("Cable JTAG");
        cl.setMinimumSize(cl.getPreferredSize());
        p.add(cl, c);
        c.gridx = 1;
        c.weightx = 1;
        cable.setPrototypeDisplayValue("— elige el cable (12 coinciden con 0403:6010) —");
        cable.setMinimumSize(new Dimension(220, cable.getPreferredSize().height));
        p.add(cable, c);
        c.gridx = 2;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        recognize.setToolTipText("Lee la cadena JTAG con openFPGALoader (solo lee los IDCODE; no programa nada)");
        p.add(recognize, c);
        c.fill = GridBagConstraints.HORIZONTAL;
        y++;

        result.setEditable(false);
        result.setLineWrap(true);
        result.setWrapStyleWord(true);
        result.setFont(new Font(Font.MONOSPACED, Font.PLAIN, result.getFont().getSize()));
        c.gridx = 0;
        c.gridy = y++;
        c.gridwidth = 3;
        c.weightx = 1;
        c.weighty = 1;
        c.fill = GridBagConstraints.BOTH;
        JScrollPane sp = new JScrollPane(result);
        sp.setPreferredSize(new Dimension(300, 160));
        p.add(sp, c);
        c.weighty = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridwidth = 1;

        c.gridx = 0;
        c.gridy = y;
        p.add(new JLabel("Tarjeta"), c);
        c.gridx = 1;
        c.gridwidth = 2;
        candidates.setMinimumSize(new Dimension(220, candidates.getPreferredSize().height));
        candidates.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
                super.getListCellRendererComponent(l, v, i, s, f);
                if (v instanceof BoardRecognizer.Candidate cand) {
                    setText(cand.name() + " (" + cand.board().id() + ")" + (cand.exact() ? "" : " — coincidencia parcial")
                            + (cand.trusted() ? "" : " — dato no verificado"));
                } else {
                    setText("—");
                }
                return this;
            }
        });
        p.add(candidates, c);
        c.gridx = 1;
        c.gridy = ++y;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.EAST;
        JPanel btns = new JPanel();
        btns.setLayout(new BoxLayout(btns, BoxLayout.X_AXIS));
        btns.add(rememberBtn);
        btns.add(Box.createHorizontalStrut(4));
        btns.add(forgetBtn);
        p.add(btns, c);
        return p;
    }

    private static int field(JPanel p, GridBagConstraints c, int y, String name, JLabel value) {
        c.gridx = 0;
        c.gridy = y;
        c.weightx = 0;
        JLabel l = new JLabel(name);
        l.setForeground(new Color(0x4B5563));
        l.setMinimumSize(l.getPreferredSize());
        p.add(l, c);
        c.gridx = 1;
        c.gridwidth = 2;
        c.weightx = 1;
        // Ancho preferido pequeño: un valor largo no debe ensanchar el panel (se recorta y
        // el texto completo queda en el tooltip).
        value.setPreferredSize(new Dimension(60, value.getPreferredSize().height));
        p.add(value, c);
        c.gridwidth = 1;
        return y + 1;
    }

    // ------------------------------------------------------------------ datos

    /** Vuelve a leer el USB y, la primera vez, los catálogos de openFPGALoader. */
    private void refresh() {
        toolLabel.setText("Buscando dispositivos...");
        boolean loadCatalogs = cables.isEmpty();
        new SwingWorker<Void, Void>() {
            private List<UsbDevice> devs;
            private Optional<OpenFpgaLoader> tool = ofl;
            private List<OpenFpgaLoader.Cable> cs = cables;
            private Map<Long, OpenFpgaLoader.FpgaModel> fs = fpgas;
            private String version = toolVersion;

            @Override
            protected Void doInBackground() {
                devs = UsbScanner.scan();
                if (loadCatalogs) {
                    tool = OpenFpgaLoader.locate();
                    if (tool.isPresent()) {
                        version = tool.get().version();
                        cs = tool.get().listCables();
                        fs = tool.get().listFpgas();
                    }
                }
                return null;
            }

            @Override
            protected void done() {
                devices = devs;
                if (loadCatalogs) {
                    ofl = tool;
                    cables = cs;
                    fpgas = fs;
                    toolVersion = version;
                }
                toolLabel.setText(ofl.isPresent()
                        ? (version.isEmpty() ? "openFPGALoader" : version) + " · " + cables.size() + " cables · "
                                + fpgas.size() + " FPGAs"
                        : "openFPGALoader no está instalado: no se puede reconocer (ufbr doctor)");
                fillList();
            }
        }.execute();
    }

    private void fillList() {
        UsbDevice selected = list.getSelectedValue() == null ? null : list.getSelectedValue().dev();
        rows.clear();
        List<Row> known1 = new ArrayList<>();
        List<Row> jtag = new ArrayList<>();
        List<Row> other = new ArrayList<>();
        for (UsbDevice d : devices) {
            if (d.hub() && !showHubs.isSelected()) {
                continue;
            }
            Optional<KnownProbes.Known> k = known.lookup(d);
            if (k.isPresent()) {
                known1.add(new Row(d, Status.KNOWN, boardName(k.get().board())));
            } else if (!matchingCables(d).isEmpty()) {
                jtag.add(new Row(d, Status.JTAG, "adaptador JTAG"));
            } else {
                other.add(new Row(d, Status.OTHER, null));
            }
        }
        known1.forEach(rows::addElement);
        jtag.forEach(rows::addElement);
        other.forEach(rows::addElement);
        for (int i = 0; i < rows.size(); i++) {
            if (selected != null && rows.get(i).dev().sysName().equals(selected.sysName())) {
                list.setSelectedIndex(i);
                return;
            }
        }
        if (!known1.isEmpty() || !jtag.isEmpty()) {
            list.setSelectedIndex(0);
        }
        showSelected();
    }

    private List<OpenFpgaLoader.Cable> matchingCables(UsbDevice d) {
        return cables.stream().filter(c -> c.vidPid().equals(d.vidPid())).toList();
    }

    private static String boardName(String id) {
        return BoardRepository.standard().find(id)
                .flatMap(e -> e.result().board())
                .map(b -> b.board().name().value() != null ? b.board().name().value() : id)
                .orElse(id);
    }

    private void showSelected() {
        Row r = list.getSelectedValue();
        result.setText("");
        candidates.setModel(new DefaultComboBoxModel<>());
        lastRecognition = null;
        if (r == null) {
            title.setText("Selecciona un dispositivo");
            for (JLabel l : new JLabel[]{vidPid, maker, product, serial, busDev, state}) {
                l.setText("—");
            }
            cable.setModel(new DefaultComboBoxModel<>());
            updateButtons();
            return;
        }
        UsbDevice d = r.dev();
        title.setText(d.label());
        vidPid.setText(d.vidPid());
        maker.setText(orDash(d.manufacturer()));
        product.setText(orDash(d.product()));
        serial.setText(orDash(d.serial()));
        busDev.setText(d.busDev());
        busDev.setToolTipText(d.devNode().toString());
        for (JLabel l : new JLabel[]{title, maker, product, serial}) {
            l.setToolTipText(l.getText());
        }
        Optional<KnownProbes.Known> k = known.lookup(d);
        switch (r.status()) {
            case KNOWN -> {
                state.setText("Reconocida: " + r.note() + " (" + k.get().model() + ", " + k.get().idcode()
                        + "; confirmada el " + k.get().date() + ")");
                state.setForeground(KNOWN_FG);
            }
            case JTAG -> {
                state.setText("Adaptador JTAG; la FPGA aún no se ha reconocido");
                state.setForeground(JTAG_FG);
            }
            case OTHER -> {
                state.setText("No es un adaptador JTAG conocido");
                state.setForeground(new Color(0x4B5563));
            }
        }

        // Cables: primero los que coinciden con el VID:PID; luego todos, por si el adaptador
        // usa un VID:PID propio. No se preselecciona si hay varios: elegir el cable decide
        // qué patillas mueve el adaptador.
        List<String> match = sortBySuggestion(d, matchingCables(d).stream().map(OpenFpgaLoader.Cable::name).toList());
        DefaultComboBoxModel<String> m = new DefaultComboBoxModel<>();
        if (match.size() != 1) {
            m.addElement(match.isEmpty() ? "— elige el cable —"
                    : "— elige el cable (" + match.size() + " coinciden con " + d.vidPid() + ") —");
        }
        match.forEach(m::addElement);
        cables.stream().map(OpenFpgaLoader.Cable::name).filter(n -> !match.contains(n)).forEach(m::addElement);
        cable.setModel(m);
        if (k.isPresent()) {
            cable.setSelectedItem(k.get().cable());
        }

        if (!Files.isWritable(d.devNode()) && r.status() != Status.OTHER) {
            result.setText(permissionHelp(d));
        } else if (r.status() == Status.OTHER) {
            result.setText("Este dispositivo no tiene el VID:PID de ningún cable que conozca openFPGALoader.\n"
                    + "Si sabes que es un adaptador JTAG, elige su tipo en «Cable JTAG» y pulsa Reconocer.");
        }
        state.setToolTipText(state.getText());
        updateButtons();
    }

    /**
     * Pone primero los cables cuyo nombre aparece en el fabricante o el producto
     * (p. ej. «digilent» en «Digilent Adept USB Device»). Es solo una ayuda para
     * encontrarlo en la lista: no se selecciona solo.
     */
    static List<String> sortBySuggestion(UsbDevice d, List<String> names) {
        List<String> first = new ArrayList<>();
        List<String> rest = new ArrayList<>();
        for (String n : names) {
            (isSuggested(d, n) ? first : rest).add(n);
        }
        first.addAll(rest);
        return first;
    }

    static boolean isSuggested(UsbDevice d, String cableName) {
        String text = ((d.manufacturer() == null ? "" : d.manufacturer()) + " "
                + (d.product() == null ? "" : d.product())).toLowerCase(java.util.Locale.ROOT);
        String base = cableName.toLowerCase(java.util.Locale.ROOT).split("_")[0];
        return base.length() >= 4 && text.contains(base);
    }

    private static String orDash(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }

    private String selectedCable() {
        Object v = cable.getSelectedItem();
        return v == null || v.toString().startsWith("—") ? null : v.toString();
    }

    private void updateButtons() {
        Row r = list.getSelectedValue();
        recognize.setEnabled(r != null && ofl.isPresent() && selectedCable() != null);
        rememberBtn.setEnabled(r != null && candidates.getSelectedItem() instanceof BoardRecognizer.Candidate
                && r.dev().equals(lastRecognized));
        forgetBtn.setEnabled(r != null && r.status() == Status.KNOWN);
    }

    // ------------------------------------------------------------------ acciones

    private void recognizeSelected() {
        Row r = list.getSelectedValue();
        String cab = selectedCable();
        if (r == null || cab == null || ofl.isEmpty()) {
            return;
        }
        UsbDevice d = r.dev();
        if (!Files.isWritable(d.devNode())) {
            result.setText(permissionHelp(d));
            return;
        }
        recognize.setEnabled(false);
        result.setText("Leyendo la cadena JTAG con el cable " + cab + "...\n");
        OpenFpgaLoader tool = ofl.get();
        new SwingWorker<OpenFpgaLoader.DetectResult, Void>() {
            @Override
            protected OpenFpgaLoader.DetectResult doInBackground() {
                return tool.detect(d, cab);
            }

            @Override
            protected void done() {
                try {
                    showRecognition(d, cab, get());
                } catch (InterruptedException | ExecutionException ex) {
                    result.setText("Error al ejecutar openFPGALoader: " + ex.getMessage());
                }
                updateButtons();
            }
        }.execute();
    }

    private void showRecognition(UsbDevice d, String cab, OpenFpgaLoader.DetectResult det) {
        StringBuilder sb = new StringBuilder();
        sb.append("$ ").append(det.command()).append("\n\n");
        if (!det.ok() && det.chain().isEmpty()) {
            sb.append("openFPGALoader no pudo leer la cadena:\n").append(det.output().strip()).append("\n");
            if (det.output().toLowerCase().contains("access") || det.output().toLowerCase().contains("permission")) {
                sb.append("\n").append(permissionHelp(d));
            }
            result.setText(sb.toString());
            return;
        }
        BoardRecognizer.Recognition rec = BoardRecognizer.recognize(det.chain(), BoardRepository.standard());
        sb.append("Cadena JTAG:\n");
        det.chain().forEach(c -> sb.append("  ").append(c.index()).append(": ").append(c.describe()).append("\n"));
        sb.append("\n");
        rec.notes().forEach(n -> sb.append("• ").append(n).append("\n"));
        if (rec.candidates().isEmpty()) {
            sb.append("\nNinguna tarjeta de la base de UFBR lleva ese chip.\n");
        } else {
            sb.append("\nTarjetas candidatas de la base de UFBR:\n");
            rec.candidates().forEach(c -> sb.append("  ").append(c.name()).append(" (").append(c.board().id())
                    .append("), FPGA ").append(c.board().fpga().part().value()).append("\n"));
            sb.append(rec.candidates().size() == 1
                    ? "\nSi es tu tarjeta, pulsa «Recordar esta tarjeta» y la próxima vez aparecerá en verde.\n"
                    : "\nElige la tuya en «Tarjeta» y pulsa «Recordar esta tarjeta».\n");
        }
        result.setText(sb.toString());
        result.setCaretPosition(0);

        lastRecognition = rec;
        lastRecognized = d;
        lastCable = cab;
        DefaultComboBoxModel<BoardRecognizer.Candidate> m = new DefaultComboBoxModel<>();
        rec.candidates().forEach(m::addElement);
        candidates.setModel(m);
        if (rec.candidates().size() != 1) {
            candidates.setSelectedIndex(-1);
        }
    }

    private void rememberSelected() {
        Row r = list.getSelectedValue();
        if (r == null || lastRecognition == null || !(candidates.getSelectedItem() instanceof BoardRecognizer.Candidate c)) {
            return;
        }
        UsbDevice d = r.dev();
        if (d.serial() == null || d.serial().isBlank()) {
            int ok = JOptionPane.showConfirmDialog(this, "Este adaptador no tiene número de serie: se recordará por el "
                    + "puerto USB (" + d.sysName() + ").\nSi lo enchufas en otro puerto habrá que reconocerlo de nuevo.",
                    "Recordar tarjeta", JOptionPane.OK_CANCEL_OPTION, JOptionPane.INFORMATION_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) {
                return;
            }
        }
        try {
            known.remember(d, new KnownProbes.Known(c.board().id(), lastCable,
                    c.fpga().idcode() == null ? null : String.format("0x%08x", c.fpga().idcode()),
                    c.fpga().model(), LocalDate.now().toString()));
            fillList();
        } catch (java.io.IOException ex) {
            JOptionPane.showMessageDialog(this, "No se pudo guardar en " + known.file() + ":\n" + ex.getMessage(),
                    "Recordar tarjeta", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void forgetSelected() {
        Row r = list.getSelectedValue();
        if (r == null) {
            return;
        }
        try {
            known.forget(r.dev());
            fillList();
        } catch (java.io.IOException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "Olvidar", JOptionPane.ERROR_MESSAGE);
        }
    }

    static String permissionHelp(UsbDevice d) {
        return "Tu usuario no puede escribir en " + d.devNode() + ", así que openFPGALoader no puede usar el "
                + "adaptador.\n\nHace falta (una sola vez) la regla udev oficial de openFPGALoader v1.1.1:\n\n"
                + "  sudo curl -fsSL -o /etc/udev/rules.d/99-openfpgaloader.rules \\\n      " + UDEV_URL + "\n"
                + "  sudo udevadm control --reload-rules && sudo udevadm trigger\n\n"
                + "Después desconecta y vuelve a conectar el cable y pulsa «Actualizar».";
    }

    // ------------------------------------------------------------------ dibujo

    private static final class RowRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean sel, boolean focus) {
            super.getListCellRendererComponent(l, value, index, sel, focus);
            Row r = (Row) value;
            String sub = r.dev().vidPid() + "  ·  bus " + r.dev().busDev();
            String dot = switch (r.status()) {
                case KNOWN -> "<font color='#16a34a'>●</font> ";
                case JTAG -> "<font color='#d97706'>●</font> ";
                case OTHER -> "&nbsp;&nbsp;&nbsp;";
            };
            String head = r.status() == Status.KNOWN ? r.note() + " — " + r.dev().label() : r.dev().label();
            setText("<html>" + dot + "<b>" + esc(head) + "</b><br><small>&nbsp;&nbsp;&nbsp;&nbsp;" + esc(sub)
                    + "</small></html>");
            setBorder(BorderFactory.createEmptyBorder(3, 4, 3, 4));
            if (!sel) {
                switch (r.status()) {
                    case KNOWN -> {
                        setBackground(KNOWN_BG);
                        setForeground(KNOWN_FG);
                    }
                    case JTAG -> {
                        setBackground(JTAG_BG);
                        setForeground(JTAG_FG);
                    }
                    case OTHER -> { }
                }
            }
            return this;
        }

        private static String esc(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }
}
