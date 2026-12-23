package com.vhdllearn.ufbr.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class XdcImporterTest {

    private static final Path PYNQ = Path.of("boards/sources/pynq-z2/PYNQ-Z2_v1.0.xdc");
    private static final Path BASYS3 = Path.of("boards/sources/basys3/Basys-3-Master.xdc");
    private static final Path CURSO = Path.of("src/test/resources/ufbr/xdc/pynq_c_sintetico.xdc");

    private static Importer.Result run(Path file, String cite) throws IOException {
        // el XDC de TUL no se distribuye; los demás archivos tienen que estar siempre
        assumeTrue(file != PYNQ || Files.exists(PYNQ), "falta la fuente de TUL: boards/sources/descargar_tul.sh");
        return new XdcImporter().importFrom(new Importer.Request(file, "prueba", cite, null));
    }

    private static Resource res(Board b, String id) {
        return b.resource(id).orElseThrow(() -> new AssertionError("falta el recurso " + id));
    }

    // ------------------------------------------------------------ XDC oficial de TUL

    @Test
    void pynqZ2RelojDocumentadoConLineas() throws IOException {
        Board b = run(PYNQ, "x.xdc").board();
        assertEquals(1, b.clocks().size());
        Clock c = b.clocks().getFirst();
        assertEquals("sysclk", c.id());
        assertEquals(125_000_000L, c.frequencyHz().value());
        assertEquals("x.xdc:9", c.frequencyHz().source());
        assertEquals("H16", c.pin().pin());
        assertEquals("LVCMOS33", c.pin().ioStandard());
        assertEquals(Confidence.DOCUMENTED, c.pin().confidence());
        assertEquals("x.xdc:8", c.pin().source());
    }

    @Test
    void pynqZ2LedsBotonesYSwitches() throws IOException {
        Board b = run(PYNQ, "x.xdc").board();
        Resource led = res(b, "led");
        assertEquals(ResourceKind.LED, led.kind());
        assertEquals(List.of("R14", "P14", "N16", "M14"), led.pins().stream().map(PinSpec::pin).toList());
        assertEquals(List.of(0, 1, 2, 3), led.pins().stream().map(PinSpec::index).toList());
        assertEquals(Direction.OUTPUT, led.direction().value());
        assertEquals("x.xdc:25", led.direction().source(), "la dirección cita el encabezado ##LEDs");
        assertEquals(Confidence.UNKNOWN, led.activeLevel().confidence(), "el XDC no dice la polaridad");

        assertEquals(Direction.INPUT, res(b, "btn").direction().value());
        assertEquals(4, res(b, "btn").width());
        assertEquals(ResourceKind.SWITCH, res(b, "sw").kind());
        assertEquals(2, res(b, "sw").width());
    }

    @Test
    void pynqZ2LedRgbComoRecursoCompuesto() throws IOException {
        Resource rgb = res(run(PYNQ, "x.xdc").board(), "led4");
        assertEquals(ResourceKind.RGB_LED, rgb.kind());
        assertEquals(List.of("b", "g", "r"), rgb.pins().stream().map(PinSpec::signal).toList());
        assertEquals("N15", rgb.pins().get(2).pin());
    }

    @Test
    void pynqZ2EscalarQueChocaConVectorSeRenombra() throws IOException {
        Importer.Result r = run(PYNQ, "x.xdc");
        assertEquals(6, res(r.board(), "a").width(), "el vector a[0..5] conserva el nombre");
        assertEquals("Y13", res(r.board(), "a_scalar").pins().getFirst().pin());
        assertTrue(r.issues().stream().anyMatch(p -> p.message().contains("a_scalar")));
    }

    @Test
    void pynqZ2TodoDocumentadoYSinErrores() throws IOException {
        Importer.Result r = run(PYNQ, "x.xdc");
        assertEquals(131, r.board().allPins().count());
        assertTrue(r.board().allPins().allMatch(PinSpec::trusted));
        assertFalse(r.issues().stream().anyMatch(Problem::isError), r.issues().toString());
        assertEquals(Confidence.UNKNOWN, r.board().fpga().part().confidence(), "el XDC no trae el part");
    }

    @Test
    void basys3FormatoSinLlavesEnElPuerto() throws IOException {
        Board b = run(BASYS3, "b.xdc").board();
        Clock clk = b.clock("clk").orElseThrow();
        assertEquals("W5", clk.pin().pin());
        assertEquals(100_000_000L, clk.frequencyHz().value());
        assertEquals(16, res(b, "led").width());
        assertEquals(16, res(b, "sw").width());
        assertEquals(ResourceKind.SEVEN_SEGMENT, res(b, "seg").kind());
        // "##Note that CCLK_0 ..." sigue en "##STARTUPE2 primitive.": no es una sección nueva
        assertEquals("Quad SPI Flash", res(b, "qspidb").description());
        assertEquals(ResourceKind.SPI, res(b, "qspidb").kind());
    }

    // ------------------------------------------------------- material del curso (<???>)

    @Test
    void cadaMarcaDesconocidaDejaElDatoUnknownYAvisaConSuLinea() throws IOException {
        Importer.Result r = run(CURSO, "c.xdc");
        Board b = r.board();

        Clock c = b.clock("sysclk").orElseThrow();
        assertEquals(Confidence.UNKNOWN, c.frequencyHz().confidence());
        assertNull(c.frequencyHz().value());
        assertTrue(c.pin().trusted(), "el pin del reloj sí está");

        List<PinSpec> led = res(b, "led").pins();
        assertTrue(led.get(0).trusted());
        assertEquals(Confidence.UNKNOWN, led.get(1).confidence());
        assertNull(led.get(1).pin());
        assertEquals("LVCMOS33", led.get(1).ioStandard(), "el dato conocido se conserva");
        assertEquals(Confidence.UNKNOWN, led.get(2).confidence());
        assertEquals("N16", led.get(2).pin());
        assertNull(led.get(2).ioStandard());
        assertTrue(led.get(3).trusted());

        // Una línea por cada <???> del archivo: 7 (periodo), 11 (pin), 12 (estándar), 18 (puerto)
        List<String> where = r.issues().stream().map(Problem::location).toList();
        for (int line : new int[]{7, 11, 12, 18}) {
            assertTrue(where.contains("c.xdc:" + line), "falta el aviso de la línea " + line + ": " + r.issues());
        }
        assertTrue(r.issues().stream().anyMatch(p -> p.isError() && p.location().equals("c.xdc:18")),
                "un puerto <???> no se puede atribuir: es un error");
    }

    @Test
    void cuentaExactaDeMarcasDelFixture() throws IOException {
        // solo las restricciones: la cabecera del fixture también menciona <???>
        long marks = Files.readAllLines(CURSO).stream()
                .filter(l -> !l.startsWith("##") && l.contains("<???>")).count();
        long reported = run(CURSO, "c.xdc").issues().stream()
                .filter(p -> p.message().contains("<???>")).map(Problem::location).distinct().count();
        assertEquals(marks, reported);
    }

    @Test
    void propiedadesEnLineasSeparadasSeCitanJuntas() throws IOException {
        PinSpec btn = res(run(CURSO, "c.xdc").board(), "btn").pins().getFirst();
        assertEquals("D19", btn.pin());
        assertEquals("LVCMOS33", btn.ioStandard());
        assertEquals("c.xdc:16,17", btn.source());
        assertTrue(btn.trusted());
    }

    // ----------------------------------------------------------------- casos límite

    @Test
    void variosPuertosEnUnaLineaEsError(@TempDir Path tmp) throws IOException {
        Path f = tmp.resolve("t.xdc");
        Files.writeString(f, "##LEDs\nset_property -dict { PACKAGE_PIN A1 IOSTANDARD LVCMOS33 } [get_ports {a b}]\n");
        Importer.Result r = run(f, "t.xdc");
        assertTrue(r.issues().stream().anyMatch(p -> p.isError() && p.location().equals("t.xdc:2")));
        assertTrue(r.board().resources().isEmpty());
    }

    @Test
    void finDeLineaWindowsYPropiedadesExtra(@TempDir Path tmp) throws IOException {
        Path f = tmp.resolve("t.xdc");
        Files.writeString(f, "## Switches\r\n#set_property -dict { PACKAGE_PIN V17 IOSTANDARD LVCMOS33 PULLUP true }"
                + " [get_ports {sw[0]}]\r\n");
        Importer.Result r = run(f, "t.xdc");
        assertEquals("V17", res(r.board(), "sw").pins().getFirst().pin());
        assertTrue(r.issues().stream().anyMatch(p -> p.message().contains("PULLUP")));
    }

    @Test
    void losStubsDeclaranQueNoEstanDisponibles() {
        for (Importer i : List.of(PendingImporter.PDF, PendingImporter.VIVADO_BOARD)) {
            assertFalse(i.available());
            assertThrows(UnsupportedOperationException.class,
                    () -> i.importFrom(new Importer.Request(Path.of("x"), "x", "x", null)));
        }
        assertTrue(Importers.forFile(Path.of("Tarjeta.XDC")).orElseThrow() instanceof XdcImporter);
        assertEquals("vivado-board", Importers.forFile(Path.of("a/board.xml")).orElseThrow().id());
        assertEquals("litex", Importers.forFile(Path.of("tul_pynq_z2.py")).orElseThrow().id());
        assertTrue(Importers.forFile(Path.of("tul_pynq_z2.py")).orElseThrow().available());
    }
}
