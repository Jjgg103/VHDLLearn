package com.vhdllearn.ufbr.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.importer.Importer;
import com.vhdllearn.ufbr.importer.XdcImporter;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.PinSpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Arty Z7-20 de Digilent, contra sus dos fuentes oficiales (XDC master y board files). */
class ArtyZ7BoardTest {

    private static final String ID = "digilent-arty-z7-20";
    private static final BoardRepository REPO = BoardRepository.fromDirectory(Path.of("boards"));
    private static Board board;

    @BeforeAll
    static void load() {
        BoardRepository.Entry e = REPO.find(ID).orElseThrow();
        assertTrue(e.result().ok(), e.result().problems().toString());
        board = e.result().board().orElseThrow();
    }

    @Test
    void sinErroresNiAvisosConCitasComprobadas() {
        BoardLoader.Result r = REPO.find(ID).orElseThrow().result();
        assertTrue(r.problems().stream().noneMatch(p -> p.severity() != Problem.Severity.NOTE),
                r.problems().toString());
    }

    @Test
    void elPartEstaDocumentadoPorDigilent() {
        assertEquals("xc7z020clg400-1", board.fpga().part().value());
        assertEquals(Confidence.DOCUMENTED, board.fpga().part().confidence());
        assertEquals("sources/digilent-arty-z7-20/board-files-A.0/board.xml:32", board.fpga().part().source());
        assertTrue(board.fpga().part().trusted());
        assertEquals("Digilent", board.board().manufacturer().value());
        assertEquals("A.0", board.board().revision().value());
    }

    @Test
    void datosPrincipales() {
        assertEquals(125_000_000L, board.clock("clk").orElseThrow().frequencyHz().value());
        assertEquals("H16", board.clock("clk").orElseThrow().pin().pin());
        assertEquals(List.of("R14", "P14", "N16", "M14"), pinsOf("led"));
        assertEquals(List.of("M20", "M19"), pinsOf("sw"));
        assertEquals(List.of("D19", "D20", "L20", "L19"), pinsOf("btn"));
        // LED4 y LED5 de la serigrafía (Sch=LED4_B...), en el orden del XDC: b, g, r
        assertEquals(List.of("L15", "G17", "N15"), pinsOf("led4"));
        assertEquals(List.of("G14", "L14", "M15"), pinsOf("led5"));
        // los Pmod empiezan en 1, como en el conector (JA1..JA4)
        assertEquals(List.of(1, 2, 3, 4), board.resource("ja_p").orElseThrow().pins().stream()
                .map(PinSpec::index).toList());
        List<String> untrusted = board.resources().stream()
                .flatMap(r -> r.pins().stream().filter(p -> !p.trusted()).map(p -> p.label(r.id())))
                .toList();
        assertEquals(List.of("netic20_f17", "netic20_g18", "netic20_t9", "netic20_u9"), untrusted,
                "solo los cuatro pines sin IOSTANDARD en el XDC");
    }

    private static List<String> pinsOf(String id) {
        return board.resource(id).orElseThrow().pins().stream().map(PinSpec::pin).toList();
    }

    @Test
    void laPolaridadNoSeInventa() {
        board.resources().forEach(r -> {
            assertEquals(Confidence.UNKNOWN, r.activeLevel().confidence(), r.id());
            assertEquals(Confidence.UNKNOWN, r.pull().confidence(), r.id());
        });
    }

    /** {@code part0_pins.xml} es un pinout de Digilent independiente del XDC: tienen que coincidir. */
    @Test
    void coincideConElPinoutDeLosBoardFiles() throws IOException {
        String xml = Files.readString(Path.of("boards/sources/digilent-arty-z7-20/board-files-A.0/part0_pins.xml"));
        Matcher m = Pattern.compile("<pin [^>]*iostandard=\"(\\w+)\"[^>]*loc=\"(\\w+)\"").matcher(xml);
        Map<String, PinSpec> yaml = new HashMap<>();
        board.allPins().forEach(p -> yaml.putIfAbsent(p.pin(), p));
        int n = 0;
        while (m.find()) {
            n++;
            PinSpec p = yaml.get(m.group(2));
            assertTrue(p != null, "part0_pins.xml tiene " + m.group(2) + " y el YAML no");
            assertEquals(m.group(1), p.ioStandard(), m.group(2));
        }
        assertEquals(69, n, "los 69 pines de part0_pins.xml");
    }

    /** Golden: relojes y recursos del YAML son lo que da importar hoy el XDC citado. */
    @Test
    void esFielAlXdcImportado() throws IOException {
        String cite = "sources/digilent-arty-z7-20/Arty-Z7-20-Master.xdc";
        Importer.Result r = new XdcImporter().importFrom(
                new Importer.Request(Path.of("boards").resolve(cite), ID, cite, null));
        assertFalse(r.issues().stream().anyMatch(Problem::isError));
        assertEquals(r.board().clocks(), board.clocks());
        assertEquals(r.board().resources(), board.resources());
    }

    @Test
    void laBaseIncluidaEnElClasspathEsLaMisma() {
        BoardRepository bundled = BoardRepository.bundled();
        assertTrue(bundled.ids().contains(ID));
        assertEquals(board, bundled.find(ID).orElseThrow().result().board().orElseThrow());
    }
}
