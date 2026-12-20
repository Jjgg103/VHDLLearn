package com.vhdllearn.ufbr.importer;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** Registro de importadores conocidos. */
public final class Importers {

    public static final List<Importer> ALL = List.of(
            new XdcImporter(),
            PendingImporter.VIVADO_BOARD,
            new com.vhdllearn.ufbr.litex.LitexImporter(),
            PendingImporter.PDF);

    private Importers() {
    }

    public static Optional<Importer> byId(String id) {
        return ALL.stream().filter(i -> i.id().equals(id)).findFirst();
    }

    public static Optional<Importer> forFile(Path file) {
        return ALL.stream().filter(i -> i.accepts(file)).findFirst();
    }
}
