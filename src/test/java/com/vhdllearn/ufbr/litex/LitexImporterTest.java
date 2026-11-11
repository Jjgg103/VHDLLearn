package com.vhdllearn.ufbr.litex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.board.BoardLoader;
import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.BoardYaml;
import com.vhdllearn.ufbr.importer.Importer;
import com.vhdllearn.ufbr.importer.XdcImporter;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Enums.ActiveLevel;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Importador de plataformas de LiteX-boards, con archivos reales del repositorio. */
class LitexImporterTest {

    static final Path FIX = Path.of("src/test/resources/ufbr/litex");

    static String fixture(String name) throws IOException {
        return Files.readString(FIX.resolve(name), StandardCharsets.UTF_8);
    }

    /** Importa y valida como lo hará la instalación: esquema, reglas y citas. */
    static Board importOk(String text, String file, String id, String variant) {
        String cite = "sources/" + id + "/" + file;
        Importer.Result r = new LitexImporter().importSource(text, file, id, cite, "https://example/" + file, variant);
        assertTrue(r.issues().stream().noneMatch(p -> p.isError()), r.issues().toString());
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        BoardLoader.Result loaded = BoardLoader.parse(BoardYaml.write(r.board()), id,
                rel -> rel.equals(cite) ? Optional.of(bytes) : Optional.empty());
        assertTrue(loaded.ok(), loaded.problems().toString());
        return loaded.board().orElseThrow();
    }

    static Resource res(Board b, String id) {
        return b.resource(id).orElseThrow(() -> new AssertionError("falta " + id + " en " + b.resources().stream()
                .map(Resource::id).toList()));
    }

    static List<String> pins(Resource r) {
        return r.pins().stream().map(PinSpec::pin).toList();
    }

    @Test
    void pynqZ2CoincideConLaBaseCuradaDesdeElXdcOficial() throws IOException {
        Board lx = importOk(fixture("tul_pynq_z2.py"), "tul_pynq_z2.py", "tul-pynq-z2", null);
        Board curated = BoardRepository.fromDirectory(Path.of("boards")).find("pynq-z2").orElseThrow()
                .result().board().orElseThrow();

        assertEquals("xc7z020clg400-1", lx.fpga().part().value());
        assertEquals(Confidence.DOCUMENTED, lx.fpga().part().confidence());
        assertEquals("xc7z020", lx.fpga().device().value());
        assertEquals("clg400", lx.fpga().pkg().value());
        assertEquals("-1", lx.fpga().speedGrade().value());
        assertEquals("zynq-7000", lx.fpga().family().value());

        assertEquals(pins(res(curated, "led")), pins(res(lx, "user_led")));
        assertEquals(pins(res(curated, "sw")), pins(res(lx, "user_sw")));
        assertEquals(pins(res(curated, "btn")), pins(res(lx, "user_btn")));
        assertEquals(curated.clock("sysclk").orElseThrow().pin().pin(), lx.clocks().getFirst().pin().pin());
        assertEquals(125_000_000L, lx.clocks().getFirst().frequencyHz().value());
        assertTrue(lx.clocks().getFirst().frequencyHz().trusted(), "default_clk_period es documented");

        Resource led = res(lx, "user_led");
        assertEquals(ResourceKind.LED, led.kind());
        assertEquals(Direction.OUTPUT, led.direction().value());
        assertTrue(led.pins().stream().allMatch(PinSpec::trusted));
        assertEquals(ResourceKind.UART, res(lx, "serial").kind());
        assertEquals(List.of("tx", "rx"), res(lx, "serial").pins().stream().map(PinSpec::signal).toList());
        // los puertos del PS7 (Pins(1), sin pin físico) no se importan
        assertTrue(lx.resource("ps7_ddram").isEmpty());
    }

    @Test
    void basys3CoincideConElXdcMasterDeDigilent() throws IOException {
        Board lx = importOk(fixture("digilent_basys3.py"), "digilent_basys3.py", "digilent-basys3", null);
        Path xdc = Path.of("boards/sources/basys3/Basys-3-Master.xdc");
        Board ref = new XdcImporter().importFrom(new Importer.Request(xdc, "basys3", "sources/basys3/x.xdc", null))
                .board();
        assertEquals(pins(res(ref, "led")), pins(res(lx, "user_led")));
        assertEquals(pins(res(ref, "sw")), pins(res(lx, "user_sw")));
        assertEquals(ref.clock("clk").orElseThrow().pin().pin(), lx.clocks().getFirst().pin().pin());
        assertEquals("xc7a35t", lx.fpga().device().value());
        assertEquals("cpg236", lx.fpga().pkg().value());
        assertEquals(16, res(lx, "user_led").width());
    }

    @Test
    void variantesPorDiccionarioArty() throws IOException {
        String t = fixture("digilent_arty.py");
        LitexImporter.Summary s = LitexImporter.summarize(t).orElseThrow();
        assertEquals("variant", s.variantParam());
        assertEquals(List.of("a7-35", "a7-100"), s.variants());
        assertEquals("a7-35", s.defaultVariant());

        Board b100 = importOk(t, "digilent_arty.py", "digilent-arty-a7-100", "a7-100");
        assertEquals("xc7a100tcsg324-1", b100.fpga().part().value());
        // calculado (device = {...}[variant]): inferred, con las líneas usadas
        assertEquals(Confidence.INFERRED, b100.fpga().part().confidence());
        assertEquals("xc7a100t", b100.fpga().device().value());
        Board b35 = importOk(t, "digilent_arty.py", "digilent-arty-a7-35", null);
        assertEquals("xc7a35ti", b35.fpga().device().value());
        assertEquals("csg324", b35.fpga().pkg().value());
        // los Pmod se definen con conectores: "pmoda:0" se resuelve con _connectors
        assertTrue(b35.allPins().allMatch(p -> p.pin() == null || !p.pin().contains(":")));
    }

    @Test
    void variantesPorAssertYConcatenacionUlx3s() throws IOException {
        String t = fixture("radiona_ulx3s.py");
        LitexImporter.Summary s = LitexImporter.summarize(t).orElseThrow();
        assertEquals(List.of("LFE5U-12F", "LFE5U-25F", "LFE5U-45F", "LFE5U-85F"), s.variants());
        Board b = importOk(t, "radiona_ulx3s.py", "radiona-ulx3s-lfe5u-85f", "LFE5U-85F");
        assertEquals("LFE5U-85F-6BG381C", b.fpga().part().value());
        assertEquals("LFE5U-85F", b.fpga().device().value());
        assertEquals("ecp5", b.fpga().family().value());
        assertEquals(8, res(b, "user_led").width());
    }

    @Test
    void ice40YGowin() throws IOException {
        Board ib = importOk(fixture("icebreaker.py"), "icebreaker.py", "icebreaker", null);
        assertEquals("iCE40UP5K", ib.fpga().device().value());
        assertEquals("SG48", ib.fpga().pkg().value());
        assertEquals(12_000_000L, ib.clocks().getFirst().frequencyHz().value());

        Board tang = importOk(fixture("sipeed_tang_nano_9k.py"), "sipeed_tang_nano_9k.py", "sipeed-tang-nano-9k", null);
        assertEquals("GW1NR-9C", tang.fpga().device().value(), "se usa devicename, el nombre de las herramientas");
        assertEquals("gowin", tang.fpga().vendor().value());
    }

    @Test
    void conectoresInvertidosYSufijoN() {
        String t = """
                from litex.build.generic_platform import *
                _io = [
                    ("clk12", 0, Pins("A1"), IOStandard("LVCMOS33")),
                    ("user_led_n", 0, Pins("pmoda:2"), IOStandard("LVCMOS33")),
                    ("user_led_n", 1, Pins("pmoda:3"), IOStandard("LVCMOS33")),
                    ("user_btn", 0, Pins("B2"), IOStandard("LVCMOS33"), Inverted()),
                    ("rgb_led", 0,
                        Subsignal("r", Pins("C1")),
                        Subsignal("g", Pins("C2")),
                        Subsignal("b", Pins("C3")),
                        IOStandard("LVCMOS33"),
                    ),
                    ("sma", 0, Pins("D1"), IOStandard("LVDS_25")),
                    ("gpio", 0, Pins("D1"), IOStandard("LVCMOS25")),
                ]
                _connectors = [
                    ("pmoda", "E1 E2 E3 E4 - E6"),
                ]
                class Platform(LatticeiCE40Platform):
                    default_clk_name   = "clk12"
                    default_clk_period = 1e9/12e6
                    def __init__(self, toolchain="icestorm"):
                        LatticeiCE40Platform.__init__(self, "ice40-hx8k-ct256", _io, _connectors, toolchain=toolchain)
                """;
        Importer.Result r = new LitexImporter().importSource(t, "x.py", "x", "sources/x/x.py", null, null);
        Board b = r.board();
        Resource led = res(b, "user_led_n");
        assertEquals(List.of("E3", "E4"), pins(led));
        assertEquals("sources/x/x.py:4,17", led.pins().getFirst().source(), "cita la E/S y el conector");
        assertEquals(ActiveLevel.LOW, led.activeLevel().value());
        assertEquals(Confidence.INFERRED, led.activeLevel().confidence());
        Resource btn = res(b, "user_btn");
        assertEquals(Confidence.DOCUMENTED, btn.activeLevel().confidence(), "Inverted() lo dice el archivo");
        Resource rgb = res(b, "rgb_led");
        assertEquals(ResourceKind.RGB_LED, rgb.kind());
        assertEquals("sources/x/x.py:8,11", rgb.pins().getFirst().source());
        // D1 aparece con dos estándares: no se sabe cuál vale → unknown en los dos usos
        assertNull(res(b, "sma").pins().getFirst().ioStandard());
        assertFalse(res(b, "gpio").pins().getFirst().trusted());
        assertTrue(r.issues().stream().anyMatch(p -> p.message().contains("D1")));
        assertEquals("iCE40HX8K", b.fpga().device().value());
    }

    @Test
    void sinPlataformaEsUnError() {
        assertTrue(LitexImporter.summarize("_io = []\n").isEmpty());
        Importer.Result r = new LitexImporter().importSource("_io = []\n", "x.py", "x", "sources/x/x.py", null, null);
        assertTrue(r.issues().stream().anyMatch(p -> p.isError()));
    }

    @Test
    void clasesPorNombre() {
        assertEquals(ResourceKind.LED, LitexImporter.kindOf("user_led_n"));
        assertEquals(ResourceKind.BUTTON, LitexImporter.kindOf("user_btn"));
        assertEquals(ResourceKind.SWITCH, LitexImporter.kindOf("user_dip_sw"));
        assertEquals(ResourceKind.SEVEN_SEGMENT, LitexImporter.kindOf("seven_seg"));
        assertEquals(ResourceKind.OTHER, LitexImporter.kindOf("ddram"));
        assertEquals(ResourceKind.OTHER, LitexImporter.kindOf("spiflash"), "la flash no es un SPI de usuario");
    }

    @Test
    void separaPartsDeVariosFabricantes() {
        assertEquals(new PartSplit("xc7a35ti", "csg324", "-1l", "artix-7"), PartSplit.of("xilinx", "xc7a35ticsg324-1L", null));
        assertEquals(new PartSplit("xc7z020", "clg400", "-1", "zynq-7000"), PartSplit.of("xilinx", "xc7z020clg400-1", null));
        assertEquals(new PartSplit("xczu3eg", "sbva484", "-1-e", "zynq-ultrascale+"),
                PartSplit.of("xilinx", "xczu3eg-sbva484-1-e", null));
        assertEquals(new PartSplit("LFE5UM5G-85F", "BG381", "8", "ecp5"), PartSplit.of("lattice", "LFE5UM5G-85F-8BG381C", null));
        assertEquals("10M50DAF484C7G", PartSplit.of("altera", "10M50DAF484C7G", null).device());
    }

    @Test
    void lectorDePython() {
        Py.Module m = Py.parse("""
                # comentario
                _io = [
                    ("a", 0, Pins("A1 "
                                  "A2"), IOStandard("X")),  # dos trozos en dos líneas
                ] + _extra
                _d = {"k": f"pre-{v}-post"}[key]
                _c = [x for x in range(3)]
                long = 1e9/\\
                    125e6
                """);
        Py.Seq io = assertInstanceOf(Py.Seq.class, ((Py.Bin) m.global("_io").value()).left());
        Py.Seq entry = (Py.Seq) io.items().getFirst();
        Py.Call pins = (Py.Call) entry.items().get(2);
        Py.Str s = (Py.Str) pins.args().getFirst();
        assertEquals("A1 A2", s.text());
        assertEquals(List.of(3, 4), s.lines());
        assertInstanceOf(Py.Sub.class, m.global("_d").value());
        assertInstanceOf(Py.Opaque.class, m.global("_c").value());
        Py.Bin div = assertInstanceOf(Py.Bin.class, m.global("long").value());
        assertEquals("/", div.op());
    }
}
