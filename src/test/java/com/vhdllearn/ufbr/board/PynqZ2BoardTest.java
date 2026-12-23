package com.vhdllearn.ufbr.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.vhdllearn.ufbr.importer.Importer;
import com.vhdllearn.ufbr.importer.XdcImporter;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * La tarjeta del curso, contra sus dos fuentes oficiales. Esas fuentes son de TUL y no se
 * distribuyen: lo que las lee se omite si no se descargaron con boards/sources/descargar_tul.sh.
 */
class PynqZ2BoardTest {

    private static final BoardRepository REPO = BoardRepository.fromDirectory(Path.of("boards"));
    private static Board board;

    @BeforeAll
    static void load() {
        BoardRepository.Entry e = REPO.find("pynq-z2").orElseThrow();
        assertTrue(e.result().ok(), e.result().problems().toString());
        board = e.result().board().orElseThrow();
    }

    @Test
    void sinErroresNiAvisosConCitasComprobadas() {
        BoardLoader.Result r = REPO.find("pynq-z2").orElseThrow().result();
        assertTrue(r.problems().stream().noneMatch(p -> p.severity() != Problem.Severity.NOTE),
                r.problems().toString());
    }

    @Test
    void datosPrincipales() {
        assertEquals("xc7z020clg400-1", board.fpga().part().value());
        assertTrue(board.fpga().part().trusted());
        assertEquals("TUL", board.board().manufacturer().value());
        assertEquals(125_000_000L, board.clock("sysclk").orElseThrow().frequencyHz().value());
        assertEquals("H16", board.clock("sysclk").orElseThrow().pin().pin());
        List<String> untrusted = board.resources().stream()
                .flatMap(r -> r.pins().stream().filter(p -> !p.trusted()).map(p -> p.label(r.id())))
                .toList();
        assertEquals(List.of("hdmi_tx_clk_n", "hdmi_tx_clk_p", "hdmi_tx_d_n[0]", "hdmi_tx_d_n[1]",
                "hdmi_tx_d_n[2]", "hdmi_tx_d_p[0]", "hdmi_tx_d_p[1]", "hdmi_tx_d_p[2]"), untrusted,
                "solo los 8 pines HDMI Tx en los que las fuentes se contradicen");
    }

    @Test
    void laPolaridadNoSeInventa() {
        board.resources().forEach(r -> {
            assertEquals(Confidence.UNKNOWN, r.activeLevel().confidence(), r.id());
            assertEquals(Confidence.UNKNOWN, r.pull().confidence(), r.id());
        });
    }

    /**
     * {@code part0_pins.xml} es un pinout de TUL independiente del XDC. Donde
     * coinciden, el pin puede ser confiable; donde se contradicen, el YAML
     * tiene que marcarlo como no confiable.
     */
    @Test
    void coincideConElPinoutDeLosBoardFilesOMarcaLaContradiccion() throws IOException {
        Path pinout = Path.of("boards/sources/pynq-z2/board-files-A.0/part0_pins.xml");
        assumeTrue(Files.exists(pinout), "falta la fuente de TUL: boards/sources/descargar_tul.sh");
        String xml = Files.readString(pinout);
        Matcher m = Pattern.compile("<pin [^>]*iostandard=\"(\\w+)\"[^>]*loc=\"(\\w+)\"").matcher(xml);
        Map<String, List<PinSpec>> yaml = new HashMap<>();
        board.allPins().forEach(p -> yaml.computeIfAbsent(p.pin(), k -> new ArrayList<>()).add(p));
        int n = 0;
        int conflicts = 0;
        while (m.find()) {
            n++;
            String loc = m.group(2);
            assertTrue(yaml.containsKey(loc), "part0_pins.xml tiene " + loc + " y el YAML no");
            for (PinSpec p : yaml.get(loc)) {
                if (!m.group(1).equals(p.ioStandard())) {
                    conflicts++;
                    assertFalse(p.trusted(), loc + ": las fuentes dicen " + m.group(1) + " y " + p.ioStandard()
                            + "; el pin no puede ser confiable");
                    assertTrue(p.source().contains("contradicción"), p.source());
                }
            }
        }
        assertEquals(116, n, "los 116 pines de part0_pins.xml");
        assertEquals(8, conflicts, "HDMI Tx");
    }

    /**
     * Golden: relojes y recursos del YAML son lo que da importar hoy el XDC
     * citado. El YAML solo puede rebajar la confianza de un pin (con una
     * explicación), nunca cambiar el pin o el estándar ni subirla.
     */
    @Test
    void esFielAlXdcImportado() throws IOException {
        String cite = "sources/pynq-z2/PYNQ-Z2_v1.0.xdc";
        assumeTrue(Files.exists(Path.of("boards").resolve(cite)),
                "falta la fuente de TUL: boards/sources/descargar_tul.sh");
        Importer.Result r = new XdcImporter().importFrom(
                new Importer.Request(Path.of("boards").resolve(cite), "pynq-z2", cite, null));
        assertFalse(r.issues().stream().anyMatch(Problem::isError));
        assertEquals(r.board().clocks(), board.clocks());
        assertEquals(r.board().resources().size(), board.resources().size());
        for (int i = 0; i < board.resources().size(); i++) {
            Resource imported = r.board().resources().get(i);
            Resource curated = board.resources().get(i);
            assertEquals(withoutPins(imported), withoutPins(curated));
            assertEquals(imported.pins().size(), curated.pins().size(), curated.id());
            for (int j = 0; j < curated.pins().size(); j++) {
                PinSpec a = imported.pins().get(j);
                PinSpec b = curated.pins().get(j);
                String what = b.label(curated.id());
                assertEquals(a.index(), b.index(), what);
                assertEquals(a.signal(), b.signal(), what);
                assertEquals(a.pin(), b.pin(), what);
                assertEquals(a.ioStandard(), b.ioStandard(), what);
                if (b.confidence() == a.confidence()) {
                    assertEquals(a.source(), b.source(), what);
                } else {
                    assertTrue(b.confidence().compareTo(a.confidence()) > 0, what + ": solo se puede rebajar");
                }
            }
        }
    }

    private static Resource withoutPins(Resource r) {
        return new Resource(r.id(), r.kind(), r.description(), r.direction(), r.activeLevel(), r.pull(), List.of());
    }

    @Test
    void laBaseIncluidaEnElClasspathEsLaMisma() {
        BoardRepository bundled = BoardRepository.bundled();
        assertTrue(bundled.ids().contains("pynq-z2"));
        BoardRepository.Entry e = bundled.find("pynq-z2").orElseThrow();
        assertTrue(e.result().ok(), e.result().problems().toString());
        assertEquals(board, e.result().board().orElseThrow());
    }
}
