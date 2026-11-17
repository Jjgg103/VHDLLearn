package com.vhdllearn.ufbr.adapt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.vhdllearn.ghdl.GhdlRunner;
import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Tarjeta de prueba: PYNQ-Z2 (sysclk 125 MHz, sw 2, btn 4, led 4, led4/led5 RGB). */
class AdapterTest {

    private static Board pynq;
    private static final HdlAnalyzer NO_GHDL = new HdlAnalyzer(Optional::empty);

    @BeforeAll
    static void load() {
        BoardRepository.Entry e = BoardRepository.fromDirectory(Path.of("boards")).find("pynq-z2").orElseThrow();
        assertTrue(e.result().ok(), e.result().problems().toString());
        pynq = e.result().board().orElseThrow();
    }

    private static Adaptation adapt(String vhdl) {
        return Adaptation.run(vhdl, pynq, "top.vhd", NO_GHDL);
    }

    private static Map<String, String> pins(Mapping m) {
        return m.assignments().stream().collect(Collectors.toMap(Mapping.Assignment::bit,
                Mapping.Assignment::resource, (x, y) -> x, java.util.LinkedHashMap::new));
    }

    private static String report(Adaptation a) {
        return a.result().adapted() + "\n" + a.problems().stream().map(Problem::toString)
                .collect(Collectors.joining("\n"));
    }

    private static final String NOMBRES_PROPIOS = """
            library ieee;
            use ieee.std_logic_1164.all;
            use ieee.numeric_std.all;

            entity juego is
              port (
                reloj     : in  std_logic;
                pulsador  : in  std_logic;
                selector  : in  std_logic;
                luces     : out std_logic_vector(3 downto 0)
              );
            end entity;

            architecture rtl of juego is
              signal n : unsigned(3 downto 0) := (others => '0');
            begin
              process (reloj) begin
                if rising_edge(reloj) then
                  if pulsador = '1' then
                    n <= n + 1;
                  end if;
                end if;
              end process;
              luces <= std_logic_vector(n) when selector = '1' else (others => '0');
            end architecture;
            """;

    @Test
    void conectaPuertosConNombresPropios() {
        Adaptation a = adapt(NOMBRES_PROPIOS);
        assertTrue(a.ready(), report(a));
        String out = a.result().adapted();
        assertTrue(out.contains("reloj     : in  std_logic;  -- ufbr: resource=sysclk"), out);
        assertTrue(out.contains("pulsador  : in  std_logic;  -- ufbr: resource=btn[0]"), out);
        assertTrue(out.contains("selector  : in  std_logic;  -- ufbr: resource=sw[0]"), out);
        assertTrue(out.contains("-- ufbr: resource=led"), out);
        Map<String, String> p = pins(a.mapping());
        assertEquals("sysclk", p.get("reloj"));
        assertEquals("btn[0]", p.get("pulsador"));
        assertEquals("sw[0]", p.get("selector"));
        assertEquals("led[3]", p.get("luces[3]"));
        // la lógica no cambia
        assertTrue(out.contains("luces <= std_logic_vector(n) when selector = '1' else (others => '0');"));
    }

    @Test
    void adaptarDosVecesNoCambiaNada() {
        Adaptation a = adapt(NOMBRES_PROPIOS);
        Adaptation b = adapt(a.result().adapted());
        assertFalse(b.result().changed(), b.result().adapted());
        assertTrue(b.result().changes().isEmpty());
        assertTrue(b.ready());
    }

    @Test
    void loQueYaSeConectaNoSeToca() {
        String vhdl = """
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (clk : in std_logic; sw : in std_logic_vector(1 downto 0);
                        led : out std_logic_vector(3 downto 0));
                end;
                architecture a of top is begin led <= sw & sw; end;
                """;
        Adaptation a = adapt(vhdl);
        assertFalse(a.result().changed());
        assertTrue(a.ready(), report(a));
    }

    @Test
    void salidaMasAnchaQueLosLed() {
        String vhdl = """
                library ieee;
                use ieee.std_logic_1164.all;

                entity contador is
                  port (
                    clk  : in  std_logic;
                    leds : out std_logic_vector(11 downto 0)
                  );
                end entity;

                architecture rtl of contador is
                begin
                  leds <= "101001011100";
                end architecture;
                """;
        Adaptation a = adapt(vhdl);
        assertTrue(a.ready(), report(a));
        String out = a.result().adapted();
        // 4 LED + 2 RGB = 10 luces para 12 bits: se ven los 10 bajos
        assertTrue(out.contains("leds_placa : out std_logic_vector(9 downto 0)"), out);
        assertTrue(out.contains("signal leds : std_logic_vector(11 downto 0);"), out);
        assertTrue(out.contains("leds_placa <= leds(9 downto 0);"), out);
        // la asignación original sigue igual, ahora a la señal interna
        assertTrue(out.contains("  leds <= \"101001011100\";"), out);
        assertTrue(a.result().changes().stream().anyMatch(c -> c.kind() == Adapter.Kind.WIDTH
                && c.text().contains("leds(11 downto 10) no se ven")), a.result().changes().toString());
        Map<String, String> p = pins(a.mapping());
        assertEquals(10, p.keySet().stream().filter(k -> k.startsWith("leds_placa")).count());
        assertEquals("led[3]", p.get("leds_placa[3]"));
        assertTrue(p.get("leds_placa[4]").startsWith("led4."), p.toString());
    }

    @Test
    void entradaMasAnchaQueLosInterruptoresSeCompletaConCeros() {
        String vhdl = """
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (
                    interruptores : in std_logic_vector(3 downto 0);
                    led : out std_logic_vector(3 downto 0)
                  );
                end;
                architecture a of top is
                begin
                  led <= interruptores;
                end;
                """;
        Adaptation a = adapt(vhdl);
        assertTrue(a.ready(), report(a));
        String out = a.result().adapted();
        // sigue siendo un interruptor (no se pasa a los botones por faltar bits)
        assertTrue(out.contains("interruptores_placa : in std_logic_vector(1 downto 0);  -- ufbr: resource=sw"), out);
        assertTrue(out.contains("interruptores(1 downto 0) <= interruptores_placa;"), out);
        assertTrue(out.contains("interruptores(3 downto 2) <= (others => '0');"), out);
    }

    @Test
    void variosPuertosEnUnaDeclaracion() {
        String vhdl = """
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (
                    a, b : in std_logic;
                    y : out std_logic
                  );
                end;
                architecture r of top is begin y <= a and b; end;
                """;
        Adaptation a = adapt(vhdl);
        assertTrue(a.ready(), report(a));
        Map<String, String> p = pins(a.mapping());
        assertEquals("sw[0]", p.get("a"));
        assertEquals("sw[1]", p.get("b"));
        assertEquals("led[0]", p.get("y"));
    }

    @Test
    void indicesQueNoEmpiezanEnCero() {
        String vhdl = """
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (luz : out std_logic_vector(4 downto 1));
                end;
                architecture r of top is begin luz <= "1010"; end;
                """;
        Adaptation a = adapt(vhdl);
        assertTrue(a.ready(), report(a));
        Map<String, String> p = pins(a.mapping());
        assertEquals("led[0]", p.get("luz[1]"));
        assertEquals("led[3]", p.get("luz[4]"));
    }

    @Test
    void frecuenciaYCiclosDeOtroReloj() {
        String vhdl = """
                library ieee;
                use ieee.std_logic_1164.all;

                entity parpadeo is
                  generic (CLK_HZ : natural := 100_000_000);
                  port (
                    clk : in  std_logic;   -- 100 MHz
                    led : out std_logic
                  );
                end entity;

                architecture rtl of parpadeo is
                  constant MEDIO_SEGUNDO : natural := CLK_HZ / 2;
                  signal cuenta : natural range 0 to 49_999_999 := 0;
                  signal l : std_logic := '0';
                begin
                  process (clk) begin
                    if rising_edge(clk) then
                      if cuenta = 49_999_999 then
                        cuenta <= 0;
                        l <= not l;
                      else
                        cuenta <= cuenta + 1;
                      end if;
                    end if;
                  end process;
                  led <= l;
                end architecture;
                """;
        Adaptation a = adapt(vhdl);
        assertTrue(a.ready(), report(a));
        String out = a.result().adapted();
        assertTrue(out.contains("generic (CLK_HZ : natural := 125_000_000);"), out);
        assertTrue(out.contains("clk : in  std_logic;   -- 125 MHz"), out);
        assertTrue(out.contains("range 0 to 62_499_999"), out);
        assertTrue(out.contains("if cuenta = 62_499_999 then"), out);
        assertTrue(out.contains("CLK_HZ / 2"), out);
        assertTrue(a.result().changes().stream().anyMatch(c -> c.kind() == Adapter.Kind.CYCLES
                && c.text().contains("500 ms")), a.result().changes().toString());
    }

    @Test
    void frecuenciaSoloEnUnComentario() {
        String vhdl = """
                library ieee; use ieee.std_logic_1164.all;
                -- Pensado para una placa de 50 MHz
                entity top is
                  port (clk : in std_logic; led : out std_logic);
                end;
                architecture r of top is
                  constant TOPE : natural := 50000000;
                begin
                  led <= '1';
                end;
                """;
        Adaptation a = adapt(vhdl);
        assertTrue(a.result().adapted().contains("constant TOPE : natural := 125000000;"), a.result().adapted());
    }

    @Test
    void sinFrecuenciaConocidaSoloAvisa() {
        String vhdl = """
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (clk : in std_logic; led : out std_logic);
                end;
                architecture r of top is
                  constant TOPE : natural := 50_000_000;
                begin
                  led <= '1';
                end;
                """;
        Adaptation a = adapt(vhdl);
        assertTrue(a.result().adapted().contains("constant TOPE : natural := 50_000_000;"), a.result().adapted());
        assertTrue(a.result().changes().stream().noneMatch(c -> c.kind() == Adapter.Kind.CYCLES));
        assertTrue(a.problems().stream().anyMatch(p -> p.message().contains("no se sabe para qué reloj")),
                a.problems().toString());
    }

    @Test
    void elEjemploDeLaPynqZ1EnUnaPynqZ2() throws Exception {
        // escrito para los 10 LED de la PYNQ-Z1 (4 + 2 RGB); la Z2 tiene 4 en 'led'
        String src = java.nio.file.Files.readString(Path.of("src/test/resources/ufbr/adapt/siete_seg.vhd"));
        Adaptation a = adapt(src);
        assertTrue(a.ready(), report(a));
        // los 6 bits que no caben en 'led' siguen por los LED RGB, sin renombrar el puerto
        assertEquals(java.util.Set.of(Adapter.Kind.CONNECTION),
                a.result().changes().stream().map(Adapter.Change::kind).collect(Collectors.toSet()));
        assertFalse(a.result().adapted().contains("led_placa"), a.result().adapted());
        Map<String, String> p = pins(a.mapping());
        assertEquals(10, p.size() - 7, p.toString());
        assertEquals("led[0]", p.get("led[0]"));
        assertTrue(p.get("led[4]").startsWith("led4.") && p.get("led[9]").startsWith("led5."), p.toString());
    }

    // ------------------------------------------------------- cambiar de tarjeta

    private static Board arty() {
        BoardRepository.Entry e = BoardRepository.fromDirectory(Path.of("boards")).find("digilent-arty-z7-20")
                .orElseThrow();
        return e.result().board().orElseThrow();
    }

    private static final String DOCE_LEDS = """
            library ieee;
            use ieee.std_logic_1164.all;

            entity contador is
              generic (CLK_HZ : natural := 100_000_000);
              port (
                reloj : in  std_logic;   -- 100 MHz
                leds  : out std_logic_vector(11 downto 0);
                a, b  : in  std_logic
              );
            end entity;

            architecture rtl of contador is
              signal cuenta : natural range 0 to 49_999_999 := 0;
            begin
              leds <= (others => a and b);
            end architecture;
            """;

    /** Adaptar a X y después a Y da lo mismo que adaptar el original a Y. */
    @Test
    void adaptarAOtraTarjetaPartesDelOriginal() throws Exception {
        Board z2 = pynq;
        Board z7 = arty();
        String siete = java.nio.file.Files.readString(Path.of("src/test/resources/ufbr/adapt/siete_seg.vhd"));
        for (String vhdl : new String[]{NOMBRES_PROPIOS, DOCE_LEDS, siete}) {
            for (Board[] xy : new Board[][]{{z2, z7}, {z7, z2}}) {
                Adaptation first = Adaptation.run(vhdl, xy[0], "top.vhd", NO_GHDL);
                Adaptation again = Adaptation.run(first.result().adapted(), xy[1], "top.vhd", NO_GHDL);
                Adaptation direct = Adaptation.run(vhdl, xy[1], "top.vhd", NO_GHDL);
                assertTrue(again.ready(), xy[0].id() + " → " + xy[1].id() + "\n" + report(again));
                assertEquals(direct.result().adapted(), again.result().adapted(),
                        xy[0].id() + " → " + xy[1].id());
            }
        }
    }

    @Test
    void seDeshaceElPuertoPlacaAnterior() {
        // 12 bits en la PYNQ-Z2 (4 LED + 2 RGB = 10): puerto leds_placa(9 downto 0)
        Adaptation z2 = adapt(DOCE_LEDS);
        assertTrue(z2.result().adapted().contains("leds_placa"), z2.result().adapted());
        // de vuelta a la misma tarjeta: no cambia nada
        Adaptation same = adapt(z2.result().adapted());
        assertFalse(same.result().changed(), same.result().adapted());
        // a la Arty: se deshace y se rehace, con una línea que lo explica
        Adaptation z7 = Adaptation.run(z2.result().adapted(), arty(), "top.vhd", NO_GHDL);
        assertTrue(z7.result().changes().stream().anyMatch(c -> c.text().contains("se deshace el puerto 'leds_placa'")),
                z7.result().changes().toString());
        assertFalse(z7.result().adapted().contains("pynq-z2"), z7.result().adapted());
        assertEquals(1, z7.result().adapted().split("signal leds ", -1).length - 1, z7.result().adapted());
    }

    @Test
    void anotacionesDeOtraTarjetaSeQuitan() throws Exception {
        // anotado para la PYNQ-Z1 de LiteX, que llama 'user_led' a sus 10 luces
        String siete = java.nio.file.Files.readString(Path.of("src/test/resources/ufbr/adapt/siete_seg.vhd"))
                .replace("led : out std_logic_vector(9 downto 0)",
                        "led : out std_logic_vector(9 downto 0)  -- ufbr: resource=user_led");
        Adaptation z2 = adapt(siete);
        assertTrue(z2.ready(), report(z2));
        assertTrue(z2.result().changes().stream().anyMatch(c -> c.text().contains("se quita su anotación")
                && c.text().contains("user_led no existe en pynq-z2")), z2.result().changes().toString());
        assertFalse(z2.result().adapted().contains("user_led"), z2.result().adapted());
        // y queda igual que adaptar el original sin anotar
        assertEquals(adapt(java.nio.file.Files.readString(Path.of("src/test/resources/ufbr/adapt/siete_seg.vhd")))
                .result().adapted(), z2.result().adapted());
    }

    @Test
    void unaAnotacionPropiaQueValeSeRespeta() {
        String vhdl = """
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (x : out std_logic);  -- ufbr: resource=led[2]
                end;
                architecture r of top is begin x <= '1'; end;
                """;
        Adaptation a = adapt(vhdl);
        assertFalse(a.result().changed(), a.result().adapted());
        assertEquals("led[2]", pins(a.mapping()).get("x"));
    }

    @Test
    void escalarCiclos() {
        BigInteger hundred = BigInteger.valueOf(100_000_000);
        BigInteger oneTwentyFive = BigInteger.valueOf(125_000_000);
        assertEquals(BigInteger.valueOf(62_499_999), Adapter.scale(BigInteger.valueOf(49_999_999), hundred, oneTwentyFive));
        assertEquals(BigInteger.valueOf(62_500_000), Adapter.scale(BigInteger.valueOf(50_000_000), hundred, oneTwentyFive));
        assertEquals("125_000_000", Adapter.intLiteral(oneTwentyFive, true));
    }

    @Test
    void conGhdlElResultadoEsVhdlValido() {
        assumeTrue(GhdlRunner.locate().isPresent(), "GHDL no está instalado");
        for (String vhdl : new String[]{NOMBRES_PROPIOS, """
                library ieee; use ieee.std_logic_1164.all;
                entity top is
                  port (clk : in std_logic; a, sel : in std_logic; leds : out std_logic_vector(7 downto 0);
                        teclas : in std_logic_vector(5 downto 0));
                end;
                architecture r of top is
                begin
                  leds <= teclas & a & sel;
                end;
                """}) {
            Adaptation a = Adaptation.run(vhdl, pynq, "top.vhd", new HdlAnalyzer());
            assertTrue(a.ready(), report(a));
        }
    }
}
