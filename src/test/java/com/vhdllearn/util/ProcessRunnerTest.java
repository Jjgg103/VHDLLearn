package com.vhdllearn.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

@DisabledOnOs(OS.WINDOWS)
class ProcessRunnerTest {

    @Test
    void capturaSalidaYCodigo() {
        ProcessRunner.Result r = ProcessRunner.run(List.of("sh", "-c", "echo hola; echo error >&2; exit 3"), null, 10);
        assertEquals(3, r.exitCode());
        assertTrue(r.output().contains("hola"));
        assertTrue(r.output().contains("error"), "stderr se mezcla con stdout");
        assertFalse(r.ok());
    }

    @Test
    void detieneElProcesoAlAgotarElTiempo() {
        long t0 = System.nanoTime();
        ProcessRunner.Result r = ProcessRunner.run(List.of("sh", "-c", "sleep 30"), null, 1);
        assertTrue(r.timedOut());
        assertTrue((System.nanoTime() - t0) / 1e9 < 15, "no esperó los 30 s");
    }

    @Test
    void truncaSalidasEnormes() {
        ProcessRunner.Result r = ProcessRunner.run(List.of("sh", "-c", "yes x | head -c 100000"), null, 10, 1000);
        assertTrue(r.output().length() < 20_000);
        assertTrue(r.output().contains("salida truncada"));
    }

    @Test
    void informaSiNoSePuedeLanzar() {
        ProcessRunner.Result r = ProcessRunner.run(List.of("/no/existe/programa"), null, 5);
        assertNotNull(r.launchError());
        assertFalse(r.ok());
    }
}
