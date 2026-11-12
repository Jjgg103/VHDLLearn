package com.vhdllearn.ufbr.hw;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Adaptadores JTAG que el usuario ya reconoció y confirmó, guardados en
 * {@code ~/.config/ufbr/probes.json} (o {@code $XDG_CONFIG_HOME/ufbr}).
 *
 * <p>Es la única forma de que un dispositivo aparezca como «conocido»: un
 * VID:PID solo dice qué chip USB lleva el adaptador (el mismo FT2232 está en
 * muchas tarjetas), así que la relación adaptador → tarjeta la confirma el
 * usuario tras leer la cadena JTAG, y queda asociada al número de serie.
 */
public final class KnownProbes {

    /**
     * @param board  id de la tarjeta en la base
     * @param cable  cable de openFPGALoader con el que se leyó
     * @param idcode IDCODE leído ({@code 0x03727093})
     * @param model  modelo de FPGA leído
     * @param date   fecha de la confirmación (ISO)
     */
    public record Known(String board, String cable, String idcode, String model, String date) {
    }

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private final Path file;
    private final Map<String, Known> entries = new TreeMap<>();

    public KnownProbes(Path file) {
        this.file = file;
        if (Files.isRegularFile(file)) {
            try {
                entries.putAll(JSON.readValue(file.toFile(), new TypeReference<Map<String, Known>>() { }));
            } catch (IOException ex) {
                // archivo dañado: se empieza vacío y se reescribe al recordar el siguiente
            }
        }
    }

    /**
     * El archivo estándar del usuario: {@code <dir>/probes.json}, con {@code <dir>} =
     * {@code -Dufbr.config} (las pruebas lo apuntan a {@code target/}),
     * {@code $XDG_CONFIG_HOME/ufbr} o {@code ~/.config/ufbr}.
     */
    public static KnownProbes standard() {
        String explicit = System.getProperty("ufbr.config");
        if (explicit != null && !explicit.isBlank()) {
            return new KnownProbes(Path.of(explicit).resolve("probes.json"));
        }
        String xdg = System.getenv("XDG_CONFIG_HOME");
        Path base = xdg != null && !xdg.isBlank() ? Path.of(xdg) : Path.of(System.getProperty("user.home"), ".config");
        return new KnownProbes(base.resolve("ufbr").resolve("probes.json"));
    }

    public Path file() {
        return file;
    }

    /** Las tarjetas recordadas para algún adaptador, sin repetir. */
    public java.util.Set<String> boards() {
        return entries.values().stream().map(Known::board).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public Optional<Known> lookup(UsbDevice d) {
        return Optional.ofNullable(entries.get(d.key()));
    }

    public void remember(UsbDevice d, Known k) throws IOException {
        entries.put(d.key(), k);
        save();
    }

    public void forget(UsbDevice d) throws IOException {
        if (entries.remove(d.key()) != null) {
            save();
        }
    }

    private void save() throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        JSON.writeValue(tmp.toFile(), entries);
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
