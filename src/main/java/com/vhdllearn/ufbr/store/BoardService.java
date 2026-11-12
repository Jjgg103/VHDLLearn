package com.vhdllearn.ufbr.store;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader.ChainDevice;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Punto de entrada para obtener tarjetas: la base incluida en UFBR, las
 * instaladas y el catálogo de internet. Lo usan igual el CLI y la GUI.
 *
 * <p>El directorio de datos es {@code $UFBR_DATA}, {@code -Dufbr.data},
 * {@code $XDG_DATA_HOME/ufbr} o {@code ~/.local/share/ufbr}, por ese orden.
 */
public final class BoardService {

    /** Antigüedad a partir de la cual se vuelve a mirar en internet si no aparece un chip. */
    static final int STALE_DAYS = 7;

    private final BoardStore store;
    private final Path catalogFile;
    private final Fetcher net;
    /** Tarjetas recordadas para un adaptador ({@link KnownProbes}): la limpieza no las borra. */
    private final Supplier<Set<String>> remembered;
    private LitexCatalog catalog;

    private BoardService(Path dataDir, Fetcher net, Supplier<Set<String>> remembered) {
        this.store = BoardStore.at(dataDir);
        this.catalogFile = dataDir.resolve("catalog").resolve("litex-boards.json");
        this.net = net;
        this.remembered = remembered;
    }

    /** Sin tarjetas recordadas (pruebas). */
    public static BoardService at(Path dataDir, Fetcher net) {
        return at(dataDir, net, Set::of);
    }

    public static BoardService at(Path dataDir, Fetcher net, Supplier<Set<String>> remembered) {
        return new BoardService(dataDir, net, remembered);
    }

    public static BoardService standard() {
        return at(dataDir(), Fetcher.http(), () -> KnownProbes.standard().boards());
    }

    public static BoardService standardOffline() {
        return at(dataDir(), Fetcher.offline(), () -> KnownProbes.standard().boards());
    }

    public static Path dataDir() {
        for (String explicit : new String[]{System.getProperty("ufbr.data"), System.getenv("UFBR_DATA")}) {
            if (explicit != null && !explicit.isBlank()) {
                return Path.of(explicit);
            }
        }
        String xdg = System.getenv("XDG_DATA_HOME");
        Path base = xdg != null && !xdg.isBlank() ? Path.of(xdg) : Path.of(System.getProperty("user.home"), ".local", "share");
        return base.resolve("ufbr");
    }

    public BoardStore store() {
        return store;
    }

    /** La base incluida más las instaladas (si un id está en las dos, gana la incluida). */
    public BoardRepository repository() {
        return BoardRepository.layered(BoardRepository.bundled(), store.repository());
    }

    // ------------------------------------------------------------------ catálogo

    /** El catálogo guardado, sin conectarse. */
    public synchronized Optional<LitexCatalog> catalog() {
        if (catalog == null) {
            catalog = LitexCatalog.load(catalogFile).orElse(null);
        }
        return Optional.ofNullable(catalog);
    }

    /** Descarga el catálogo de nuevo. */
    public synchronized LitexCatalog refreshCatalog() throws IOException {
        LitexCatalog c = LitexCatalog.download(net);
        c.save(catalogFile);
        catalog = c;
        return c;
    }

    /** El catálogo guardado, o lo descarga si todavía no hay. */
    public LitexCatalog catalogOrDownload() throws IOException {
        Optional<LitexCatalog> c = catalog();
        return c.isPresent() ? c.get() : refreshCatalog();
    }

    /**
     * Tarjetas del catálogo con alguno de los chips de la cadena JTAG, sin las
     * ya disponibles. Si no hay ninguna y el catálogo tiene más de
     * {@value #STALE_DAYS} días, lo actualiza y vuelve a buscar: quizá la
     * tarjeta se añadió hace poco.
     */
    public List<LitexCatalog.Entry> remoteCandidates(List<ChainDevice> chain) throws IOException {
        List<String> models = chain.stream().filter(ChainDevice::isFpga).map(ChainDevice::model).toList();
        if (models.isEmpty()) {
            return List.of();
        }
        LitexCatalog c = catalogOrDownload();
        List<LitexCatalog.Entry> found = matching(c, models);
        if (found.isEmpty() && c.fetchedDate().isBefore(LocalDate.now().minusDays(STALE_DAYS))) {
            found = matching(refreshCatalog(), models);
        }
        Set<String> have = Set.copyOf(repository().ids());
        return found.stream().filter(e -> !have.contains(e.id())).toList();
    }

    private static List<LitexCatalog.Entry> matching(LitexCatalog c, List<String> models) {
        Map<String, LitexCatalog.Entry> out = new LinkedHashMap<>();
        for (String m : models) {
            c.matching(m).forEach(e -> out.putIfAbsent(e.id(), e));
        }
        return new ArrayList<>(out.values());
    }

    // ------------------------------------------------------------------ instalación

    /**
     * Descarga e instala una tarjeta del catálogo.
     *
     * @param keep {@code true} si la pide el usuario (se conserva); {@code false} si la
     *             descarga UFBR para reconocer una tarjeta (se borra al usar otra)
     */
    public BoardStore.Installed install(String id, boolean keep) throws IOException {
        LitexCatalog c = catalogOrDownload();
        LitexCatalog.Entry e = c.find(id).orElseThrow(() -> new IOException("'" + id + "' no está en el catálogo de "
                + LitexCatalog.REPOSITORY));
        if (!e.installable()) {
            throw new IOException("'" + id + "' está en el catálogo pero UFBR no la puede importar todavía");
        }
        byte[] data = net.get(e.url(c.commit()), null);
        return store.installLitex(c, e, data, keep);
    }

    // ------------------------------------------------------------------ limpieza

    /**
     * Tarjetas recordadas para algún adaptador. Se protegen de la limpieza: si la
     * tarjeta conectada se borrara al usar otra, habría que descargarla de nuevo cada
     * vez que se vuelve a conectar, y entretanto no se podría programar sin red.
     */
    public Set<String> remembered() {
        return remembered.get();
    }

    /** Si la limpieza respeta esta tarjeta: el usuario la mantiene o está recordada. */
    public boolean protectedFromCleanup(String id) {
        return store.get(id).map(BoardStore.Installed::keep).orElse(false) || remembered().contains(id);
    }

    /**
     * Marca una tarjeta como la que se está usando y desinstala las demás que
     * no se mantienen ni están recordadas para un adaptador.
     *
     * @return las tarjetas desinstaladas
     */
    public List<String> use(String id) throws IOException {
        store.touch(id);
        Set<String> except = new HashSet<>(remembered());
        except.add(id);
        return store.prune(except);
    }

    /** Desinstala ya las que no se mantienen ni están recordadas ({@code boards prune}). */
    public List<String> prune() throws IOException {
        return store.prune(remembered());
    }
}
