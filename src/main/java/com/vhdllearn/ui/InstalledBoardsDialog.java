package com.vhdllearn.ui;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.BoardStore;
import com.vhdllearn.ufbr.store.LitexCatalog;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Window;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;

/**
 * Ventana «Tarjetas instaladas», que se abre desde «Conexiones FPGA».
 *
 * <p>UFBR no trae cientos de tarjetas: las descarga del catálogo de
 * LiteX-boards cuando reconoce una y borra las descargadas que dejan de
 * usarse. Aquí el usuario marca «Mantener» en las que va a usar para que no se
 * borren, añade tarjetas desde internet y desinstala las que sobran.
 *
 * <p>Toda la lógica está en {@code ufbr.store}; esta clase solo la muestra.
 */
final class InstalledBoardsDialog extends JDialog {

    private static final Color MUTED = new Color(0x6B7280);

    private final BoardService svc;
    private final Runnable onChange;

    private final InstalledModel installed = new InstalledModel();
    private final JTable installedTable = new JTable(installed);
    private final JLabel installedStatus = new JLabel(" ");
    private final JButton removeBtn = new JButton("Desinstalar");
    private final JButton pruneBtn = new JButton("Borrar las no marcadas");

    private final CatalogModel catalog = new CatalogModel();
    private final JTable catalogTable = new JTable(catalog);
    private final JTextField query = new JTextField(24);
    private final JLabel catalogStatus = new JLabel(" ");
    private final JButton installBtn = new JButton("Instalar y mantener");
    private final JButton refreshBtn = new JButton("Actualizar catálogo");

    InstalledBoardsDialog(Window owner, BoardService svc, Runnable onChange) {
        super(owner, "Tarjetas instaladas", ModalityType.MODELESS);
        this.svc = svc;
        this.onChange = onChange;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setSize(860, 480);
        setLocationRelativeTo(owner);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Instaladas", installedPanel());
        tabs.addTab("Añadir desde internet", catalogPanel());
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedIndex() == 1 && catalog.rows.isEmpty()) {
                loadCatalog(false);
            }
        });
        getContentPane().add(tabs, BorderLayout.CENTER);
        reloadInstalled();
    }

    // ------------------------------------------------------------------ instaladas

    private JPanel installedPanel() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JLabel help = new JLabel("<html>UFBR descarga de internet la tarjeta que reconoce y borra las descargadas "
                + "que dejan de usarse, para no ocupar espacio. Marca <b>Mantener</b> en las que vayas a usar "
                + "y no se borrarán.</html>");
        help.setForeground(MUTED);
        p.add(help, BorderLayout.NORTH);

        installedTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        installedTable.setAutoCreateRowSorter(true);
        installedTable.getColumnModel().getColumn(0).setMaxWidth(80);
        installedTable.getSelectionModel().addListSelectionListener(e -> updateButtons());
        p.add(new JScrollPane(installedTable), BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout());
        installedStatus.setForeground(MUTED);
        south.add(installedStatus, BorderLayout.WEST);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btns.add(removeBtn);
        btns.add(pruneBtn);
        south.add(btns, BorderLayout.EAST);
        p.add(south, BorderLayout.SOUTH);

        removeBtn.addActionListener(e -> removeSelected());
        pruneBtn.addActionListener(e -> prune());
        return p;
    }

    /** Fila de «Instaladas». {@code installed} es {@code null} para las incluidas en UFBR. */
    private record InstalledRow(String id, String name, String part, BoardStore.Installed installed) {
        boolean bundled() {
            return installed == null;
        }
    }

    private final class InstalledModel extends AbstractTableModel {
        final List<InstalledRow> rows = new ArrayList<>();
        private final String[] cols = {"Mantener", "Tarjeta", "Nombre", "FPGA", "Origen", "Último uso"};

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int c) {
            return cols[c];
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return c == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int r, int c) {
            return c == 0 && !rows.get(r).bundled();
        }

        @Override
        public Object getValueAt(int r, int c) {
            InstalledRow row = rows.get(r);
            return switch (c) {
                case 0 -> row.bundled() || row.installed().keep();
                case 1 -> row.id();
                case 2 -> row.name();
                case 3 -> row.part();
                case 4 -> row.bundled() ? "incluida en UFBR"
                        : row.installed().origin() + (row.installed().commit() != null
                        ? " " + row.installed().commit().substring(0, Math.min(7, row.installed().commit().length())) : "")
                        + (svc.remembered().contains(row.id()) ? " · recordada para un adaptador" : "");
                case 5 -> row.bundled() ? "" : Optional.ofNullable(row.installed().lastUsed()).orElse("—");
                default -> "";
            };
        }

        @Override
        public void setValueAt(Object v, int r, int c) {
            InstalledRow row = rows.get(r);
            if (c != 0 || row.bundled()) {
                return;
            }
            try {
                svc.store().setKeep(row.id(), Boolean.TRUE.equals(v));
            } catch (IOException ex) {
                error("Mantener", ex);
            }
            reloadInstalled();
        }
    }

    /** Vuelve a leer las tarjetas instaladas (otra ventana pudo cambiarlas). */
    void reload() {
        reloadInstalled();
        catalog.fireTableDataChanged();
    }

    private void reloadInstalled() {
        installed.rows.clear();
        BoardRepository bundled = BoardRepository.bundled();
        for (BoardRepository.Entry e : bundled.all()) {
            Board b = e.result().board().orElse(null);
            installed.rows.add(new InstalledRow(e.id(), b == null ? "?" : b.board().name().value(),
                    b == null ? "?" : b.fpga().part().value(), null));
        }
        BoardRepository mine = svc.store().repository();
        for (BoardStore.Installed i : svc.store().list()) {
            Board b = mine.find(i.id()).flatMap(x -> x.result().board()).orElse(null);
            installed.rows.add(new InstalledRow(i.id(), b == null ? "?" : b.board().name().value(),
                    b == null ? "?" : b.fpga().part().value(), i));
        }
        installed.fireTableDataChanged();
        long kept = svc.store().list().stream().filter(i -> svc.protectedFromCleanup(i.id())).count();
        installedStatus.setText(svc.store().list().size() + " descargada(s), " + kept + " se conserva(n) · "
                + (svc.store().diskBytes() + 1023) / 1024 + " KB");
        installedStatus.setToolTipText("Guardadas en " + svc.store().root());
        updateButtons();
        onChange.run();
    }

    private Optional<InstalledRow> selectedInstalled() {
        int v = installedTable.getSelectedRow();
        return v < 0 ? Optional.empty() : Optional.of(installed.rows.get(installedTable.convertRowIndexToModel(v)));
    }

    private void removeSelected() {
        Optional<InstalledRow> r = selectedInstalled();
        if (r.isEmpty() || r.get().bundled()) {
            return;
        }
        try {
            svc.store().remove(r.get().id());
        } catch (IOException ex) {
            error("Desinstalar", ex);
        }
        reloadInstalled();
        catalog.fireTableDataChanged();
    }

    private void prune() {
        long n = svc.store().list().stream().filter(i -> !svc.protectedFromCleanup(i.id())).count();
        if (n == 0) {
            JOptionPane.showMessageDialog(this, "Todas las tarjetas descargadas se mantienen o están recordadas"
                    + " para un adaptador.",
                    "Borrar las no marcadas", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (JOptionPane.showConfirmDialog(this, "Se desinstalarán " + n + " tarjeta(s) descargada(s) sin «Mantener».\n"
                + "Las recordadas para un adaptador se conservan.\n"
                + "Si vuelves a conectar alguna, UFBR la descargará de nuevo.", "Borrar las no marcadas",
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            svc.prune();
        } catch (IOException ex) {
            error("Borrar", ex);
        }
        reloadInstalled();
        catalog.fireTableDataChanged();
    }

    // ------------------------------------------------------------------ catálogo

    private JPanel catalogPanel() {
        JPanel p = new JPanel(new BorderLayout(0, 6));
        p.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.X_AXIS));
        north.add(new JLabel("Buscar (nombre, fabricante o chip): "));
        north.add(query);
        north.add(Box.createHorizontalStrut(6));
        JButton search = new JButton("Buscar");
        north.add(search);
        p.add(north, BorderLayout.NORTH);

        catalogTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        catalogTable.setAutoCreateRowSorter(true);
        catalogTable.getSelectionModel().addListSelectionListener(e -> updateButtons());
        p.add(new JScrollPane(catalogTable), BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout());
        catalogStatus.setForeground(MUTED);
        south.add(catalogStatus, BorderLayout.WEST);
        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        btns.add(refreshBtn);
        btns.add(installBtn);
        south.add(btns, BorderLayout.EAST);
        p.add(south, BorderLayout.SOUTH);

        search.addActionListener(e -> filter());
        query.addActionListener(e -> filter());
        refreshBtn.addActionListener(e -> loadCatalog(true));
        installBtn.addActionListener(e -> installSelected());
        return p;
    }

    private final class CatalogModel extends AbstractTableModel {
        List<LitexCatalog.Entry> all = List.of();
        List<LitexCatalog.Entry> rows = new ArrayList<>();
        /** Ids disponibles (incluidas e instaladas), leídos una vez por recarga. */
        Set<String> available = Set.of();
        private final String[] cols = {"Tarjeta", "FPGA", "Recursos", "Pines", "Estado"};

        @Override
        public void fireTableDataChanged() {
            available = Set.copyOf(svc.repository().ids());
            super.fireTableDataChanged();
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int c) {
            return cols[c];
        }

        @Override
        public Object getValueAt(int r, int c) {
            LitexCatalog.Entry e = rows.get(r);
            return switch (c) {
                case 0 -> e.id();
                case 1 -> e.part();
                case 2 -> e.summary();
                case 3 -> e.trusted() + "/" + e.pins();
                case 4 -> !e.installable() ? "no se puede importar"
                        : available.contains(e.id()) ? "instalada" : "";
                default -> "";
            };
        }
    }

    private void loadCatalog(boolean refresh) {
        refreshBtn.setEnabled(false);
        catalogStatus.setText(refresh || svc.catalog().isEmpty()
                ? "Descargando el catálogo de " + LitexCatalog.REPOSITORY + " (≈1,3 MB)..." : "Leyendo el catálogo...");
        background(() -> refresh ? svc.refreshCatalog() : svc.catalogOrDownload(), c -> {
            catalog.all = c.boards();
            filter();
            catalogStatus.setText(c.installableCount() + " tarjetas · " + c.fetched());
            catalogStatus.setToolTipText(LitexCatalog.REPOSITORY + ", commit " + c.commit());
        }, ex -> catalogStatus.setText("No se pudo obtener el catálogo: " + ex.getMessage()),
                () -> refreshBtn.setEnabled(true));
    }

    private void filter() {
        String q = query.getText().trim();
        catalog.rows = new ArrayList<>(q.isEmpty() ? catalog.all
                : svc.catalog().map(c -> c.search(q)).orElse(List.of()));
        catalog.fireTableDataChanged();
        updateButtons();
    }

    private Optional<LitexCatalog.Entry> selectedCatalog() {
        int v = catalogTable.getSelectedRow();
        return v < 0 ? Optional.empty() : Optional.of(catalog.rows.get(catalogTable.convertRowIndexToModel(v)));
    }

    private void installSelected() {
        Optional<LitexCatalog.Entry> e = selectedCatalog();
        if (e.isEmpty() || !e.get().installable()) {
            return;
        }
        String id = e.get().id();
        installBtn.setEnabled(false);
        catalogStatus.setText("Descargando " + id + "...");
        background(() -> svc.install(id, true), i -> {
            catalogStatus.setText("✔ " + id + " instalada; se mantiene.");
            reloadInstalled();
            catalog.fireTableDataChanged();
        }, ex -> error("Instalar " + id, ex), this::updateButtons);
    }

    // ------------------------------------------------------------------ comunes

    private void updateButtons() {
        Optional<InstalledRow> r = selectedInstalled();
        removeBtn.setEnabled(r.isPresent() && !r.get().bundled());
        pruneBtn.setEnabled(svc.store().list().stream().anyMatch(i -> !svc.protectedFromCleanup(i.id())));
        Optional<LitexCatalog.Entry> c = selectedCatalog();
        installBtn.setEnabled(c.isPresent() && c.get().installable() && !svc.store().isInstalled(c.get().id()));
    }

    private void error(String what, Exception ex) {
        JOptionPane.showMessageDialog(this, ex.getMessage(), what, JOptionPane.ERROR_MESSAGE);
    }

    @FunctionalInterface
    private interface Job<T> {
        T run() throws IOException;
    }

    /** Ejecuta {@code job} fuera del hilo de Swing y entrega el resultado en él. */
    private <T> void background(Job<T> job, java.util.function.Consumer<T> ok,
                                java.util.function.Consumer<Exception> fail, Runnable always) {
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return job.run();
            }

            @Override
            protected void done() {
                try {
                    ok.accept(get());
                } catch (ExecutionException ex) {
                    fail.accept(ex.getCause() instanceof Exception c ? c : ex);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally {
                    always.run();
                }
            }
        }.execute();
    }
}
