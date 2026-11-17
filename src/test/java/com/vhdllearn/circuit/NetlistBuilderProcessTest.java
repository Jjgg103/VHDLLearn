package com.vhdllearn.circuit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.vhdl.Design;
import com.vhdllearn.vhdl.VhdlParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * El dibujo omite los {@code process}; las señales que se asignan dentro no deben
 * salir como «nunca se le asigna un valor» (aviso falso visto el 2026-11-17).
 */
class NetlistBuilderProcessTest {

    private static List<String> messages(String src) {
        Design d = VhdlParser.parse(src);
        return NetlistBuilder.build(d).messages.stream().map(Design.Message::text).toList();
    }

    private static boolean has(List<String> m, String text) {
        return m.stream().anyMatch(x -> x.contains(text));
    }

    @Test
    void elEjemploDeSieteSegmentosNoDaElAvisoFalso() throws Exception {
        String src = Files.readString(Path.of("ejemplos/siete_segmentos/siete_seg.vhd"));
        List<String> m = messages(src);
        assertFalse(has(m, "nunca se le asigna"), m.toString());
        assertTrue(has(m, "La señal 'alto' se asigna dentro de un bloque que aún no se dibuja"), m.toString());
        Design d = VhdlParser.parse(src);
        assertEquals(List.of("cuenta", "alto"), List.copyOf(d.assignedInSkipped.keySet()));
    }

    @Test
    void salidaAsignadaSoloEnUnProcess() {
        List<String> m = messages("""
                library ieee; use ieee.std_logic_1164.all;
                entity r is port (clk, d : in std_logic; q : out std_logic_vector(1 downto 0)); end;
                architecture a of r is
                begin
                  process (clk) begin
                    if rising_edge(clk) then q(0) <= d; end if;
                  end process;
                end;
                """);
        assertFalse(has(m, "no tiene ninguna asignación"), m.toString());
        assertTrue(has(m, "La salida 'q' se asigna dentro de un bloque"), m.toString());
    }

    @Test
    void unaComparacionNoEsUnaAsignacion() {
        List<String> m = messages("""
                library ieee; use ieee.std_logic_1164.all; use ieee.numeric_std.all;
                entity c is port (clk : in std_logic; y, z : out std_logic); end;
                architecture a of c is
                  signal n, lim : unsigned(3 downto 0);
                  signal f : std_logic;
                begin
                  process (clk) begin
                    if rising_edge(clk) then
                      if n <= lim then f <= '1'; else f <= '0'; end if;
                    end if;
                  end process;
                  y <= f;
                  z <= n(0);
                end;
                """);
        assertTrue(has(m, "La señal 'n' se usa pero nunca se le asigna un valor."), m.toString());
        assertTrue(has(m, "La señal 'f' se asigna dentro de un bloque"), m.toString());
        assertFalse(has(m, "'f' se usa pero nunca"), m.toString());
    }

    @Test
    void sinProcessElAvisoSigue() {
        List<String> m = messages("""
                library ieee; use ieee.std_logic_1164.all;
                entity s is port (y : out std_logic); end;
                architecture a of s is
                  signal t : std_logic;
                begin
                  y <= t;
                end;
                """);
        assertTrue(has(m, "La señal 't' se usa pero nunca se le asigna un valor."), m.toString());
    }
}
