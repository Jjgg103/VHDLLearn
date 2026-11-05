package com.vhdllearn.ui;

import com.vhdllearn.editor.VhdlEditorPanel;
import java.awt.BorderLayout;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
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
    private final JLabel statusBar = new JLabel(" ");
    private final JFileChooser fileChooser = new JFileChooser();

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
        getContentPane().add(splitPane, BorderLayout.CENTER);
        getContentPane().add(statusBar, BorderLayout.SOUTH);
        setJMenuBar(createMenuBar());

        editor.setOnStateChange(this::updateTitleAndStatus);
        // El circuito se redibuja en tiempo real con cada cambio del código.
        circuitPanel.setSource(editor::getText);
        editor.setOnTextChange(circuitPanel::scheduleRefresh);
        circuitPanel.refresh();
        updateTitleAndStatus();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                splitPane.setDividerLocation(0.5);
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
