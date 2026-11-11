package com.vhdllearn.ufbr.store;

import com.fasterxml.jackson.core.type.TypeReference;
import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.SourceCitations;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Tarjetas descargadas al disco del usuario.
 *
 * <p>Estructura (por defecto en {@code ~/.local/share/ufbr/}):
 * <pre>
 *   boards/&lt;id&gt;.yaml                  la tarjeta, igual que en la base incluida
 *   boards/sources/&lt;id&gt;/&lt;archivo&gt;      la fuente citada (con su SHA-256)
 *   installed.json                      de dónde salió cada una, cuándo se usó y si se mantiene
 * </pre>
 *
 * <p>Regla: lo que el usuario instala a mano o marca como «mantener» se queda;
 * lo que UFBR descarga solo para reconocer una tarjeta se borra cuando se usa
 * otra ({@link #prune}).
 */
public final class BoardStore {

    /**
     * @param origin    {@code litex-boards}
     * @param file      archivo de origen ({@code tul_pynq_z2.py})
     * @param variant   variante, o {@code null}
     * @param commit    commit del que se descargó
     * @param installed fecha de instalación (AAAA-MM-DD)
     * @param lastUsed  última vez que se usó, o {@code null}
     * @param keep      si el usuario pidió conservarla
     */
    public record Installed(String id, String origin, String file, String variant, String commit, String installed,
                            String lastUsed, boolean keep) {

        Installed withKeep(boolean k) {
            return new Installed(id, origin, file, variant, commit, installed, lastUsed, k);
        }

        Installed used(String day) {
            return new Installed(id, origin, file, variant, commit, installed, day, keep);
        }
    }

    private final Path root;
    private final Map<String, Installed> meta = new TreeMap<>();

    private BoardStore(Path root) {
        this.root = root;
        Path f = metaFile();
        if (Files.isRegularFile(f)) {
            try {
                meta.putAll(LitexCatalog.JSON.readValue(f.toFile(), new TypeReference<Map<String, Installed>>() { }));
            } catch (IOException ex) {
                // dañado: se reconstruye con lo que haya en boards/
            }
        }
        // tarjetas en disco sin metadatos (p. ej. si se borró installed.json): se adoptan sin "mantener"
        for (String id : repository().ids()) {
            meta.computeIfAbsent(id, k -> new Installed(k, "desconocido", null, null, null, null, null, false));
        }
        meta.keySet().removeIf(id -> !Files.isRegularFile(boardsDir().resolve(id + ".yaml")));
    }

    public static BoardStore at(Path root) {
        return new BoardStore(root);
    }

    public Path root() {
        return root;
    }

    public Path boardsDir() {
        return root.resolve("boards");
    }

    private Path metaFile() {
        return root.resolve("installed.json");
    }

    /** Las tarjetas instaladas como base de tarjetas. */
    public BoardRepository repository() {
        return BoardRepository.fromDirectory(boardsDir());
    }

    public List<Installed> list() {
        return List.copyOf(meta.values());
    }

    public Optional<Installed> get(String id) {
        return Optional.ofNullable(meta.get(id));
    }

    public boolean isInstalled(String id) {
        return meta.containsKey(id);
    }

    /**
     * Instala una tarjeta del catálogo a partir del archivo descargado. Comprueba
     * la huella con la del catálogo y valida la tarjeta (esquema, reglas y citas)
     * antes de escribir nada.
     */
    public Installed installLitex(LitexCatalog catalog, LitexCatalog.Entry e, byte[] data, boolean keep)
            throws IOException {
        String sha = SourceCitations.sha256(data);
        if (!sha.equalsIgnoreCase(e.sha256())) {
            throw new IOException("la huella de " + e.file() + " no coincide con la del catálogo (" + sha
                    + " ≠ " + e.sha256() + "); no se instala");
        }
        String text = new String(data, StandardCharsets.UTF_8);
        LitexCatalog.Prepared p = LitexCatalog.prepare(text, e.file(), e.id(), e.variant(), catalog.commit());
        if (!p.ok()) {
            throw new IOException("la tarjeta " + e.id() + " no pasa las comprobaciones:\n  "
                    + String.join("\n  ", p.errors()));
        }
        Path src = boardsDir().resolve(p.citeAs());
        Files.createDirectories(src.getParent());
        writeAtomically(src, data);
        writeAtomically(boardsDir().resolve(e.id() + ".yaml"), p.yaml().getBytes(StandardCharsets.UTF_8));
        // comprobación final, ya desde el disco
        var loaded = repository().find(e.id());
        if (loaded.isEmpty() || !loaded.get().result().ok()) {
            deleteFiles(e.id());
            throw new IOException("la tarjeta " + e.id() + " instalada no se pudo volver a cargar");
        }
        Installed prev = meta.get(e.id());
        Installed inst = new Installed(e.id(), "litex-boards", e.file(), e.variant(), catalog.commit(),
                LocalDate.now().toString(), prev != null ? prev.lastUsed() : null, keep || prev != null && prev.keep());
        meta.put(e.id(), inst);
        save();
        return inst;
    }

    public boolean remove(String id) throws IOException {
        if (!meta.containsKey(id)) {
            return false;
        }
        deleteFiles(id);
        meta.remove(id);
        save();
        return true;
    }

    public void setKeep(String id, boolean keep) throws IOException {
        Installed i = meta.get(id);
        if (i == null) {
            throw new IOException("la tarjeta '" + id + "' no está instalada");
        }
        meta.put(id, i.withKeep(keep));
        save();
    }

    /** Apunta que se acaba de usar. */
    public void touch(String id) throws IOException {
        Installed i = meta.get(id);
        if (i != null) {
            meta.put(id, i.used(LocalDate.now().toString()));
            save();
        }
    }

    /**
     * Desinstala las tarjetas que no se mantienen, salvo las indicadas.
     *
     * @return los identificadores desinstalados
     */
    public List<String> prune(Collection<String> except) throws IOException {
        List<String> removed = new ArrayList<>();
        for (Installed i : List.copyOf(meta.values())) {
            if (!i.keep() && !except.contains(i.id())) {
                deleteFiles(i.id());
                meta.remove(i.id());
                removed.add(i.id());
            }
        }
        if (!removed.isEmpty()) {
            save();
        }
        return removed;
    }

    /** Espacio ocupado por las tarjetas instaladas, en bytes. */
    public long diskBytes() {
        if (!Files.isDirectory(boardsDir())) {
            return 0;
        }
        try (Stream<Path> s = Files.walk(boardsDir())) {
            return s.filter(Files::isRegularFile).mapToLong(p -> p.toFile().length()).sum();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void deleteFiles(String id) throws IOException {
        if (!id.matches("[a-z][a-z0-9_-]*")) {
            throw new IOException("identificador no válido: " + id);
        }
        Files.deleteIfExists(boardsDir().resolve(id + ".yaml"));
        Path src = boardsDir().resolve("sources").resolve(id);
        if (Files.isDirectory(src)) {
            try (Stream<Path> s = Files.walk(src)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
    }

    private void save() throws IOException {
        Files.createDirectories(root);
        writeAtomically(metaFile(), LitexCatalog.JSON.writeValueAsBytes(meta));
    }

    private static void writeAtomically(Path file, byte[] data) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(tmp, data);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
