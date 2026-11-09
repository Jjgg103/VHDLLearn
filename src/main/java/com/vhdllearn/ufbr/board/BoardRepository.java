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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Base de tarjetas: un directorio con un {@code <id>.yaml} por tarjeta y las
 * fuentes citadas bajo {@code sources/}.
 *
 * <p>Por defecto se usa la base incluida en el jar. Se puede apuntar a otra con
 * {@code -Dufbr.boards=DIR}, la variable de entorno {@code UFBR_BOARDS} o la
 * opción {@code --boards-dir} del CLI.
 */
public final class BoardRepository {

    /** Tarjeta encontrada en la base, con el resultado de cargarla. */
    public record Entry(String id, String origin, BoardLoader.Result result) {
    }

    private static final String BUNDLED = "ufbr/boards";

    private final Path root;
    private final String label;

    private BoardRepository(Path root, String label) {
        this.root = root;
        this.label = label;
    }

    public static BoardRepository fromDirectory(Path dir) {
        return new BoardRepository(dir, dir.toString());
    }

    /** Base indicada por configuración, o la incluida en el jar. */
    public static BoardRepository standard() {
        for (String explicit : new String[]{System.getProperty("ufbr.boards"), System.getenv("UFBR_BOARDS")}) {
            if (explicit != null && !explicit.isBlank()) {
                return fromDirectory(Path.of(explicit));
            }
        }
        return bundled();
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
        return label;
    }

    public Path root() {
        return root;
    }

    /** Identificadores disponibles (nombres de los {@code .yaml}), ordenados. */
    public List<String> ids() {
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

    public Optional<Entry> find(String id) {
        if (!id.matches("[a-z][a-z0-9_-]*")) {
            return Optional.empty();
        }
        Path f = root.resolve(id + ".yaml");
        if (!Files.isRegularFile(f)) {
            return Optional.empty();
        }
        return Optional.of(load(f, id));
    }

    public List<Entry> all() {
        return ids().stream().map(id -> load(root.resolve(id + ".yaml"), id)).toList();
    }

    /** Carga un YAML cualquiera usando las fuentes de esta base para comprobar las citas. */
    public Entry load(Path yamlFile, String id) {
        String origin = "boards/" + yamlFile.getFileName();
        try {
            String yaml = Files.readString(yamlFile, StandardCharsets.UTF_8);
            BoardLoader.Result r = BoardLoader.parse(yaml, origin, this::readSource);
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

    /** Lee un archivo de fuentes relativo a la raíz de la base, sin salir de ella. */
    public Optional<byte[]> readSource(String relative) {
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
