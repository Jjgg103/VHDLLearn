package com.vhdllearn.ui;

import com.vhdllearn.editor.VhdlEditorPanel;
import com.vhdllearn.ghdl.GhdlRunner;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.Timer;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JSplitPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.DefaultEditorKit;

/**
 * Ventana principal. Dividida en dos: a la izquierda el editor VHDL y a la
 * derecha el panel de simulación.
 */
public class MainWindow extends JFrame {

    private static final String APP_NAME = "VHDLLearn";

    private final VhdlEditorPanel editor = new VhdlEditorPanel();
    private final CircuitPanel circuitPanel = new CircuitPanel();
    private final JSplitPane splitPane;
    private final JSplitPane verticalSplit;
    private final GhdlConsolePanel console = new GhdlConsolePanel();
    private final Optional<GhdlRunner> ghdl = GhdlRunner.locate();
    private GhdlRunner.Options ghdlOptions = GhdlRunner.Options.defaults();
    private boolean liveCheck = true;
    private boolean busy;
    private Path lastWave;
    private final AtomicLong checkGeneration = new AtomicLong();
    private final Timer checkTimer = new Timer(700, e -> liveCheck());
    private final ExecutorService buildWorker = daemonExecutor("ghdl-compilacion");
    private final ExecutorService checkWorker = daemonExecutor("ghdl-verificacion");
    private final List<javax.swing.Action> ghdlActions = new java.util.ArrayList<>();
    private javax.swing.Action wavesAction;
    private final JLabel statusBar = new JLabel(" ");
    private final JFileChooser fileChooser = new JFileChooser();
    private FpgaConnectionsDialog fpgaDialog;
    private final javax.swing.Action fpgaAction = action("Conexiones FPGA...", e -> openFpgaConnections());

    public MainWindow() {
        super(APP_NAME);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1200, 750);
        setLocationRelativeTo(null);

        fileChooser.setFileFilter(new FileNameExtensionFilter("Archivos VHDL (*.vhd, *.vhdl)", "vhd", "vhdl"));

        splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, editor, circuitPanel);
        splitPane.setResizeWeight(0.5);
        splitPane.setContinuousLayout(true);
        splitPane.setOneTouchExpandable(true);

        statusBar.setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));

        getContentPane().setLayout(new BorderLayout());
        verticalSplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT, splitPane, console);
        verticalSplit.setResizeWeight(0.75);
        verticalSplit.setContinuousLayout(true);
        verticalSplit.setOneTouchExpandable(true);
        // JSplitPane reserva F6 (cambiar de panel) y F8 (redimensionar); se liberan para
        // "Ver ondas" y "Conexiones FPGA".
        for (JSplitPane sp : new JSplitPane[]{splitPane, verticalSplit}) {
            for (int key : new int[]{KeyEvent.VK_F6, KeyEvent.VK_F8}) {
                sp.getInputMap(JSplitPane.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                        .put(KeyStroke.getKeyStroke(key, 0), "none");
            }
        }
        getContentPane().add(verticalSplit, BorderLayout.CENTER);
        getContentPane().add(statusBar, BorderLayout.SOUTH);
        setJMenuBar(createMenuBar());

        editor.setOnStateChange(this::updateTitleAndStatus);
        // El circuito se redibuja en tiempo real con cada cambio del código.
        circuitPanel.setSource(editor::getText);
        editor.setOnTextChange(() -> {
            circuitPanel.scheduleRefresh();
            if (liveCheck) {
                checkTimer.restart();
            }
        });
        checkTimer.setRepeats(false);
        setupGhdl();
        circuitPanel.refresh();
        updateTitleAndStatus();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                splitPane.setDividerLocation(0.5);
                verticalSplit.setDividerLocation(0.75);
                editor.focusEditor();
            }

            @Override
            public void windowClosing(WindowEvent e) {
                if (confirmDiscardChanges()) {
                    dispose();
                    System.exit(0);
                }
            }
        });
    }

    // ------------------------------------------------------------------ menús

    private JMenuBar createMenuBar() {
        JMenuBar bar = new JMenuBar();

        JMenu fileMenu = new JMenu("Archivo");
        fileMenu.setMnemonic(KeyEvent.VK_A);
        fileMenu.add(item(action("Nuevo", e -> newFile()), KeyEvent.VK_N, 0));
        fileMenu.add(item(action("Abrir...", e -> openFile()), KeyEvent.VK_O, 0));
        fileMenu.addSeparator();
        fileMenu.add(item(action("Guardar", e -> save()), KeyEvent.VK_S, 0));
        fileMenu.add(item(action("Guardar como...", e -> saveAs()), KeyEvent.VK_S, InputEvent.SHIFT_DOWN_MASK));
        fileMenu.addSeparator();
        fileMenu.add(item(action("Salir", e -> dispatchEvent(new WindowEvent(this, WindowEvent.WINDOW_CLOSING))), KeyEvent.VK_Q, 0));
        bar.add(fileMenu);

        JMenu editMenu = new JMenu("Editar");
        editMenu.setMnemonic(KeyEvent.VK_E);
        editMenu.add(item(action("Deshacer", e -> editor.undo()), KeyEvent.VK_Z, 0));
        editMenu.add(item(action("Rehacer", e -> editor.redo()), KeyEvent.VK_Y, 0));
        editMenu.addSeparator();
        editMenu.add(item(renamed(new DefaultEditorKit.CutAction(), "Cortar"), KeyEvent.VK_X, 0));
        editMenu.add(item(renamed(new DefaultEditorKit.CopyAction(), "Copiar"), KeyEvent.VK_C, 0));
        editMenu.add(item(renamed(new DefaultEditorKit.PasteAction(), "Pegar"), KeyEvent.VK_V, 0));
        editMenu.addSeparator();
        editMenu.add(item(action("Seleccionar todo", e -> editor.selectAll()), KeyEvent.VK_A, 0));
        bar.add(editMenu);

        bar.add(createGhdlMenu());

        JMenu fpgaMenu = new JMenu("FPGA");
        fpgaMenu.setMnemonic(KeyEvent.VK_F);
        fpgaMenu.add(fkey(fpgaAction, KeyEvent.VK_F8));
        bar.add(fpgaMenu);

        return bar;
    }

    private static Action action(String name, java.util.function.Consumer<ActionEvent> handler) {
        return new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                handler.accept(e);
            }
        };
    }

    private static Action renamed(Action a, String name) {
        a.putValue(Action.NAME, name);
        return a;
    }

    private static JMenuItem item(Action a, int key, int extraModifiers) {
        JMenuItem mi = new JMenuItem(a);
        mi.setAccelerator(KeyStroke.getKeyStroke(key, InputEvent.CTRL_DOWN_MASK | extraModifiers));
        return mi;
    }

    // ------------------------------------------------------------------ GHDL

    private JMenu createGhdlMenu() {
        JMenu m = new JMenu("GHDL");
        m.setMnemonic(KeyEvent.VK_G);

        javax.swing.Action check = action("Verificar sintaxis", e -> runGhdl("Verificando",
                (r) -> r.analyze(editor.getText(), ghdlOptions)));
        javax.swing.Action sim = action("Compilar y simular", e -> runGhdl("Simulando",
                (r) -> r.simulate(editor.getText(), ghdlOptions)));
        wavesAction = action("Ver ondas en GTKWave", e -> openWaves());
        wavesAction.setEnabled(false);
        ghdlActions.add(check);
        ghdlActions.add(sim);

        m.add(fkey(check, KeyEvent.VK_F7));
        m.add(fkey(sim, KeyEvent.VK_F5));
        m.add(fkey(wavesAction, KeyEvent.VK_F6));
        m.addSeparator();

        JCheckBoxMenuItem live = new JCheckBoxMenuItem("Verificación automática al escribir", liveCheck);
        live.addActionListener(e -> {
            liveCheck = live.isSelected();
            if (liveCheck) {
                liveCheck();
            } else {
                checkGeneration.incrementAndGet();
                editor.setDiagnostics(List.of());
            }
        });
        m.add(live);

        JMenu std = new JMenu("Estándar VHDL");
        ButtonGroup g = new ButtonGroup();
        for (String[] opt : new String[][]{{"93c", "VHDL-93 (flexible)"}, {"02", "VHDL-2002"}, {"08", "VHDL-2008"}}) {
            JRadioButtonMenuItem it = new JRadioButtonMenuItem(opt[1], opt[0].equals(ghdlOptions.std()));
            it.addActionListener(e -> {
                ghdlOptions = new GhdlRunner.Options(opt[0], ghdlOptions.synopsys(),
                        ghdlOptions.stopTime(), ghdlOptions.topEntity());
                liveCheck();
            });
            g.add(it);
            std.add(it);
        }
        m.add(std);

        JCheckBoxMenuItem syn = new JCheckBoxMenuItem(
                "Permitir paquetes de Synopsys (std_logic_unsigned...)", ghdlOptions.synopsys());
        syn.addActionListener(e -> {
            ghdlOptions = new GhdlRunner.Options(ghdlOptions.std(), syn.isSelected(),
                    ghdlOptions.stopTime(), ghdlOptions.topEntity());
            liveCheck();
        });
        m.add(syn);

        m.add(new JMenuItem(action("Tiempo de simulación...", e -> askStopTime())));
        m.add(new JMenuItem(action("Entidad superior...", e -> askTopEntity())));

        for (int i = 0; i < m.getItemCount(); i++) {
            if (m.getItem(i) != null && ghdl.isEmpty()) {
                m.getItem(i).setEnabled(false);
            }
        }

        JButton bCheck = GhdlConsolePanel.button("Verificar", "Analizar con GHDL (F7)",
                () -> check.actionPerformed(null));
        JButton bSim = GhdlConsolePanel.button("▶ Simular", "Compilar y simular con GHDL (F5)",
                () -> sim.actionPerformed(null));
        JButton bWave = new JButton(wavesAction);
        bWave.setText("Ondas");
        bWave.setToolTipText("Abrir las ondas de la última simulación en GTKWave (F6)");
        bWave.setMargin(new java.awt.Insets(2, 8, 2, 8));
        bWave.setFocusable(false);
        bCheck.setEnabled(ghdl.isPresent());
        bSim.setEnabled(ghdl.isPresent());
        console.addAction(bCheck);
        console.addAction(bSim);
        console.addAction(bWave);
        JButton bFpga = GhdlConsolePanel.button("FPGA", "Ver las conexiones USB y reconocer la tarjeta FPGA (F8)",
                this::openFpgaConnections);
        console.addAction(bFpga);
        return m;
    }

    /** Abre (o trae al frente) la ventana de conexiones FPGA. */
    private void openFpgaConnections() {
        if (fpgaDialog == null || !fpgaDialog.isDisplayable()) {
            fpgaDialog = new FpgaConnectionsDialog(this, this::designForFpga,
                    new FpgaConnectionsDialog.EditorAccess(editor::getText, editor::replaceText,
                            editor::getDisplayName));
        }
        fpgaDialog.setVisible(true);
        fpgaDialog.toFront();
    }

    /**
     * El VHDL del editor para «Compilar y cargar» en la ventana FPGA: si tiene cambios o
     * no se ha guardado nunca, lo guarda (preguntando dónde, si hace falta).
     */
    private Optional<java.nio.file.Path> designForFpga() {
        if ((editor.getFile() == null || editor.isModified()) && !save()) {
            return Optional.empty();
        }
        return editor.getFile() == null ? Optional.empty() : Optional.of(editor.getFile().toPath());
    }

    private static JMenuItem fkey(javax.swing.Action a, int key) {
        JMenuItem mi = new JMenuItem(a);
        mi.setAccelerator(KeyStroke.getKeyStroke(key, 0));
        return mi;
    }

    private static ExecutorService daemonExecutor(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    private void setupGhdl() {
        console.setOnDiagnosticClicked(d -> editor.goTo(d.line(), d.column()));
        if (ghdl.isEmpty()) {
            console.setStatus("GHDL no encontrado", new Color(0xC62828));
            console.info("No se encontró GHDL en el PATH.\n"
                    + "Instálalo (p. ej. 'sudo apt install ghdl') o indica su ruta con\n"
                    + "-Dghdl.path=/ruta/a/ghdl o la variable de entorno GHDL.\n");
            return;
        }
        GhdlRunner r = ghdl.get();
        console.setStatus("listo", null);
        buildWorker.submit(() -> {
            String v = r.version();
            SwingUtilities.invokeLater(() -> console.info(v + "  (" + r.executable() + ")\n"
                    + "F7 verifica, F5 compila y simula, F6 abre las ondas. "
                    + "Haz clic en un mensaje para ir a esa línea.\n"));
        });
        liveCheck();
    }

    /** Ejecuta una acción de GHDL en segundo plano y muestra el resultado. */
    private void runGhdl(String verb, Function<GhdlRunner, GhdlRunner.Result> job) {
        if (ghdl.isEmpty() || busy) {
            return;
        }
        busy = true;
        ghdlActions.forEach(a -> a.setEnabled(false));
        checkGeneration.incrementAndGet();      // descartar verificaciones en curso
        console.clear();
        console.setStatus(verb + "...", null);
        long start = System.nanoTime();
        buildWorker.submit(() -> {
            GhdlRunner.Result res;
            try {
                res = job.apply(ghdl.get());
            } catch (RuntimeException ex) {
                res = new GhdlRunner.Result(false, "Error interno: " + ex + "\n", List.of(), null, null);
            }
            GhdlRunner.Result r = res;
            long ms = (System.nanoTime() - start) / 1_000_000;
            SwingUtilities.invokeLater(() -> {
                busy = false;
                ghdlActions.forEach(a -> a.setEnabled(true));
                console.appendLog(r.log());
                editor.setDiagnostics(r.diagnostics());
                if (r.waveFile() != null) {
                    lastWave = r.waveFile();
                }
                wavesAction.setEnabled(lastWave != null && gtkwave().isPresent());
                long errs = r.errorCount();
                String extra = r.topEntity() != null ? " · entidad " + r.topEntity() : "";
                console.setStatus(r.success()
                        ? "correcto" + extra + " · " + ms + " ms"
                        : (errs > 0 ? errs + " error" + (errs == 1 ? "" : "es") : "falló") + extra,
                        r.success() ? new Color(0x2E7D32) : new Color(0xC62828));
            });
        });
    }

    /** Verificación rápida en segundo plano mientras se escribe (solo subrayados). */
    private void liveCheck() {
        checkTimer.stop();
        if (ghdl.isEmpty() || !liveCheck || busy) {
            return;
        }
        String code = editor.getText();
        GhdlRunner.Options opt = ghdlOptions;
        long gen = checkGeneration.incrementAndGet();
        checkWorker.submit(() -> {
            if (gen != checkGeneration.get()) {
                return;
            }
            GhdlRunner.Result r;
            try {
                r = ghdl.get().check(code, opt);
            } catch (RuntimeException ex) {
                return;
            }
            SwingUtilities.invokeLater(() -> {
                if (gen == checkGeneration.get()) {
                    editor.setDiagnostics(r.diagnostics());
                    long errs = r.errorCount();
                    console.setStatus(errs == 0 ? "sin errores de sintaxis"
                            : errs + " error" + (errs == 1 ? "" : "es") + " (pasa el ratón por el subrayado)",
                            errs == 0 ? new Color(0x2E7D32) : new Color(0xC62828));
                }
            });
        });
    }

    private void askStopTime() {
        Object v = JOptionPane.showInputDialog(this,
                "Tiempo máximo de simulación (p. ej. 100ns, 1us, 5ms).\nVacío = hasta que no haya más eventos.",
                APP_NAME, JOptionPane.QUESTION_MESSAGE, null, null, ghdlOptions.stopTime());
        if (v == null) {
            return;
        }
        String t = v.toString().trim().replace(" ", "");
        if (!t.isEmpty() && !t.matches("(?i)\\d+(\\.\\d+)?(fs|ps|ns|us|ms|sec|s|min|hr)")) {
            showError("Tiempo no válido: " + v + "\nUsa un número seguido de fs, ps, ns, us, ms o sec.");
            return;
        }
        ghdlOptions = new GhdlRunner.Options(ghdlOptions.std(), ghdlOptions.synopsys(), t, ghdlOptions.topEntity());
    }

    private void askTopEntity() {
        String auto = "(automática)";
        List<String> names = GhdlRunner.entityNames(editor.getText());
        Object[] choices = java.util.stream.Stream.concat(java.util.stream.Stream.of(auto), names.stream()).toArray();
        Object current = ghdlOptions.topEntity() == null ? auto : ghdlOptions.topEntity();
        Object v = JOptionPane.showInputDialog(this,
                "Entidad que se elabora y simula (normalmente el testbench):",
                APP_NAME, JOptionPane.QUESTION_MESSAGE, null, choices, current);
        if (v == null) {
            return;
        }
        ghdlOptions = new GhdlRunner.Options(ghdlOptions.std(), ghdlOptions.synopsys(),
                ghdlOptions.stopTime(), auto.equals(v) ? null : v.toString());
    }

    private static Optional<Path> gtkwave() {
        String path = System.getenv("PATH");
        if (path == null) {
            return Optional.empty();
        }
        for (String dir : path.split(File.pathSeparator)) {
            Path p = Path.of(dir, "gtkwave");
            if (java.nio.file.Files.isExecutable(p)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    private void openWaves() {
        Optional<Path> gw = gtkwave();
        if (lastWave == null || gw.isEmpty()) {
            showError(gw.isEmpty() ? "No se encontró GTKWave (sudo apt install gtkwave)."
                    : "Primero simula el diseño (F5).");
            return;
        }
        try {
            Process p = new ProcessBuilder(gw.get().toString(), lastWave.toString())
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            console.info("Abriendo GTKWave...\n");
            // GTKWave se cierra al instante si las ondas duran 0 ns (diseño sin estímulos).
            p.onExit().thenAccept(proc -> {
                if (proc.exitValue() != 0) {
                    SwingUtilities.invokeLater(() -> console.info(
                            "GTKWave se cerró (código " + proc.exitValue() + "). Si la simulación duró 0 ns "
                            + "no hay ondas que mostrar:\nescribe un testbench que cambie las entradas "
                            + "con 'wait for' y simula de nuevo.\n"));
                }
            });
        } catch (IOException ex) {
            showError("No se pudo abrir GTKWave:\n" + ex.getMessage());
        }
    }

    // -------------------------------------------------------- acciones archivo

    private void newFile() {
        if (confirmDiscardChanges()) {
            editor.newFile();
        }
    }

    private void openFile() {
        if (!confirmDiscardChanges()) {
            return;
        }
        if (fileChooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File f = fileChooser.getSelectedFile();
            try {
                editor.open(f);
            } catch (IOException ex) {
                showError("No se pudo abrir el archivo:\n" + ex.getMessage());
            }
        }
    }

    /** @return true si el archivo quedó guardado. */
    private boolean save() {
        if (editor.getFile() == null) {
            return saveAs();
        }
        try {
            editor.save(editor.getFile());
            return true;
        } catch (IOException ex) {
            showError("No se pudo guardar el archivo:\n" + ex.getMessage());
            return false;
        }
    }

    private boolean saveAs() {
        if (editor.getFile() != null) {
            fileChooser.setSelectedFile(editor.getFile());
        }
        if (fileChooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return false;
        }
        File f = fileChooser.getSelectedFile();
        String name = f.getName().toLowerCase();
        if (!name.endsWith(".vhd") && !name.endsWith(".vhdl")) {
            f = new File(f.getParentFile(), f.getName() + ".vhd");
        }
        if (f.exists() && !f.equals(editor.getFile())) {
            int r = JOptionPane.showConfirmDialog(this,
                    "El archivo " + f.getName() + " ya existe. ¿Reemplazarlo?",
                    APP_NAME, JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (r != JOptionPane.YES_OPTION) {
                return false;
            }
        }
        try {
            editor.save(f);
            return true;
        } catch (IOException ex) {
            showError("No se pudo guardar el archivo:\n" + ex.getMessage());
            return false;
        }
    }

    /** Pregunta si hay cambios sin guardar. @return true si se puede continuar. */
    private boolean confirmDiscardChanges() {
        if (!editor.isModified()) {
            return true;
        }
        int r = JOptionPane.showConfirmDialog(this,
                "Hay cambios sin guardar en " + editor.getDisplayName() + ". ¿Guardarlos?",
                APP_NAME, JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
        return switch (r) {
            case JOptionPane.YES_OPTION -> save();
            case JOptionPane.NO_OPTION -> true;
            default -> false;
        };
    }

    private void showError(String msg) {
        JOptionPane.showMessageDialog(this, msg, APP_NAME, JOptionPane.ERROR_MESSAGE);
    }

    private void updateTitleAndStatus() {
        SwingUtilities.invokeLater(() -> {
            String mark = editor.isModified() ? "*" : "";
            setTitle(mark + editor.getDisplayName() + " - " + APP_NAME);
            statusBar.setText(String.format("Línea %d, Columna %d    |    %d líneas    |    %s",
                    editor.getCaretLine(), editor.getCaretColumn(), editor.getLineCount(),
                    editor.getFile() == null ? "Sin guardar" : editor.getFile().getAbsolutePath()));
        });
    }
}
