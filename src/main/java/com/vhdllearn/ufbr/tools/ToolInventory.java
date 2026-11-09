package com.vhdllearn.ufbr.tools;

import com.vhdllearn.util.Executables;
import com.vhdllearn.util.ProcessRunner;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/** Averigua qué herramientas del {@link ExternalTool#CATALOG catálogo} hay instaladas. */
public final class ToolInventory {

    /**
     * Estado de una herramienta.
     *
     * @param path    ruta del ejecutable, o vacío si no está
     * @param version primera línea de su versión, o vacío si no se pudo obtener
     */
    public record Status(ExternalTool tool, Optional<Path> path, Optional<String> version) {

        public boolean installed() {
            return path.isPresent();
        }
    }

    private static final long VERSION_TIMEOUT_S = 30;   // vivado -version tarda varios segundos

    private final Function<String, Optional<Path>> locator;
    private final boolean queryVersions;

    public ToolInventory() {
        this(Executables::find, true);
    }

    /** Para pruebas: localizador inyectado y opción de no lanzar procesos. */
    public ToolInventory(Function<String, Optional<Path>> locator, boolean queryVersions) {
        this.locator = locator;
        this.queryVersions = queryVersions;
    }

    public List<Status> scan() {
        List<Status> out = new ArrayList<>();
        for (ExternalTool t : ExternalTool.CATALOG) {
            Optional<Path> p = locator.apply(t.executable());
            Optional<String> v = p.isPresent() && queryVersions ? version(p.get(), t) : Optional.empty();
            out.add(new Status(t, p, v));
        }
        return out;
    }

    private static Optional<String> version(Path exe, ExternalTool t) {
        if (t.versionArgs().isEmpty()) {
            return Optional.empty();
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(exe.toString());
        cmd.addAll(t.versionArgs());
        ProcessRunner.Result r = ProcessRunner.run(cmd, null, VERSION_TIMEOUT_S, 4000);
        if (!r.ok()) {
            return Optional.empty();
        }
        return r.output().lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst();
    }
}
