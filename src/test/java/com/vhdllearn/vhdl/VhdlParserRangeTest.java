package com.vhdllearn.vhdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.vhdl.Design.Decl;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Hito 2 de UFBR: rangos, genéricos y compatibilidad con lo que ya usaba la GUI. */
class VhdlParserRangeTest {

    private static Decl port(Design d, String name) {
        return d.ports.stream().filter(p -> p.key().equals(name)).findFirst().orElseThrow();
    }

    private static Decl signal(Design d, String name) {
        return d.signals.stream().filter(p -> p.key().equals(name)).findFirst().orElseThrow();
    }

    private static final String CONTADOR = """
            library ieee; use ieee.std_logic_1164.all; use ieee.numeric_std.all;
            entity contador is
              generic (WIDTH : integer := 8; DEPTH : natural := 2**4; NAME : string := "x");
              port (clk, rst : in std_logic;
                    q   : out std_logic_vector(WIDTH-1 downto 0);
                    u   : buffer ieee.numeric_std.unsigned(0 to DEPTH-1);
                    n   : in integer range 0 to 15);
            end entity;
            architecture rtl of contador is
              constant HALF : integer := WIDTH / 2;
              signal r : unsigned(HALF-1 downto 0);
              signal t : std_logic_vector(q'range);
              signal v : std_logic_vector(q'length*2 - 1 downto 0);
            begin
              q <= std_logic_vector(resize(r, WIDTH));
            end architecture;
            """;

    @Test
    void rangosConGenericosYConstantes() {
        Design d = VhdlParser.parse(CONTADOR);
        assertEquals(List.of(), d.messages);

        Decl q = port(d, "q");
        assertEquals("std_logic_vector", q.type());
        assertEquals(new Design.Range(7, 0, true), q.range());
        assertEquals(8, q.range().width());
        assertEquals("WIDTH - 1 downto 0", q.rangeText());

        Decl u = port(d, "u");
        assertEquals("unsigned", u.type());
        assertEquals(new Design.Range(0, 15, false), u.range());
        assertEquals(0, u.range().msb());
        assertEquals(15, u.range().lsb());

        assertNull(port(d, "clk").range());
        assertEquals("std_logic", port(d, "clk").type());
        assertNull(port(d, "n").range(), "integer range no es un vector");
        assertEquals("0 to 15", port(d, "n").rangeText());

        assertEquals(new Design.Range(3, 0, true), signal(d, "r").range());
        assertEquals(new Design.Range(7, 0, true), signal(d, "t").range());
        assertEquals(new Design.Range(15, 0, true), signal(d, "v").range());
    }

    @Test
    void genericos() {
        Design d = VhdlParser.parse(CONTADOR);
        assertEquals(List.of("width", "depth", "name"), List.copyOf(d.generics.keySet()));
        assertEquals(8L, d.generics.get("width").value());
        assertEquals(16L, d.generics.get("depth").value());
        assertNull(d.generics.get("name").value());
        assertEquals("\"x\"", d.generics.get("name").defaultText());
        assertNull(d.generics.get("name").problem(), "un string no tiene que ser entero");
        assertEquals(3, d.generics.get("width").line());
        assertEquals(2, d.entityLine);
        assertEquals(8, d.entityEndLine);
    }

    @Test
    void genericoSinValorPorDefecto() {
        Design d = VhdlParser.parse("""
                entity e is
                  generic (W : positive);
                  port (x : in bit_vector(W-1 downto 0));
                end;
                """);
        Decl x = port(d, "x");
        assertNull(x.range());
        assertTrue(x.rangeProblem().contains("no tiene valor por defecto"), x.rangeProblem());
        assertTrue(d.messages.isEmpty(), "la GUI no recibe avisos nuevos: " + d.messages);
    }

    @Test
    void constanteDePaqueteNoSeAdivina() {
        Design d = VhdlParser.parse("""
                use work.cfg.all;
                entity e is port (x : in std_logic_vector(C_W-1 downto 0)); end;
                """);
        Decl x = port(d, "x");
        assertNull(x.range());
        assertTrue(x.rangeProblem().contains("C_W"), x.rangeProblem());
        assertTrue(x.bus());
    }

    @Test
    void unPuertoNoPuedeUsarElRangoDeOtro() {
        Design d = VhdlParser.parse("""
                entity e is port (a : in bit_vector(3 downto 0); b : out bit_vector(a'range)); end;
                """);
        assertNull(port(d, "b").range());
        assertTrue(port(d, "b").rangeProblem().contains("otro puerto"), port(d, "b").rangeProblem());
    }

    @Test
    void reverseRangeYRangoNulo() {
        Design d = VhdlParser.parse("""
                entity e is port (a : in bit_vector(3 downto 0); z : in bit_vector(0 downto 1)); end;
                architecture x of e is
                  signal b : bit_vector(a'reverse_range);
                begin
                end;
                """);
        assertEquals(new Design.Range(0, 3, false), signal(d, "b").range());
        assertEquals(0, port(d, "z").range().width());
    }

    @Test
    void indicesDeMsbALsb() {
        assertEquals(List.of(3L, 2L, 1L, 0L), toList(new Design.Range(3, 0, true).indices()));
        assertEquals(List.of(0L, 1L, 2L), toList(new Design.Range(0, 2, false).indices()));
        assertEquals("7 downto 0", new Design.Range(7, 0, true).toString());
    }

    private static List<Long> toList(long[] a) {
        return java.util.Arrays.stream(a).boxed().toList();
    }

    @Test
    void laMarcaBusNoCambia() {
        Design d = VhdlParser.parse("""
                entity e is port (a : in std_logic; b : in std_ulogic; c : in bit; d : in boolean;
                                  v : in std_logic_vector(0 downto 0); i : in integer; t : in my_t); end;
                """);
        assertFalse(port(d, "a").bus());
        assertFalse(port(d, "b").bus());
        assertFalse(port(d, "c").bus());
        assertFalse(port(d, "d").bus());
        assertTrue(port(d, "v").bus());
        assertTrue(port(d, "i").bus());
        assertTrue(port(d, "t").bus());
    }

    @Test
    void listaDeGenericosRaraNoRompeLosPuertos() {
        Design d = VhdlParser.parse("""
                entity e is
                  generic (type T; N : integer := 4);
                  port (x : in bit_vector(3 downto 0));
                end;
                """);
        assertTrue(d.messages.isEmpty(), d.messages.toString());
        assertEquals(1, d.notes.size(), d.notes.toString());
        assertEquals(new Design.Range(3, 0, true), port(d, "x").range());
    }

    @Test
    void lasLineasDeLosErroresSiguenAhi() {
        Design d = VhdlParser.parse("""
                entity e is
                  port (a : in bit;
                        b out bit);
                end;
                """);
        assertTrue(d.messages.stream().anyMatch(m -> m.error() && m.line() == 3), d.messages.toString());
    }
}
