package com.vhdllearn.ufbr.board;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystemAlreadyExistsException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Base de tarjetas: un directorio con un {@code <id>.yaml} por tarjeta y las
 * fuentes citadas bajo {@code sources/}.
 *
 * <p>Por defecto se usa la base incluida en el jar más las tarjetas instaladas
 * (descargadas de internet, ver {@code BoardService}). Se puede apuntar a otra con
 * {@code -Dufbr.boards=DIR}, la variable de entorno {@code UFBR_BOARDS} o la
 * opción {@code --boards-dir} del CLI.
 */
public final class BoardRepository {

    /** Tarjeta encontrada en la base, con el resultado de cargarla. */
    public record Entry(String id, String origin, BoardLoader.Result result) {
    }

    private static final String BUNDLED = "ufbr/boards";

    /** Un directorio de la base. */
    private record Layer(Path root, String label) {
    }

    /** Directorios en orden de prioridad: si un id está en varios, gana el primero. */
    private final List<Layer> layers;

    private BoardRepository(Path root, String label) {
        this.layers = List.of(new Layer(root, label));
    }

    private BoardRepository(List<Layer> layers) {
        this.layers = List.copyOf(layers);
    }

    /** Varias bases como una sola (p. ej. la incluida y las tarjetas instaladas). */
    public static BoardRepository layered(BoardRepository... repos) {
        List<Layer> all = new ArrayList<>();
        for (BoardRepository r : repos) {
            all.addAll(r.layers);
        }
        return new BoardRepository(all);
    }

    public static BoardRepository fromDirectory(Path dir) {
        return new BoardRepository(dir, dir.toString());
    }

    /**
     * Base indicada por configuración; si no hay, la incluida en el jar más las
     * tarjetas instaladas en el directorio de datos del usuario.
     */
    public static BoardRepository standard() {
        for (String explicit : new String[]{System.getProperty("ufbr.boards"), System.getenv("UFBR_BOARDS")}) {
            if (explicit != null && !explicit.isBlank()) {
                return fromDirectory(Path.of(explicit));
            }
        }
        return layered(bundled(), fromDirectory(com.vhdllearn.ufbr.store.BoardService.dataDir().resolve("boards")));
    }

    public static BoardRepository bundled() {
        URL url = BoardRepository.class.getClassLoader().getResource(BUNDLED);
        if (url == null) {
            throw new IllegalStateException("La base de tarjetas no está en el classpath (" + BUNDLED + ")");
        }
        try {
            URI uri = url.toURI();
            if ("jar".equals(uri.getScheme())) {
                FileSystem fs;
                try {
                    fs = FileSystems.newFileSystem(uri, Map.of());
                } catch (FileSystemAlreadyExistsException ex) {
                    fs = FileSystems.getFileSystem(uri);
                }
                return new BoardRepository(fs.getPath("/" + BUNDLED), "(incluida en el jar)");
            }
            return new BoardRepository(Path.of(uri), "(incluida en el jar)");
        } catch (URISyntaxException | IOException ex) {
            throw new IllegalStateException("No se pudo abrir la base de tarjetas incluida", ex);
        }
    }

    public String label() {
        return layers.stream().map(Layer::label).collect(Collectors.joining(" + "));
    }

    /** Directorio principal (el primero). */
    public Path root() {
        return layers.getFirst().root();
    }

    /** Si la tarjeta está en el directorio {@code dir} (p. ej. el de las instaladas). */
    public boolean isIn(String id, Path dir) {
        return layerOf(id).map(l -> l.root().normalize().equals(dir.normalize())).orElse(false);
    }

    /** Identificadores disponibles (nombres de los {@code .yaml}), ordenados y sin repetir. */
    public List<String> ids() {
        Set<String> out = new TreeSet<>();
        for (Layer l : layers) {
            out.addAll(ids(l.root()));
        }
        return List.copyOf(out);
    }

    private static List<String> ids(Path root) {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(root)) {
            return s.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".yaml"))
                    .map(n -> n.substring(0, n.length() - ".yaml".length()))
                    .sorted()
                    .toList();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private Optional<Layer> layerOf(String id) {
        if (!id.matches("[a-z][a-z0-9_-]*")) {
            return Optional.empty();
        }
        return layers.stream().filter(l -> Files.isRegularFile(l.root().resolve(id + ".yaml"))).findFirst();
    }

    public Optional<Entry> find(String id) {
        return layerOf(id).map(l -> load(l, l.root().resolve(id + ".yaml"), id));
    }

    public List<Entry> all() {
        return ids().stream().map(this::find).flatMap(Optional::stream).toList();
    }

    /** Carga un YAML cualquiera usando las fuentes de esta base para comprobar las citas. */
    public Entry load(Path yamlFile, String id) {
        Path abs = yamlFile.toAbsolutePath().normalize();
        Layer l = layers.stream()
                .filter(x -> x.root().getFileSystem() == abs.getFileSystem()
                        && abs.startsWith(x.root().toAbsolutePath().normalize()))
                .findFirst().orElse(layers.getFirst());
        return load(l, yamlFile, id);
    }

    private Entry load(Layer layer, Path yamlFile, String id) {
        String origin = "boards/" + yamlFile.getFileName();
        try {
            String yaml = Files.readString(yamlFile, StandardCharsets.UTF_8);
            BoardLoader.Result r = BoardLoader.parse(yaml, origin, rel -> readSource(layer.root(), rel));
            r.board().ifPresent(b -> {
                if (!b.id().equals(id)) {
                    r.problems().add(Problem.error(origin, "el id '" + b.id() + "' no coincide con el nombre del archivo"));
                }
            });
            return new Entry(id, origin, r);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** Lee un archivo de fuentes relativo a la raíz principal de la base, sin salir de ella. */
    public Optional<byte[]> readSource(String relative) {
        return readSource(root(), relative);
    }

    private static Optional<byte[]> readSource(Path root, String relative) {
        Path p = root.resolve(relative).normalize();
        if (!p.startsWith(root.normalize()) || !Files.isRegularFile(p)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(p));
        } catch (IOException ex) {
            return Optional.empty();
        }
    }
}
