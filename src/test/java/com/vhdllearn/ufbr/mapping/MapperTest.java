package com.vhdllearn.ufbr.mapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Enums.ActiveLevel;
import com.vhdllearn.ufbr.model.Enums.Direction;
import com.vhdllearn.ufbr.model.Enums.Pull;
import com.vhdllearn.ufbr.model.Enums.ResourceKind;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.Fpga;
import com.vhdllearn.ufbr.model.PinSpec;
import com.vhdllearn.ufbr.model.Resource;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MapperTest {

    private static Board pynq;

    @BeforeAll
    static void load() {
        BoardRepository.Entry e = BoardRepository.fromDirectory(Path.of("boards")).find("pynq-z2").orElseThrow();
        assertTrue(e.result().ok(), e.result().problems().toString());
        pynq = e.result().board().orElseThrow();
    }

    private static Mapping map(String vhdl, Board b, boolean allowUnverified) {
        HdlAnalyzer.Analysis a = new HdlAnalyzer(Optional::empty).analyze(vhdl, "top.vhd");
        assertTrue(a.ok(), a.problems().toString());
        Annotation.Parsed ann = Annotation.parse(vhdl, "top.vhd");
        assertTrue(ann.problems().isEmpty(), ann.problems().toString());
        return Mapper.map(a.top().orElseThrow(), b, ann.annotations(), "top.vhd", new Mapper.Options(allowUnverified));
    }

    private static Mapping map(String vhdl) {
        return map(vhdl, pynq, false);
    }

    /** Entidad con la lista de puertos dada. */
    private static String entity(String ports) {
        return "library ieee; use ieee.std_logic_1164.all;\nentity top is\n  port (" + ports + "\n  );\nend;\n";
    }

    private static Map<String, String> pins(Mapping m) {
        return m.assignments().stream().collect(Collectors.toMap(Mapping.Assignment::bit,
                a -> a.resource() + "@" + a.pin().pin(), (x, y) -> x, java.util.LinkedHashMap::new));
    }

    private static String pinOf(String resource, int index) {
        return pynq.resource(resource).orElseThrow().pins().stream()
                .filter(p -> p.index() != null && p.index() == index).findFirst().orElseThrow().pin();
    }

    private static boolean error(Mapping m, String location, String text) {
        return m.problems().stream().anyMatch(p -> p.isError() && p.location().equals(location)
                && p.message().contains(text));
    }

    // ----------------------------------------------------------- convenciones

    @Test
    void convencionesBasicas() {
        Mapping m = map(entity("""
                clk : in std_logic;
                    sw : in std_logic_vector(1 downto 0);
                    led : out std_logic_vector(3 downto 0);
                    btn2 : in std_logic;
                    led5_g : out std_logic"""));
        assertTrue(m.ok(), m.problems().toString());
        Map<String, String> p = pins(m);
        assertEquals(List.of("clk", "sw[1]", "sw[0]", "led[3]", "led[2]", "led[1]", "led[0]", "btn2", "led5_g"),
                List.copyOf(p.keySet()));
        assertEquals("sysclk@" + pynq.clock("sysclk").orElseThrow().pin().pin(), p.get("clk"));
        assertEquals("led[0]@" + pinOf("led", 0), p.get("led[0]"));
        assertEquals("led[3]@" + pinOf("led", 3), p.get("led[3]"));
        assertEquals("btn[2]@" + pinOf("btn", 2), p.get("btn2"));
        assertTrue(p.get("led5_g").startsWith("led5.g@"));
        assertEquals(List.of("sysclk"), m.clocks().stream().map(Clock::id).toList());
        assertFalse(m.unverified());
        assertTrue(m.assignments().stream().allMatch(a -> a.origin() == Mapping.Origin.CONVENTION));
    }

    @Test
    void aliasesYGuionBajo() {
        Mapping m = map(entity("leds : out std_logic_vector(3 downto 0); switches : in std_logic_vector(1 downto 0); "
                + "led_1 : out std_logic"));
        // leds y led_1 comparten led[1]
        assertTrue(error(m, "top.vhd:3", "lo usarían a la vez"), m.problems().toString());
        Mapping m2 = map(entity("leds : out std_logic_vector(3 downto 0); switches : in std_logic_vector(1 downto 0)"));
        assertTrue(m2.ok(), m2.problems().toString());
        assertEquals("led[2]@" + pinOf("led", 2), pins(m2).get("leds[2]"));
    }

    @Test
    void vectorAscendenteYParcial() {
        Mapping m = map(entity("led : out std_logic_vector(0 to 1)"));
        assertTrue(m.ok(), m.problems().toString());
        assertEquals(List.of("led[0]", "led[1]"), List.copyOf(pins(m).keySet()));
        assertEquals("led[1]@" + pinOf("led", 1), pins(m).get("led[1]"));
        assertTrue(m.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.NOTE
                && p.message().contains("2 de los 4")), m.problems().toString());
    }

    @Test
    void vectorDeUnBit() {
        Mapping m = map(entity("led : out std_logic_vector(0 downto 0)"));
        assertTrue(m.ok(), m.problems().toString());
        assertEquals(List.of("led[0]"), List.copyOf(pins(m).keySet()));
    }

    // ------------------------------------------------------------ anotaciones

    @Test
    void anotaciones() {
        Mapping m = map("""
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (rojo : out std_logic;                -- ufbr: resource=led4.r
                        a    : out std_logic_vector(1 downto 0);
                        rgb  : out std_logic_vector(2 downto 0);
                        reloj : in std_logic);
                  -- ufbr: port=a resource=led
                  -- ufbr: port=rgb(2) resource=led5.r
                  -- ufbr: port=rgb(1) resource=led5.g
                  -- ufbr: port=rgb(0) resource=led5.b
                  -- ufbr: port=reloj resource=sysclk
                end;
                """, pynq, false);
        assertTrue(m.ok(), m.problems().toString());
        Map<String, String> p = pins(m);
        assertTrue(p.get("rojo").startsWith("led4.r@"));
        assertEquals("led[1]@" + pinOf("led", 1), p.get("a[1]"));
        assertTrue(p.get("rgb[2]").startsWith("led5.r@"));
        assertTrue(p.get("rgb[0]").startsWith("led5.b@"));
        assertTrue(p.get("reloj").startsWith("sysclk@"));
        assertTrue(m.assignments().stream().allMatch(a -> a.origin() == Mapping.Origin.ANNOTATION));
        assertEquals("línea 3", m.assignments().getFirst().why());
    }

    @Test
    void anotacionManda() {
        // sin anotación, 'led' iría a led; con ella, a jb
        Mapping m = map(entity("led : out std_logic_vector(1 downto 0)  -- ufbr: resource=jb"));
        assertTrue(m.ok(), m.problems().toString());
        assertTrue(pins(m).get("led[0]").startsWith("jb[0]@"));
    }

    @Test
    void erroresDeAnotacion() {
        String vhdl = """
                entity top is
                  port (a, b : out bit;   -- ufbr: resource=led[0]
                        c : out bit_vector(1 downto 0));
                  -- ufbr: port=nada resource=led
                  -- ufbr: port=c(5) resource=led[0]
                  -- ufbr: port=c(1) resource=led[1]
                  -- ufbr: port=c resource=led
                  -- ufbr: port=a resource=noexiste
                  -- ufbr: port=b resource=led[9]
                end;
                """;
        HdlAnalyzer.Analysis a = new HdlAnalyzer(Optional::empty).analyze(vhdl, "top.vhd");
        Mapping m = Mapper.map(a.top().orElseThrow(), pynq, Annotation.parse(vhdl, "top.vhd").annotations(),
                "top.vhd", new Mapper.Options(false));
        assertTrue(error(m, "top.vhd:2", "varios puertos (a, b)"), m.problems().toString());
        assertTrue(error(m, "top.vhd:4", "'nada', que no existe"), m.problems().toString());
        assertTrue(error(m, "top.vhd:5", "no tiene el bit 5"), m.problems().toString());
        assertTrue(error(m, "top.vhd:7", "entero y por bits"), m.problems().toString());
        assertTrue(error(m, "top.vhd:3", "faltan por anotar los bits c[0]"), m.problems().toString());
        assertTrue(error(m, "top.vhd:8", "no tiene ningún recurso ni reloj 'noexiste'"), m.problems().toString());
        assertTrue(error(m, "top.vhd:9", "no tiene el pin 9"), m.problems().toString());
    }

    @Test
    void sintaxisDeAnotacion() {
        Annotation.Parsed p = Annotation.parse("""
                -- ufbr: port=x pin=H16
                -- ufbr: port=x color=rojo resource=led
                -- ufbr: port=x
                -- UFBR: Port=Y Resource=LED[2]
                -- ufbr: port=z(3), resource=led4.r
                """, "t.vhd");
        assertEquals(3, p.problems().size(), p.problems().toString());
        assertTrue(p.problems().getFirst().message().contains("no se admite pin="));
        assertEquals(List.of(new Annotation("Y", null, "led[2]", 4), new Annotation("z", 3L, "led4.r", 5)),
                p.annotations());
    }

    // --------------------------------------------------------------- errores

    @Test
    void salidaSobreUnBotonEsError() {
        Mapping m = map(entity("btn : out std_logic_vector(3 downto 0)"));
        assertTrue(error(m, "top.vhd:3", "puede dañarlo"), m.problems().toString());
    }

    @Test
    void entradaSobreUnLedEsSoloAviso() {
        Mapping m = map(entity("led : in std_logic_vector(3 downto 0)"));
        assertTrue(m.ok(), m.problems().toString());
        assertTrue(m.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.WARNING));
    }

    @Test
    void indicesQueElRecursoNoTiene() {
        Mapping m = map(entity("led : out std_logic_vector(7 downto 4)"));
        assertTrue(error(m, "top.vhd:3", "usa índices que 'led' no tiene (7, 6, 5, 4)"), m.problems().toString());
    }

    @Test
    void anchosQueNoEncajan() {
        Mapping m = map(entity("led : out std_logic; sysclk : in std_logic_vector(1 downto 0); "
                + "led4 : out std_logic_vector(2 downto 0)"));
        assertTrue(error(m, "top.vhd:3", "'led' es de un bit y 'led' tiene 4"), m.problems().toString());
        assertTrue(error(m, "top.vhd:3", "el reloj sysclk es un solo pin"), m.problems().toString());
        assertTrue(error(m, "top.vhd:3", "'led4' es un recurso compuesto"), m.problems().toString());
    }

    @Test
    void relojDeSalidaEsError() {
        Mapping m = map(entity("clk : out std_logic"));
        assertTrue(error(m, "top.vhd:3", "debe ser de entrada"), m.problems().toString());
    }

    @Test
    void puertoDesconocidoSugiereCandidatos() {
        Mapping m = map(entity("foo : out std_logic_vector(3 downto 0)"));
        assertFalse(m.ok());
        assertTrue(error(m, "top.vhd:3", "no se sabe a qué conectar 'foo'"), m.problems().toString());
        assertTrue(error(m, "top.vhd:3", "led (4 bits)"), m.problems().toString());
        assertFalse(error(m, "top.vhd:3", "sw (2 bits)"), "sw es más estrecho y de entrada");
    }

    @Test
    void pmodYRaspberryPiCompartenPines() {
        Mapping m = map(entity("ja : inout std_logic_vector(7 downto 0); "
                + "rpio_04_r : inout std_logic"));
        assertTrue(m.problems().stream().anyMatch(p -> p.isError() && p.message().contains("lo usarían a la vez")
                && p.message().contains("ja[0]") && p.message().contains("rpio_04_r")), m.problems().toString());
    }

    @Test
    void hdmiTxNoEsConfiable() {
        String vhdl = entity("t : out std_logic  -- ufbr: resource=hdmi_tx_clk_p");
        Mapping strict = map(vhdl);
        assertFalse(strict.ok());
        assertTrue(error(strict, "top.vhd:3", "--allow-unverified"), strict.problems().toString());

        Mapping loose = map(vhdl, pynq, true);
        assertTrue(loose.ok(), loose.problems().toString());
        assertTrue(loose.unverified());
        assertTrue(loose.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.WARNING
                && p.message().contains("contradicción")), loose.problems().toString());
    }

    // ------------------------------------------------ tarjetas sintéticas

    private static PinSpec pin(Integer i, String sig, String name, Confidence c) {
        return new PinSpec(i, sig, name, "LVCMOS33", c, c == Confidence.UNKNOWN ? null : "prueba");
    }

    private static Clock clock(String id, String pin) {
        return new Clock(id, null, Fact.documented(100_000_000L, "prueba"), pin(null, null, pin, Confidence.DOCUMENTED));
    }

    private static Resource res(String id, ResourceKind k, Fact<Direction> dir, PinSpec... pins) {
        return new Resource(id, k, null, dir, Fact.<ActiveLevel>unknown(), Fact.<Pull>unknown(), List.of(pins));
    }

    private static Board board(List<Clock> clocks, Resource... rs) {
        Fact<String> u = Fact.unknown();
        return new Board(1, "prueba", new Board.Info(u, u, u), new Fpga(u, u, u, u, u, u), clocks, List.of(rs),
                List.of());
    }

    @Test
    void ambiguedades() {
        Board b = board(List.of(clock("clk_a", "A1"), clock("clk_b", "A2")),
                res("rgb0", ResourceKind.LED, Fact.documented(Direction.OUTPUT, "prueba"),
                        pin(0, null, "B1", Confidence.DOCUMENTED)),
                res("user_led", ResourceKind.LED, Fact.documented(Direction.OUTPUT, "prueba"),
                        pin(0, null, "B2", Confidence.DOCUMENTED)));
        Mapping m = map(entity("clk : in std_logic; leds : out std_logic_vector(0 downto 0)"), b, false);
        assertTrue(error(m, "top.vhd:3", "tiene varios (clk_a, clk_b)"), m.problems().toString());
        assertTrue(error(m, "top.vhd:3", "es ambiguo"), m.problems().toString());
    }

    @Test
    void direccionInferidaExigeAllowUnverified() {
        Board b = board(List.of(), res("led", ResourceKind.LED,
                new Fact<>(Direction.OUTPUT, Confidence.INFERRED, "por el encabezado ##LEDs"),
                pin(0, null, "C1", Confidence.DOCUMENTED)));
        String vhdl = entity("led : out std_logic_vector(0 downto 0)");
        assertTrue(error(map(vhdl, b, false), "top.vhd:3", "es inferred"));
        Mapping loose = map(vhdl, b, true);
        assertTrue(loose.ok());
        assertTrue(loose.unverified());
    }

    @Test
    void pinDesconocidoNuncaSeUsa() {
        Board b = board(List.of(), res("x", ResourceKind.GPIO, Fact.documented(Direction.INOUT, "prueba"),
                new PinSpec(null, null, null, null, Confidence.UNKNOWN, null)));
        Mapping m = map(entity("x : inout std_logic"), b, true);
        assertTrue(error(m, "top.vhd:3", "no se conoce el pin"), m.problems().toString());
    }

    @Test
    void tablaSoloConDatosConfiablesPorDefecto() {
        Mapping m = map(entity("clk : in std_logic; led : out std_logic_vector(3 downto 0)"));
        assertTrue(m.ok());
        assertTrue(m.assignments().stream().allMatch(a -> a.pin().trusted()));
        TopLevel.Port led = m.assignments().get(1).port();
        assertEquals("led", led.name());
    }
}
