package com.vhdllearn.util;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Localiza programas externos (GHDL, yosys, nextpnr, openFPGALoader, Vivado...).
 *
 * <p>Orden de búsqueda: propiedad del sistema ({@code -D<nombre>.path=...}),
 * variable de entorno (p. ej. {@code GHDL}) y, por último, el {@code PATH}.
 */
public final class Executables {

    private Executables() {
    }

    /**
     * Busca {@code name} usando la propiedad {@code <name>.path} y la variable
     * de entorno {@code <NAME>} (en mayúsculas, guiones como guion bajo).
     */
    public static Optional<Path> find(String name) {
        String envVar = name.toUpperCase(Locale.ROOT).replace('-', '_');
        return find(name, System.getProperty(name + ".path"), System.getenv(envVar), System.getenv("PATH"));
    }

    /** Variante sin estado global, para pruebas: los argumentos pueden ser {@code null}. */
    public static Optional<Path> find(String name, String sysPropValue, String envValue, String pathValue) {
        for (String explicit : new String[]{sysPropValue, envValue}) {
            if (explicit != null && !explicit.isBlank() && Files.isExecutable(Path.of(explicit))) {
                return Optional.of(Path.of(explicit));
            }
        }
        if (pathValue == null) {
            return Optional.empty();
        }
        List<String> candidates = isWindows() ? List.of(name + ".exe", name + ".bat", name) : List.of(name);
        for (String dir : pathValue.split(File.pathSeparator)) {
            if (dir.isEmpty()) {
                continue;
            }
            for (String file : candidates) {
                Path p = Path.of(dir, file);
                if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                    return Optional.of(p);
                }
            }
        }
        return Optional.empty();
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
