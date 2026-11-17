package com.vhdllearn.ufbr.store;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.ApioBoards;
import com.vhdllearn.ufbr.hw.BoardRecognizer;
import com.vhdllearn.ufbr.hw.UsbEvidence;
import com.vhdllearn.ufbr.hw.Verdict;
import com.vhdllearn.ufbr.model.Board;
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
    /** {@code boards.jsonc} de una instalación de apio, o {@code null}. */
    private final Path apioLocal;
    private final Path apioCache;
    private ApioBoards apio;

    private BoardService(Path dataDir, Fetcher net, Supplier<Set<String>> remembered, Path apioLocal) {
        this.store = BoardStore.at(dataDir);
        this.catalogFile = dataDir.resolve("catalog").resolve("litex-boards.json");
        this.apioCache = dataDir.resolve("catalog").resolve("apio-boards.jsonc");
        this.net = net;
        this.remembered = remembered;
        this.apioLocal = apioLocal;
    }

    /** Sin tarjetas recordadas ni apio instalado (pruebas). */
    public static BoardService at(Path dataDir, Fetcher net) {
        return at(dataDir, net, Set::of);
    }

    public static BoardService at(Path dataDir, Fetcher net, Supplier<Set<String>> remembered) {
        return new BoardService(dataDir, net, remembered, null);
    }

    public static BoardService standard() {
        return new BoardService(dataDir(), Fetcher.http(), () -> KnownProbes.standard().boards(), apioInstalled());
    }

    public static BoardService standardOffline() {
        return new BoardService(dataDir(), Fetcher.offline(), () -> KnownProbes.standard().boards(), apioInstalled());
    }

    /**
     * {@code boards.jsonc} del paquete «definitions» de apio, si apio está instalado:
     * {@code $APIO_HOME/packages/definitions} o {@code ~/.apio/packages/definitions}.
     */
    static Path apioInstalled() {
        return com.vhdllearn.ufbr.tools.ToolLocator.apioHome().resolve("packages").resolve("definitions")
                .resolve("boards.jsonc");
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

    // ------------------------------------------------------------------ tabla USB

    /**
     * La tabla USB → tarjeta de apio, para el segundo paso del reconocimiento. Por
     * orden: la del apio instalado (es la que usa apio, aunque sea de otra versión),
     * la guardada en {@code catalog/apio-boards.jsonc}, o la descarga del commit
     * comprobado ({@value ApioBoards#COMMIT}), que solo se acepta si su SHA-256 es
     * el esperado. Es un archivo de ≈40 KB.
     *
     * @return vacío si no hay ninguna y no se puede descargar
     */
    public synchronized Optional<ApioBoards> usbTable() {
        if (apio != null) {
            return Optional.of(apio);
        }
        for (Path p : new Path[]{apioLocal, apioCache}) {
            if (p != null && java.nio.file.Files.isRegularFile(p)) {
                try {
                    apio = ApioBoards.parse(java.nio.file.Files.readAllBytes(p), p.toString());
                    return Optional.of(apio);
                } catch (IOException ex) {
                    // dañado: se prueba con el siguiente
                }
            }
        }
        try {
            byte[] data = net.get(ApioBoards.url(), null);
            ApioBoards t = ApioBoards.parse(data, ApioBoards.url().toString());
            if (!t.verified()) {
                return Optional.empty();           // no es el archivo comprobado: no se usa
            }
            java.nio.file.Files.createDirectories(apioCache.getParent());
            Path tmp = apioCache.resolveSibling(apioCache.getFileName() + ".tmp");
            java.nio.file.Files.write(tmp, data);
            java.nio.file.Files.move(tmp, apioCache, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            apio = t;
            return Optional.of(t);
        } catch (IOException ex) {
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------ reconocimiento en dos pasos

    /**
     * Segundo paso: junta las candidatas por chip (instaladas y del catálogo), pesa
     * lo que dice el USB de cada una y gradúa la respuesta.
     *
     * @param usb lo que se sabe del adaptador, o {@code null} si no hay datos USB
     */
    public static Verdict verdict(BoardRecognizer.Recognition rec, List<LitexCatalog.Entry> remote, UsbEvidence usb) {
        return verdict(rec, remote, usb, true);
    }

    /** @param complete si {@code remote} sale de buscar en el catálogo (si no, solo se miró en las instaladas) */
    public static Verdict verdict(BoardRecognizer.Recognition rec, List<LitexCatalog.Entry> remote, UsbEvidence usb,
                                  boolean complete) {
        Map<String, Verdict.Option> opts = new LinkedHashMap<>();
        for (BoardRecognizer.Candidate c : rec.candidates()) {
            String part = c.board().fpga().part().value();
            opts.putIfAbsent(c.board().id(), new Verdict.Option(c.board().id(), c.name(), part, true,
                    evidence(usb, c.board().id(), part)));
        }
        for (LitexCatalog.Entry e : remote) {
            opts.putIfAbsent(e.id(), new Verdict.Option(e.id(), e.name(), e.part(), false, evidence(usb, e.id(), e.part())));
        }
        List<String> chips = rec.chain().stream().filter(ChainDevice::isFpga).map(ChainDevice::model).toList();
        return Verdict.grade(chips, new ArrayList<>(opts.values()), false, complete);
    }

    /**
     * Reconocimiento solo por USB, para cuando JTAG no da chip (las iCE40 se
     * programan por SPI y no tienen IDCODE): tarjetas de la tabla de apio cuyo
     * VID:PID y cadena de producto coinciden, buscadas en la base y en el catálogo.
     * El catálogo se descarga si hace falta y hay red.
     */
    public Verdict usbOnly(UsbEvidence usb) {
        List<ApioBoards.Entry> hits = usb == null || usb.apio() == null ? List.of()
                : usb.apio().byProduct(usb.device());
        Map<String, Verdict.Option> opts = new LinkedHashMap<>();
        boolean complete = true;
        if (!hits.isEmpty()) {
            for (BoardRepository.Entry re : repository().all()) {
                Optional<Board> b = re.result().ok() ? re.result().board() : Optional.empty();
                if (b.isEmpty()) {
                    continue;
                }
                String part = b.get().fpga().part().value();
                if (hits.stream().anyMatch(h -> UsbEvidence.linked(b.get().id(), part, h.id(), h.fpgaId()))) {
                    String name = b.get().board().name().value();
                    opts.putIfAbsent(b.get().id(), new Verdict.Option(b.get().id(), name == null ? b.get().id() : name,
                            part, true, usb.about(b.get().id(), part)));
                }
            }
            try {
                for (LitexCatalog.Entry e : catalogOrDownload().boards()) {
                    if (e.installable() && hits.stream().anyMatch(h -> UsbEvidence.linked(e.id(), e.part(), h.id(),
                            h.fpgaId()))) {
                        opts.putIfAbsent(e.id(), new Verdict.Option(e.id(), e.name(), e.part(), false,
                                usb.about(e.id(), e.part())));
                    }
                }
            } catch (IOException ex) {
                complete = false;                       // sin catálogo: solo las instaladas
            }
        }
        return Verdict.grade(List.of(), new ArrayList<>(opts.values()), true, complete);
    }

    private static UsbEvidence.Evidence evidence(UsbEvidence usb, String id, String part) {
        return usb == null ? UsbEvidence.Evidence.NONE : usb.about(id, part);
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
