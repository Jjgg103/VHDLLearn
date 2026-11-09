package com.vhdllearn.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExecutablesTest {

    @TempDir
    Path tmp;

    private Path fakeTool(Path dir, String name) throws IOException {
        Files.createDirectories(dir);
        Path p = dir.resolve(name);
        Files.writeString(p, "#!/bin/sh\n");
        assertTrue(p.toFile().setExecutable(true));
        return p;
    }

    @Test
    void encuentraEnElPath() throws IOException {
        Path a = tmp.resolve("a");
        Path b = tmp.resolve("b");
        Files.createDirectories(a);
        Path tool = fakeTool(b, "yosys");
        String path = a + File.pathSeparator + b;
        assertEquals(Optional.of(tool), Executables.find("yosys", null, null, path));
    }

    @Test
    void laPropiedadYElEntornoTienenPrioridadSobreElPath() throws IOException {
        Path enPath = fakeTool(tmp.resolve("path"), "ghdl");
        Path porProp = fakeTool(tmp.resolve("prop"), "ghdl");
        Path porEnv = fakeTool(tmp.resolve("env"), "ghdl");
        String path = enPath.getParent().toString();
        assertEquals(Optional.of(porProp), Executables.find("ghdl", porProp.toString(), porEnv.toString(), path));
        assertEquals(Optional.of(porEnv), Executables.find("ghdl", null, porEnv.toString(), path));
        assertEquals(Optional.of(enPath), Executables.find("ghdl", "", null, path));
    }

    @Test
    void ignoraArchivosNoEjecutablesYAusentes() throws IOException {
        Path dir = tmp.resolve("d");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("vivado"), "no ejecutable");
        assertEquals(Optional.empty(), Executables.find("vivado", null, null, dir.toString()));
        assertEquals(Optional.empty(), Executables.find("vivado", "/no/existe", null, null));
    }
}
