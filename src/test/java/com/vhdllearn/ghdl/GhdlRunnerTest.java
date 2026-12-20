package com.vhdllearn.ghdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Comprueba la integración con GHDL; se omite si GHDL no está instalado. */
class GhdlRunnerTest {

    private static GhdlRunner ghdl;

    @BeforeAll
    static void locate() {
        Optional<GhdlRunner> r = GhdlRunner.locate();
        assumeTrue(r.isPresent(), "GHDL no está instalado");
        ghdl = r.get();
    }

    private static final String AND = """
            library ieee;
            use ieee.std_logic_1164.all;
            entity compuerta_and is
                port (a, b : in std_logic; y : out std_logic);
            end entity;
            architecture rtl of compuerta_and is
            begin
                y <= a and b;
            end architecture;
            """;

    @Test
    void versionEmpiezaPorGhdl() {
        assertTrue(ghdl.version().startsWith("GHDL"), ghdl.version());
    }

    @Test
    void codigoCorrectoPasaLaComprobacion() {
        GhdlRunner.Result r = ghdl.check(AND, GhdlRunner.Options.defaults());
        assertTrue(r.success(), r.log());
        assertEquals(0, r.errorCount());
    }

    @Test
    void errorDeSintaxisSeñalaLaLinea() {
        String roto = AND.replace("y <= a and b;", "y <= a and ;");
        GhdlRunner.Result r = ghdl.check(roto, GhdlRunner.Options.defaults());
        assertFalse(r.success());
        assertTrue(r.diagnostics().stream().anyMatch(d -> d.isError() && d.line() == 8), r.log());
    }
}
