package com.vhdllearn.vhdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ConstEvalTest {

    private static final Map<String, Long> VARS = Map.of("width", 8L, "n", 3L);

    private static long eval(String s) throws ConstEval.Failure {
        return ConstEval.eval(s, VARS::get);
    }

    @Test
    void precedenciaDeVhdl() throws Exception {
        assertEquals(7, eval("WIDTH-1"));
        assertEquals(14, eval("2 + 3 * 4"));
        assertEquals(20, eval("(2 + 3) * 4"));
        assertEquals(256, eval("2**WIDTH"));
        assertEquals(15, eval("2**(N+1) - 1"));
        assertEquals(-5, eval("-WIDTH + 3"));
        assertEquals(4, eval("abs (1 - 5)"));
    }

    @Test
    void literales() throws Exception {
        assertEquals(1_000_000, eval("1_000_000"));
        assertEquals(255, eval("16#FF#"));
        assertEquals(5, eval("2#101#"));
        assertEquals(1000, eval("1e3"));
    }

    @Test
    void divisionYModuloComoVhdl() throws Exception {
        // valores comprobados con GHDL 6.0.0 (integer'image)
        assertEquals(-2, eval("(-7) / 3"));        // trunca hacia cero
        assertEquals(-1, eval("(-7) rem 3"));      // signo del dividendo
        assertEquals(2, eval("(-7) mod 3"));       // signo del divisor
        assertEquals(-2, eval("7 mod (-3)"));
        assertEquals(-1, eval("-7 mod 3"), "el signo tiene menos precedencia que mod: -(7 mod 3)");
    }

    @Test
    void rechazaLoQueNoEntiende() {
        ConstEval.Failure f = assertThrows(ConstEval.Failure.class, () -> eval("C_PKG - 1"));
        assertTrue(f.getMessage().contains("C_PKG"), f.getMessage());
        assertThrows(ConstEval.Failure.class, () -> eval("f(3)"));
        assertThrows(ConstEval.Failure.class, () -> eval("x'length"));
        assertThrows(ConstEval.Failure.class, () -> eval("1.5"));
        assertThrows(ConstEval.Failure.class, () -> eval("4 / 0"));
        assertThrows(ConstEval.Failure.class, () -> eval("2**70"));
        assertThrows(ConstEval.Failure.class, () -> eval("3 3"));
        assertThrows(ConstEval.Failure.class, () -> eval("(3"));
        assertThrows(ConstEval.Failure.class, () -> eval(""));
    }
}
