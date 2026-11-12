package com.vhdllearn.ufbr.tools;

import com.vhdllearn.util.Executables;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Busca las herramientas externas de UFBR.
 *
 * <p>Primero como {@link Executables#find}: propiedad {@code -D<nombre>.path},
 * variable de entorno y {@code PATH}. Si no aparece, en los directorios donde
 * suelen quedar los flujos libres instalados sin tocar el {@code PATH}: los
 * de {@code UFBR_TOOL_DIRS} y los paquetes de apio
 * ({@code ~/.apio/packages/oss-cad-suite/bin} y {@code .../openxc7/bin}) y
 * oss-cad-suite descomprimida en {@code ~/oss-cad-suite} o {@code /opt/oss-cad-suite}.
 * Así {@code ufbr build} funciona sin preparar el entorno a mano y sin tapar
 * el GHDL del sistema que usa la GUI.
 */
public final class ToolLocator {

    private ToolLocator() {
    }

    /** Localizador estándar. */
    public static Function<String, Optional<Path>> standard() {
        List<Path> extra = extraDirs(System.getenv("UFBR_TOOL_DIRS"), apioHome());
        return name -> Executables.find(name).or(() -> inDirs(name, extra));
    }

    /** Directorio de paquetes de apio: {@code APIO_HOME} o {@code ~/.apio}. */
    public static Path apioHome() {
        String env = System.getenv("APIO_HOME");
        return env != null && !env.isBlank() ? Path.of(env) : Path.of(System.getProperty("user.home"), ".apio");
    }

    /** Directorios de reserva, en orden de búsqueda. */
    static List<Path> extraDirs(String toolDirsEnv, Path apioHome) {
        List<Path> out = new ArrayList<>();
        if (toolDirsEnv != null) {
            for (String d : toolDirsEnv.split(File.pathSeparator)) {
                if (!d.isBlank()) {
                    out.add(Path.of(d));
                }
            }
        }
        out.add(apioHome.resolve("packages/oss-cad-suite/bin"));
        out.add(apioHome.resolve("packages/openxc7/bin"));
        out.add(Path.of(System.getProperty("user.home"), "oss-cad-suite/bin"));   // descomprimida a mano
        out.add(Path.of("/opt/oss-cad-suite/bin"));
        return out;
    }

    static Optional<Path> inDirs(String name, List<Path> dirs) {
        for (Path d : dirs) {
            Path p = d.resolve(name);
            if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }
}
