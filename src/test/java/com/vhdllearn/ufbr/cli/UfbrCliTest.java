package com.vhdllearn.ufbr.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.tools.ToolInventory;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class UfbrCliTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    /** Solo "ghdl" está "instalado" y no se lanza ningún proceso. */
    private int run(String... args) {
        ToolInventory inv = new ToolInventory(
                name -> name.equals("ghdl") ? Optional.of(Path.of("/fake/ghdl")) : Optional.empty(), false);
        return new UfbrCli(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), inv).run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void sinArgumentosMuestraLaAyuda() {
        assertEquals(UfbrCli.EXIT_OK, run());
        assertTrue(out().contains("Uso: ufbr <comando>"));
    }

    @Test
    void version() {
        assertEquals(UfbrCli.EXIT_OK, run("--version"));
        assertEquals("ufbr " + UfbrCli.VERSION, out().strip());
    }

    @Test
    void comandoDesconocidoEsErrorDeUso() {
        assertEquals(UfbrCli.EXIT_USAGE, run("compilar"));
        assertTrue(err().contains("comando desconocido 'compilar'"));
    }

    @Test
    void comandoPendienteLoDiceClaramente() {
        assertEquals(UfbrCli.EXIT_NOT_IMPLEMENTED, run("build", "top.vhd", "--board", "pynq-z2"));
        assertTrue(err().contains("todavía no está implementado"));
    }

    @Test
    void doctorListaHerramientasPorFuncion() {
        assertEquals(UfbrCli.EXIT_OK, run("doctor"));
        String s = out();
        assertTrue(s.contains("Síntesis lógica:"));
        assertTrue(s.contains("Suite del fabricante (opcional):"));
        assertTrue(s.matches("(?s).*ghdl\\s+✔ instalado\\s+\\(/fake/ghdl\\).*"), s);
        assertTrue(s.matches("(?s).*vivado\\s+✘ no encontrado.*"), s);
        assertTrue(s.matches("(?s).*yosys\\s+✘ no encontrado.*"), s);
    }

    @Test
    void doctorRechazaArgumentos() {
        assertEquals(UfbrCli.EXIT_USAGE, run("doctor", "--x"));
    }
}
