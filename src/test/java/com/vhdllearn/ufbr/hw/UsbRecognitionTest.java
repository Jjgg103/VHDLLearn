package com.vhdllearn.ufbr.hw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.hw.UsbEvidence.Evidence;
import com.vhdllearn.ufbr.hw.UsbEvidence.Support;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Segundo paso del reconocimiento (USB) y respuesta graduada, con la tabla real
 * de apio-definitions y las listas reales de openFPGALoader v1.1.1.
 */
class UsbRecognitionTest {

    static final Path APIO = Path.of("src/test/resources/ufbr/apio/boards-2fd2c66.jsonc");
    static final Path OFL = Path.of("src/test/resources/ufbr/openfpgaloader");

    /** El adaptador de la PYNQ-Z1 del usuario, tal como lo leyó UsbScanner el 2026-11-11. */
    static final UsbDevice PYNQ_Z1 = new UsbDevice("3-6", 3, 6, "0403", "6010", "Digilent",
            "Digilent Adept USB Device", "003017A93A09", false);
    static final UsbDevice ICEBREAKER = new UsbDevice("3-2", 3, 9, "0403", "6010", "1BitSquared",
            "iCEBreaker V1.0e", "ib1", false);

    static ApioBoards apio() throws Exception {
        return ApioBoards.parse(Files.readAllBytes(APIO), APIO.toString());
    }

    static UsbEvidence evidence(UsbDevice d, Optional<KnownProbes.Known> known) throws Exception {
        return new UsbEvidence(d, apio(),
                OpenFpgaLoader.parseBoards(Files.readString(OFL.resolve("list-boards-v1.1.1.txt"))),
                OpenFpgaLoader.parseCables(Files.readString(OFL.resolve("list-cables-v1.1.1.txt"))),
                "openFPGALoader v1.1.1", known);
    }

    @Test
    void laTablaDeApioSeLeeYSeCita() throws Exception {
        ApioBoards t = apio();
        assertTrue(t.verified(), "es el archivo del commit comprobado");
        assertEquals(ApioBoards.SHA256, t.sha256());
        ApioBoards.Entry z1 = t.boards().stream().filter(e -> e.id().equals("pynq-z1")).findFirst().orElseThrow();
        assertEquals(1221, z1.line());
        assertEquals("0403:6010", z1.vidPid());
        assertEquals("pynq_z1", z1.oflBoard());
        assertEquals("xc7z020clg400-1", z1.fpgaId());
        assertEquals(null, z1.productRegex());
        assertTrue(t.cite(z1).startsWith("apio boards.jsonc:1221 (FPGAwars/apio-definitions@2fd2c66"), t.cite(z1));
        ApioBoards.Entry ib = t.boards().stream().filter(e -> e.id().equals("icebreaker")).findFirst().orElseThrow();
        assertEquals(525, ib.line());
        assertTrue(ib.productMatches("iCEBreaker V1.0e"));
        assertTrue(ib.productMatches("Dual RS232-HS"));
        assertFalse(ib.productMatches("Digilent Adept USB Device"));
        assertTrue(t.boards().size() > 100, "" + t.boards().size());
    }

    @Test
    void losComentariosSeQuitanSinTocarLasCadenas() {
        String s = ApioBoards.stripComments("{\n // https://x\n \"a\": \"http://b\" /* c\n d */, \"e\": 1 // f\n}");
        assertEquals(5, s.lines().count(), "las líneas no se mueven");
        assertTrue(s.contains("\"http://b\""), s);
        assertFalse(s.contains("https://x") || s.contains("f\n") || s.contains("c"), s);
    }

    @Test
    void openFpgaLoaderListBoards() throws Exception {
        List<OpenFpgaLoader.Board> b = OpenFpgaLoader.parseBoards(Files.readString(OFL.resolve("list-boards-v1.1.1.txt")));
        assertTrue(b.contains(new OpenFpgaLoader.Board("pynq_z1", "ft2232", "xc7z020clg400")), b.toString());
        assertTrue(b.contains(new OpenFpgaLoader.Board("ulx3s", "ft231X", null)));
        assertTrue(b.stream().noneMatch(x -> x.name().equals("board")), "sin la cabecera");
    }

    @Test
    void relacionEntreTablasPorNombreYChip() {
        assertTrue(UsbEvidence.linked("digilent-pynq-z1", "xc7z020-clg400-1", "pynq-z1", "xc7z020clg400-1"));
        assertTrue(UsbEvidence.linked("digilent-pynq-z1", "xc7z020-clg400-1", "pynq_z1", "xc7z020clg400"));
        assertTrue(UsbEvidence.linked("pynq-z2", "xc7z020clg400-1", "pynq-z2", "xc7z020clg400-1"));
        assertTrue(UsbEvidence.linked("icebreaker", "ice40-up5k-sg48", "icebreaker", "ice40up5k-sg48"));
        assertFalse(UsbEvidence.linked("digilent-pynq-z1", "xc7z020-clg400-1", "pynq-z2", "xc7z020clg400-1"));
        assertFalse(UsbEvidence.linked("icebreaker-bitsy", "ice40-up5k-sg48", "icebreaker", "ice40up5k-sg48"));
        assertFalse(UsbEvidence.linked("digilent-arty-z7-20", "xc7z020clg400-1", "arty", "xc7a35tcsg324"),
                "arty de openFPGALoader es la Arty A7");
        assertFalse(UsbEvidence.linked("foo-pynq-z1", "xc7a35t", "pynq-z1", "xc7z020clg400-1"), "otro chip");
    }

    @Test
    void elUsbDeLaPynqZ1NoDesempataPeroDescartaLaBasys3() throws Exception {
        UsbEvidence u = evidence(PYNQ_Z1, Optional.empty());
        Evidence z1 = u.about("digilent-pynq-z1", "xc7z020-clg400-1");
        assertEquals(Support.VIDPID, z1.support(), z1.reasons().toString());
        assertTrue(z1.reasons().stream().anyMatch(r -> r.contains("boards.jsonc:1221")), z1.reasons().toString());
        assertTrue(z1.reasons().stream().anyMatch(r -> r.contains("cable ft2232 (0403:6010)")), z1.reasons().toString());
        // apio: la Basys 3 se presenta como «Digilent USB Device»
        Evidence b3 = u.about("digilent-basys3", "xc7a35t-CPG236-1");
        assertEquals(Support.CONTRADICTS, b3.support(), b3.reasons().toString());
        assertTrue(b3.reasons().getFirst().contains("no cumple «^Digilent USB Device*»"), b3.reasons().toString());
        assertEquals(Support.NONE, u.about("acme-sin-datos", "xc7z020").support());
    }

    @Test
    void laCadenaDeProductoIdentificaLaIcebreaker() throws Exception {
        UsbEvidence u = evidence(ICEBREAKER, Optional.empty());
        assertEquals(List.of("icebreaker"), u.apio().byProduct(ICEBREAKER).stream().map(ApioBoards.Entry::id).toList());
        assertEquals(Support.PRODUCT, u.about("icebreaker", "ice40-up5k-sg48").support());
    }

    @Test
    void loRecordadoGanaATodo() throws Exception {
        UsbEvidence u = evidence(PYNQ_Z1, Optional.of(new KnownProbes.Known("digilent-pynq-z1", "digilent",
                "0x03727093", "xc7z020", "2026-11-12")));
        assertEquals(Support.REMEMBERED, u.about("digilent-pynq-z1", "xc7z020-clg400-1").support());
        assertEquals(Support.VIDPID, u.about("tul-pynq-z2", "xc7z020clg400-1").support());
    }

    // ------------------------------------------------------------------ respuesta graduada

    private static Verdict.Option opt(String id, Support s) {
        return new Verdict.Option(id, id, "xc7z020", true, new Evidence(s, List.of()));
    }

    @Test
    void respuestaGraduada() {
        Verdict none = Verdict.grade(List.of("xc7z020"), List.of(), false);
        assertEquals(Verdict.Level.CHIP_ONLY, none.level());
        assertTrue(none.basis().contains("ufbr synth"), none.basis());
        assertEquals(Verdict.Level.UNKNOWN, Verdict.grade(List.of(), List.of(), true).level());

        Verdict one = Verdict.grade(List.of("xc7z020"), List.of(opt("a", Support.NONE)), false);
        assertEquals(Verdict.Level.BOARD, one.level());
        assertTrue(one.basis().contains("única"), one.basis());

        Verdict same = Verdict.grade(List.of("xc7z020"), List.of(opt("a", Support.NONE), opt("b", Support.VIDPID),
                opt("c", Support.VIDPID)), false);
        assertEquals(Verdict.Level.SHORTLIST, same.level());
        assertEquals(List.of("b", "c", "a"), same.options().stream().map(Verdict.Option::id).toList());

        // la cadena de producto ordena, pero no basta: de «a» las tablas no dan la cadena
        Verdict product = Verdict.grade(List.of("x"), List.of(opt("a", Support.VIDPID), opt("b", Support.PRODUCT)), false);
        assertEquals(Verdict.Level.SHORTLIST, product.level());
        assertEquals("b", product.options().getFirst().id());
        assertTrue(product.basis().contains("la más probable es b"), product.basis());
        Verdict onlyProduct = Verdict.grade(List.of(), List.of(opt("b", Support.PRODUCT)), true);
        assertEquals("b", onlyProduct.answer().orElseThrow().id());

        Verdict cut = Verdict.grade(List.of("x"), List.of(opt("a", Support.CONTRADICTS), opt("b", Support.NONE)), false);
        assertEquals("b", cut.answer().orElseThrow().id());
        assertEquals(List.of("a"), cut.discarded().stream().map(Verdict.Option::id).toList());
        assertTrue(cut.basis().contains("el USB descarta"), cut.basis());

        Verdict all = Verdict.grade(List.of("x"), List.of(opt("a", Support.CONTRADICTS), opt("b", Support.CONTRADICTS)),
                false);
        assertEquals(Verdict.Level.SHORTLIST, all.level(), "no se descartan todas");
        assertTrue(all.discarded().isEmpty());

        // sin buscar en el catálogo, «la única» es solo la única instalada: no se afirma
        Verdict local = Verdict.grade(List.of("xc7z020"), List.of(opt("pynq-z2", Support.VIDPID)), false, false);
        assertEquals(Verdict.Level.SHORTLIST, local.level());
        assertTrue(local.basis().contains("no se buscó en el catálogo"), local.basis());
        Verdict localChip = Verdict.grade(List.of("xc7k70t"), List.of(), false, false);
        assertTrue(localChip.basis().contains("ninguna tarjeta instalada"), localChip.basis());
        assertEquals("a", Verdict.grade(List.of("x"), List.of(opt("a", Support.REMEMBERED)), false, false)
                .answer().orElseThrow().id(), "lo recordado vale aunque no se busque");

        Verdict rem = Verdict.grade(List.of("x"), List.of(opt("a", Support.VIDPID), opt("b", Support.REMEMBERED)), false);
        assertEquals("b", rem.answer().orElseThrow().id());
    }
}
