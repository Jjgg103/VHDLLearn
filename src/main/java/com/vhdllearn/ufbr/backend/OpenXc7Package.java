package com.vhdllearn.ufbr.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vhdllearn.ufbr.tools.ToolLocator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;

/**
 * Una instalación del paquete openXC7 de apio: {@code bin/} con nextpnr-xilinx
 * y Project X-Ray, {@code chipdb/} con las bases de cada chip y el índice
 * {@code XILINX-PARTS-INDEX.json}, que dice para cada part en qué directorio de
 * Project X-Ray está, qué chipdb necesita y si esta versión la trae.
 *
 * <p>Se busca en {@code -Dopenxc7.home}, {@code OPENXC7_HOME}, junto al
 * nextpnr-xilinx encontrado ({@code bin/..}) y en {@code ~/.apio/packages/openxc7}.
 */
public final class OpenXc7Package {

    static final String INDEX = "XILINX-PARTS-INDEX.json";
    static final String PRJXRAY_DB = "share/nextpnr/external/prjxray-db";

    /**
     * Un part del índice.
     *
     * @param family       directorio de Project X-Ray ({@code zynq7}, {@code artix7}...)
     * @param chipdb       nombre del archivo de la chipdb ({@code xc7z020clg400.bin})
     * @param generated    si esta versión del paquete publica la chipdb
     * @param chipdbSha256 huella de la chipdb descomprimida
     * @param asset        archivo de la release que la contiene
     */
    public record Part(String name, String family, String chipdb, boolean generated, String chipdbSha256,
                       String asset) {
    }

    private final Path root;
    private final JsonNode index;

    private OpenXc7Package(Path root, JsonNode index) {
        this.root = root;
        this.index = index;
    }

    /** Lee el paquete de {@code root}; vacío si no tiene índice o no se puede leer. */
    public static Optional<OpenXc7Package> at(Path root) {
        Path idx = root.resolve(INDEX);
        if (!Files.isRegularFile(idx)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new OpenXc7Package(root, new ObjectMapper().readTree(idx.toFile())));
        } catch (IOException ex) {
            return Optional.empty();
        }
    }

    /** Busca el paquete instalado. */
    public static Optional<OpenXc7Package> locate(Function<String, Optional<Path>> tools) {
        for (String explicit : new String[]{System.getProperty("openxc7.home"), System.getenv("OPENXC7_HOME")}) {
            if (explicit != null && !explicit.isBlank()) {
                return at(Path.of(explicit));
            }
        }
        Optional<Path> pnr = tools.apply("nextpnr-xilinx");
        if (pnr.isPresent()) {
            Path bin = pnr.get().toAbsolutePath().getParent();
            Optional<OpenXc7Package> p = bin == null || bin.getParent() == null ? Optional.empty() : at(bin.getParent());
            if (p.isPresent()) {
                return p;
            }
        }
        return at(ToolLocator.apioHome().resolve("packages/openxc7"));
    }

    public Path root() {
        return root;
    }

    /** Versión del paquete ({@code release-tag}). */
    public String release() {
        return index.path("release-tag").asText("?");
    }

    /** Repositorio de GitHub que publica el paquete y sus chipdb. */
    public String repository() {
        Path info = root.resolve("BUILD-INFO.json");
        try {
            String repo = new ObjectMapper().readTree(info.toFile()).path("build-repo").asText("");
            return repo.isEmpty() ? "fpgawars/tools-openxc7" : repo;
        } catch (IOException ex) {
            return "fpgawars/tools-openxc7";
        }
    }

    /** El part, si el índice lo conoce ({@code xc7z020clg400-1}). */
    public Optional<Part> part(String name) {
        JsonNode p = index.path("parts").path(name);
        if (p.isMissingNode() || !p.isObject()) {
            return Optional.empty();
        }
        return Optional.of(new Part(name, p.path("family").asText(), p.path("chipdb").asText(null),
                p.path("generated").asBoolean(false), p.path("chipdb-sha256").asText(null),
                p.path("asset").asText(null)));
    }

    public Path chipdb(Part p) {
        return root.resolve("chipdb").resolve(p.chipdb());
    }

    /** Raíz de la base de Project X-Ray de la familia ({@code --db-root} de fasm2frames). */
    public Path prjxrayDb(Part p) {
        return root.resolve(PRJXRAY_DB).resolve(p.family());
    }

    /** URL de la release donde está la chipdb de {@code p}. */
    public String assetUrl(Part p) {
        return "https://github.com/" + repository() + "/releases/download/" + release() + "/" + p.asset();
    }
}
