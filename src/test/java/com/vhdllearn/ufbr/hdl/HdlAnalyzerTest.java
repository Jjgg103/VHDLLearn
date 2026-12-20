package com.vhdllearn.ufbr.hdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.vhdllearn.ghdl.GhdlRunner;
import com.vhdllearn.ufbr.board.Problem;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class HdlAnalyzerTest {

    private static final HdlAnalyzer SIN_GHDL = new HdlAnalyzer(Optional::empty);

    private static final String BLINKY = """
            library ieee;
            use ieee.std_logic_1164.all;
            use ieee.numeric_std.all;

            entity blinky is
              generic (N : natural := 27);
              port (
                sysclk : in  std_logic;
                btn    : in  std_logic_vector(3 downto 0);
                led    : out std_logic_vector(0 downto 0)
              );
            end entity;

            architecture rtl of blinky is
              signal cnt : unsigned(N-1 downto 0) := (others => '0');
            begin
              process (sysclk) begin
                if rising_edge(sysclk) then
                  cnt <= cnt + 1;
                end if;
              end process;
              led(0) <= cnt(N-1) and btn(0);
            end architecture;
            """;

    private static boolean has(HdlAnalyzer.Analysis a, Problem.Severity sev, String location, String text) {
        return a.problems().stream().anyMatch(p -> p.severity() == sev && p.location().equals(location)
                && p.message().contains(text));
    }

    @Test
    void entidadCorrecta() {
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze(BLINKY, "top.vhd");
        assertTrue(a.ok(), a.problems().toString());
        TopLevel t = a.top().orElseThrow();
        assertEquals("blinky", t.entity());
        assertEquals(5, t.line());
        assertEquals(List.of("sysclk", "btn", "led"), t.ports().stream().map(TopLevel.Port::name).toList());
        assertEquals(TopLevel.Direction.IN, t.port("SYSCLK").direction());
        assertEquals(1, t.port("sysclk").width());
        assertEquals(List.of("sysclk"), t.port("sysclk").bits());
        assertEquals(List.of("btn[3]", "btn[2]", "btn[1]", "btn[0]"), t.port("btn").bits());
        assertEquals(List.of("led[0]"), t.port("led").bits(), "un vector de 1 bit sigue siendo vector");
        assertEquals(27L, t.generics().getFirst().value());
        assertTrue(a.ghdlVersion().isEmpty());
        assertTrue(has(a, Problem.Severity.NOTE, "top.vhd", "no se validó con GHDL"));
    }

    @Test
    void bufferEsSalida() {
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze("entity e is port (q : buffer bit); end;", "e.vhd");
        assertEquals(TopLevel.Direction.OUT, a.top().orElseThrow().port("q").direction());
    }

    @Test
    void tiposQueNoVanAPines() {
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze("""
                library ieee; use ieee.std_logic_1164.all;
                entity e is
                  port (n : in integer range 0 to 15;
                        b : in boolean;
                        v : in std_logic_vector;
                        z : out std_logic_vector(0 downto 1);
                        ok : out std_logic);
                end;
                """, "e.vhd");
        assertFalse(a.ok());
        assertTrue(has(a, Problem.Severity.ERROR, "e.vhd:3", "'integer'"), a.problems().toString());
        assertTrue(has(a, Problem.Severity.ERROR, "e.vhd:4", "'boolean'"), a.problems().toString());
        assertTrue(has(a, Problem.Severity.ERROR, "e.vhd:5", "no tiene rango"), a.problems().toString());
        assertTrue(has(a, Problem.Severity.ERROR, "e.vhd:6", "rango nulo"), a.problems().toString());
        assertEquals(List.of("ok"), a.top().orElseThrow().ports().stream().map(TopLevel.Port::name).toList());
    }

    @Test
    void anchoQueDependeDeUnGenericoSinValor() {
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze("""
                entity e is
                  generic (W : positive);
                  port (x : in bit_vector(W-1 downto 0));
                end;
                """, "e.vhd");
        assertTrue(has(a, Problem.Severity.ERROR, "e.vhd:3", "no tiene valor por defecto"), a.problems().toString());
    }

    @Test
    void errorEnLaEntidadSiempreCuenta() {
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze("""
                entity e is
                  port (a : in bit;
                        b out bit);
                end;
                """, "e.vhd");
        assertFalse(a.ok());
        assertTrue(a.problems().stream().anyMatch(p -> p.isError() && p.location().equals("e.vhd:3")),
                a.problems().toString());
    }

    @Test
    void sinEntidad() {
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze("architecture a of x is begin end;", "e.vhd");
        assertTrue(a.top().isEmpty());
        assertFalse(a.ok());
    }

    @Test
    void sinGhdlLoQueNoEntiendeLaArquitecturaEsAviso() {
        // el analizador interno no entiende este 'if' suelto; sin GHDL no se sabe si es correcto
        String raro = BLINKY.replace("led(0) <= cnt(N-1) and btn(0);", "led(0) <= cnt(N-1) and btn(0);\n  ? ;");
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze(raro, "top.vhd");
        assertTrue(a.ok(), a.problems().toString());
        assertTrue(a.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.WARNING
                && p.message().contains("analizador interno")), a.problems().toString());
    }

    @Test
    void variasEntidades() {
        HdlAnalyzer.Analysis a = SIN_GHDL.analyze(BLINKY + "\nentity otra is port (x : in bit); end;\n", "top.vhd");
        assertEquals("blinky", a.top().orElseThrow().entity());
        assertTrue(has(a, Problem.Severity.NOTE, "top.vhd:5", "2 entidades"), a.problems().toString());
    }

    // ------------------------------------------------------------ con GHDL

    private static HdlAnalyzer conGhdl() {
        Optional<GhdlRunner> g = GhdlRunner.locate();
        assumeTrue(g.isPresent(), "GHDL no está instalado");
        return new HdlAnalyzer(() -> g);
    }

    @Test
    void ghdlValidaElCodigoCorrecto() {
        HdlAnalyzer.Analysis a = conGhdl().analyze(BLINKY, "top.vhd");
        assertTrue(a.ok(), a.problems().toString());
        assertTrue(a.ghdlVersion().orElseThrow().startsWith("GHDL"));
    }

    @Test
    void ghdlSeñalaElErrorDeLaArquitecturaConSuLinea() {
        String roto = BLINKY.replace("cnt <= cnt + 1;", "cnt <= cnt + ;");
        HdlAnalyzer.Analysis a = conGhdl().analyze(roto, "top.vhd");
        assertFalse(a.ok());
        assertTrue(a.problems().stream().anyMatch(p -> p.isError() && p.location().startsWith("top.vhd:19:")
                && p.message().endsWith("(GHDL)")), a.problems().toString());
    }

    @Test
    void ghdlRechazaUnPuertoConElRangoDeOtro() {
        HdlAnalyzer.Analysis a = conGhdl().analyze("""
                entity e is port (a : in bit_vector(3 downto 0); b : out bit_vector(a'range)); end;
                architecture x of e is begin b <= a; end;
                """, "e.vhd");
        assertFalse(a.ok());
        assertTrue(a.problems().stream().anyMatch(p -> p.isError() && p.message().contains("(GHDL)")),
                a.problems().toString());
    }
}
