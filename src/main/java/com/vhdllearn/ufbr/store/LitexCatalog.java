package com.vhdllearn.ufbr.store;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.vhdllearn.ufbr.board.BoardLoader;
import com.vhdllearn.ufbr.board.BoardYaml;
import com.vhdllearn.ufbr.board.SourceCitations;
import com.vhdllearn.ufbr.importer.Importer;
import com.vhdllearn.ufbr.litex.LitexImporter;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Índice de las tarjetas de LiteX-boards: qué tarjetas hay, qué FPGA lleva
 * cada una y la huella SHA-256 de su archivo.
 *
 * <p>Se construye descargando una sola vez el repositorio comprimido (≈1,3 MB)
 * en un commit concreto, importando cada plataforma en memoria y guardando
 * solo el índice (unas decenas de KB). Las tarjetas se descargan después una a
 * una, del mismo commit, y se comprueba que su huella coincide con la del índice.
 *
 * @param commit  commit de LiteX-boards del que sale el índice
 * @param fetched fecha de la descarga (AAAA-MM-DD)
 */
public record LitexCatalog(int format, String repository, String commit, String fetched, List<Entry> boards) {

    public static final int FORMAT = 1;
    public static final String REPOSITORY = "litex-hub/litex-boards";
    private static final String PLATFORMS = "litex_boards/platforms/";

    static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /**
     * Una tarjeta del catálogo. Una plataforma con variantes de chip (Arty A7-35
     * y A7-100) da una entrada por variante.
     *
     * @param id          identificador en UFBR ({@code digilent-arty-a7-35})
     * @param file        archivo en {@code litex_boards/platforms/}
     * @param variant     valor del parámetro de variante, o {@code null}
     * @param device      dispositivo, para compararlo con el que lee JTAG
     * @param pins        pines importados
     * @param trusted     pines con datos confiables
     * @param installable si la tarjeta importada pasa todas las comprobaciones
     */
    public record Entry(String id, String file, String variant, String sha256, String name, String vendor,
                        String device, String part, int pins, int trusted, int leds, int buttons, int switches,
                        boolean installable) {

        /** URL del archivo en el commit del catálogo. */
        public URI url(String commit) {
            return URI.create("https://raw.githubusercontent.com/" + REPOSITORY + "/" + commit + "/" + PLATFORMS + file);
        }

        /** Si la FPGA de esta tarjeta es el modelo que dio JTAG ({@code xc7a35} → {@code xc7a35t}). */
        public boolean matchesModel(String model) {
            return device != null && model != null && !model.isBlank()
                    && device.toLowerCase(Locale.ROOT).startsWith(model.toLowerCase(Locale.ROOT));
        }

        public String summary() {
            List<String> parts = new ArrayList<>();
            if (leds > 0) {
                parts.add(leds + " LED");
            }
            if (buttons > 0) {
                parts.add(buttons + (buttons == 1 ? " botón" : " botones"));
            }
            if (switches > 0) {
                parts.add(switches + " interruptor" + (switches == 1 ? "" : "es"));
            }
            return String.join(", ", parts);
        }
    }

    // ------------------------------------------------------------------ red

    static URI latestCommitUri() {
        return URI.create("https://api.github.com/repos/" + REPOSITORY + "/commits/master");
    }

    static URI zipUri(String commit) {
        return URI.create("https://codeload.github.com/" + REPOSITORY + "/zip/" + commit);
    }

    static URI masterZipUri() {
        return URI.create("https://codeload.github.com/" + REPOSITORY + "/zip/refs/heads/master");
    }

    /**
     * Descarga LiteX-boards (rama master) y construye el índice. Basta una
     * petición: GitHub guarda el commit en el comentario del zip. Si no
     * estuviera, se pregunta a la API.
     */
    public static LitexCatalog download(Fetcher net) throws IOException {
        byte[] zip = net.get(masterZipUri(), null);
        String commit = zipComment(zip);
        if (commit == null || !commit.matches("[0-9a-f]{40}")) {
            commit = new String(net.get(latestCommitUri(), "application/vnd.github.sha"), StandardCharsets.US_ASCII)
                    .strip();
            if (!commit.matches("[0-9a-f]{40}")) {
                throw new IOException("no se pudo saber el commit de " + REPOSITORY);
            }
            zip = net.get(zipUri(commit), null);
        }
        return fromZip(zip, commit, LocalDate.now());
    }

    /** Comentario del zip (registro final del directorio central), o {@code null}. */
    static String zipComment(byte[] zip) {
        for (int i = zip.length - 22; i >= Math.max(0, zip.length - 22 - 65535); i--) {
            if (zip[i] == 0x50 && zip[i + 1] == 0x4b && zip[i + 2] == 0x05 && zip[i + 3] == 0x06) {
                int len = (zip[i + 20] & 0xff) | (zip[i + 21] & 0xff) << 8;
                if (i + 22 + len > zip.length) {
                    return null;
                }
                return new String(zip, i + 22, len, StandardCharsets.US_ASCII).strip();
            }
        }
        return null;
    }

    /** Construye el índice a partir del zip de un commit. */
    public static LitexCatalog fromZip(byte[] zip, String commit, LocalDate date) throws IOException {
        List<Entry> out = new ArrayList<>();
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry ze;
            while ((ze = zin.getNextEntry()) != null) {
                String n = ze.getName();
                int at = n.indexOf(PLATFORMS);
                if (ze.isDirectory() || at < 0 || !n.endsWith(".py")) {
                    continue;
                }
                String file = n.substring(at + PLATFORMS.length());
                if (file.contains("/") || file.startsWith("_")) {
                    continue;
                }
                out.addAll(entriesFor(file, zin.readAllBytes(), commit));
            }
        }
        if (out.isEmpty()) {
            throw new IOException("el archivo descargado no contiene plataformas de LiteX-boards");
        }
        // ids únicos aunque dos plataformas den el mismo
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < out.size(); i++) {
            Entry e = out.get(i);
            String id = e.id();
            for (int k = 2; !seen.add(id); k++) {
                id = e.id() + "-" + k;
            }
            if (!id.equals(e.id())) {
                out.set(i, withId(e, id));
            }
        }
        out.sort(Comparator.comparing(Entry::id));
        return new LitexCatalog(FORMAT, REPOSITORY, commit, date.toString(), List.copyOf(out));
    }

    /** La misma entrada con otro id (las citas dependen del id, pero se rehacen al instalar). */
    private static Entry withId(Entry e, String id) {
        return new Entry(id, e.file(), e.variant(), e.sha256(), e.name(), e.vendor(), e.device(), e.part(), e.pins(),
                e.trusted(), e.leds(), e.buttons(), e.switches(), e.installable());
    }

    /** Entradas (una por variante) de una plataforma. */
    static List<Entry> entriesFor(String file, byte[] data, String commit) {
        String text = new String(data, StandardCharsets.UTF_8);
        Optional<LitexImporter.Summary> sum = LitexImporter.summarize(text);
        if (sum.isEmpty()) {
            return List.of();
        }
        String base = boardId(file);
        List<String> variants = sum.get().variants().isEmpty() ? Arrays.asList((String) null) : sum.get().variants();
        List<Entry> out = new ArrayList<>();
        for (String v : variants) {
            String id = v == null ? base : variantId(base, v);
            Prepared p = prepare(text, file, id, v, commit);
            Board b = p.board();
            out.add(new Entry(id, file, v, SourceCitations.sha256(data), b.board().name().value(),
                    b.fpga().vendor().value(), b.fpga().device().value(), b.fpga().part().value(),
                    (int) b.allPins().count(), (int) b.allPins().filter(PinSpec::trusted).count(),
                    width(b, ResourceKind.LED), width(b, ResourceKind.BUTTON), width(b, ResourceKind.SWITCH),
                    p.ok()));
        }
        return out;
    }

    /** Tarjeta importada, su YAML y si pasa la validación completa (esquema, reglas y citas). */
    record Prepared(Board board, String yaml, String citeAs, boolean ok, List<String> errors) {
    }

    static Prepared prepare(String text, String file, String id, String variant, String commit) {
        String citeAs = "sources/" + id + "/" + file;
        String url = "https://github.com/" + REPOSITORY + "/blob/" + commit + "/" + PLATFORMS + file;
        Importer.Result r = new LitexImporter().importSource(text, file, id, citeAs, url, variant);
        String yaml = BoardYaml.write(r.board());
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        BoardLoader.Result loaded = BoardLoader.parse(yaml, id, rel -> rel.equals(citeAs)
                ? Optional.of(bytes) : Optional.empty());
        List<String> errors = new ArrayList<>();
        r.issues().stream().filter(x -> x.isError()).forEach(x -> errors.add(x.toString()));
        loaded.errors().forEach(x -> errors.add(x.toString()));
        boolean ok = errors.isEmpty() && r.board().fpga().device().known();
        return new Prepared(r.board(), yaml, citeAs, ok, errors);
    }

    private static int width(Board b, ResourceKind k) {
        return b.resources().stream().filter(r -> r.kind() == k).mapToInt(Resource::width).sum();
    }

    /**
     * Id de una variante sin repetir palabras: {@code digilent-arty-s7} + {@code s7-25}
     * → {@code digilent-arty-s7-25}, no {@code digilent-arty-s7-s7-25}.
     */
    static String variantId(String base, String variant) {
        String[] b = base.split("-");
        String[] v = slug(variant).replaceFirst("^b-", "").split("-");
        for (int k = Math.min(b.length - 1, v.length); k > 0; k--) {
            boolean overlap = true;
            for (int i = 0; i < k; i++) {
                overlap &= b[b.length - k + i].equals(v[i]);
            }
            if (overlap) {
                String tail = String.join("-", java.util.Arrays.copyOfRange(v, k, v.length));
                return tail.isEmpty() ? base : base + "-" + tail;
            }
        }
        return base + "-" + String.join("-", v);
    }

    /** {@code tul_pynq_z2.py} → {@code tul-pynq-z2}. */
    static String boardId(String file) {
        return slug(file.replaceFirst("\\.py$", ""));
    }

    static String slug(String s) {
        String x = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return x.isEmpty() || !Character.isLetter(x.charAt(0)) ? "b-" + x : x;
    }

    // ------------------------------------------------------------------ consultas

    public Optional<Entry> find(String id) {
        return boards.stream().filter(e -> e.id().equals(id)).findFirst();
    }

    /** Tarjetas instalables con ese modelo de FPGA. */
    public List<Entry> matching(String model) {
        return boards.stream().filter(Entry::installable).filter(e -> e.matchesModel(model)).toList();
    }

    /** Búsqueda por palabras en el id, el part y el nombre (todas deben aparecer). */
    public List<Entry> search(String query) {
        String[] words = query.toLowerCase(Locale.ROOT).trim().split("\\s+");
        return boards.stream().filter(e -> {
            String hay = (e.id() + " " + e.part() + " " + e.name() + " " + e.vendor()).toLowerCase(Locale.ROOT);
            return Arrays.stream(words).allMatch(hay::contains);
        }).toList();
    }

    public long installableCount() {
        return boards.stream().filter(Entry::installable).count();
    }

    public LocalDate fetchedDate() {
        return LocalDate.parse(fetched);
    }

    // ------------------------------------------------------------------ disco

    public static Optional<LitexCatalog> load(Path file) {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            LitexCatalog c = JSON.readValue(file.toFile(), LitexCatalog.class);
            return c.format() == FORMAT && c.boards() != null ? Optional.of(c) : Optional.empty();
        } catch (IOException ex) {
            return Optional.empty();    // dañado: se vuelve a descargar
        }
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        JSON.writeValue(tmp.toFile(), this);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
