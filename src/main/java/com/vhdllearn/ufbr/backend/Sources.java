package com.vhdllearn.ufbr.backend;

import java.nio.file.Path;

/** Nombres de archivo que los scripts de las herramientas aceptan sin comillas. */
final class Sources {

    private Sources() {
    }

    /**
     * Nombre del archivo sin espacios ni caracteres especiales: los scripts de
     * yosys no admiten comillas en las rutas y en Tcl habría que escaparlos.
     * {@code mi diseño.vhd} → {@code mi_dise_o.vhd}.
     */
    static String safeName(Path source) {
        Path f = source.getFileName();
        String name = f == null ? "top.vhd" : f.toString();
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.startsWith(".") || name.startsWith("-")) {
            name = "_" + name;
        }
        return name;
    }
}
