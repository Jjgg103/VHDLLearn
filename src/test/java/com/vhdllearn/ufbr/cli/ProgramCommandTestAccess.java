package com.vhdllearn.ufbr.cli;

import java.io.IOException;
import java.nio.file.Path;

/** Para usar desde otros paquetes de prueba el generador de .bit de {@link ProgramCommandTest}. */
public final class ProgramCommandTestAccess {
    private ProgramCommandTestAccess() {
    }

    public static Path bit(Path dir, String part) throws IOException {
        return ProgramCommandTest.bit(dir, part);
    }
}
