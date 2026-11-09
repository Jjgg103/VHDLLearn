package com.vhdllearn.ufbr.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.tools.ToolInventory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

    // ------------------------------------------------------------------- boards

    @Test
    void boardsListaLaPynqZ2() {
        assertEquals(UfbrCli.EXIT_OK, run("boards", "--boards-dir", "boards"));
        assertTrue(out().matches("(?s).*pynq-z2\\s+PYNQ-Z2\\s+TUL\\s+xc7z020clg400-1\\s+123/131.*"), out());
    }

    @Test
    void boardsShowMuestraConfianzaYFuente() {
        assertEquals(UfbrCli.EXIT_OK, run("boards", "show", "pynq-z2", "--boards-dir", "boards"));
        assertTrue(out().contains("[documented · sources/pynq-z2/board-files-A.0/board.xml:14]"), out());
        assertTrue(out().contains("[inferred · derivado del part"), out());
        assertTrue(out().matches("(?s).*sysclk\\s+H16\\s+LVCMOS33\\s+125 MHz.*"), out());
    }

    @Test
    void boardsShowDeTarjetaInexistente() {
        assertEquals(UfbrCli.EXIT_FAILURE, run("boards", "show", "zedboard", "--boards-dir", "boards"));
        assertTrue(err().contains("Disponibles: pynq-z2"), err());
    }

    @Test
    void boardsCheckPasa() {
        assertEquals(UfbrCli.EXIT_OK, run("boards", "check", "--boards-dir", "boards"));
        assertTrue(out().contains("✔ boards/pynq-z2.yaml: 0 error(es), 0 aviso(s)"), out());
    }

    @Test
    void boardsCheckDetectaUnPinManipulado(@TempDir Path tmp) throws IOException {
        String yaml = Files.readString(Path.of("boards/pynq-z2.yaml"))
                .replaceFirst("pin: R14", "pin: R15");
        Path f = tmp.resolve("pynq-z2.yaml");
        Files.writeString(f, yaml);
        assertEquals(UfbrCli.EXIT_FAILURE, run("boards", "check", f.toString(), "--boards-dir", "boards"));
        assertTrue(out().contains("no contiene el pin R15"), out());
    }

    @Test
    void boardsSubcomandoDesconocido() {
        assertEquals(UfbrCli.EXIT_USAGE, run("boards", "borrar"));
    }

    // ------------------------------------------------------------------- import

    @Test
    void importEscribeBorradorValidable(@TempDir Path tmp) throws IOException {
        Path outFile = tmp.resolve("nueva.yaml");
        // código 1: hay una línea (puerto <???>) que no se pudo atribuir; el borrador se escribe igual
        assertEquals(UfbrCli.EXIT_FAILURE, run("import", "src/test/resources/ufbr/xdc/pynq_c_sintetico.xdc",
                "--id", "nueva", "-o", outFile.toString()));
        assertTrue(err().contains("<???>"), "informa cada marca: " + err());
        BoardLoaderAccess.assertSchemaValid(Files.readString(outFile));
    }

    @Test
    void importSinIdEsErrorDeUso() {
        assertEquals(UfbrCli.EXIT_USAGE, run("import", "boards/sources/basys3/Basys-3-Master.xdc"));
        assertTrue(err().contains("falta --id"), err());
    }

    @Test
    void importDeFormatoPendiente(@TempDir Path tmp) throws IOException {
        Path pdf = Files.writeString(tmp.resolve("manual.pdf"), "%PDF");
        assertEquals(UfbrCli.EXIT_NOT_IMPLEMENTED, run("import", pdf.toString(), "--id", "x"));
    }
}

/** Valida un YAML contra el esquema sin comprobar citas (el borrador cita rutas temporales). */
final class BoardLoaderAccess {
    static void assertSchemaValid(String yaml) {
        com.vhdllearn.ufbr.board.BoardLoader.Result r = com.vhdllearn.ufbr.board.BoardLoader.parse(yaml, "borrador", null);
        assertTrue(r.ok(), r.problems().toString());
    }
}
