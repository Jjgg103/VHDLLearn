package com.vhdllearn.ufbr.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChipSynthTest {

    @Test
    void familiaPorElNombreDelChip() {
        assertEquals("xc7", ChipSynth.family("xc7z020").id());
        assertEquals("xc7", ChipSynth.family("xc7a35t-CPG236-1").id());
        assertEquals("ice40", ChipSynth.family("ice40-up5k-sg48").id());
        assertEquals("ecp5", ChipSynth.family("LFE5U-25F-6BG256C").id());
        assertEquals("gowin", ChipSynth.family("GW1NR-LV9QN88PC6/I5").id());
        assertEquals("generic", ChipSynth.family("5CEBA4F23C7").id());
    }

    @Test
    void planSinYosysEsUnError(@TempDir Path tmp) {
        BuildPlan p = ChipSynth.plan("xc7z020", "top", tmp.resolve("mi top.vhd"), "x", tmp, n -> Optional.empty());
        assertFalse(p.ok());
        BuildPlan q = ChipSynth.plan("ice40up5k", "top", tmp.resolve("top.vhd"), "x", tmp,
                n -> Optional.of(Path.of("/opt/" + n)));
        assertTrue(q.ok(), q.problems().toString());
        String ys = q.files().get(1).content();
        assertTrue(ys.contains("ghdl --std=08 src/top.vhd -e top"), ys);
        assertTrue(ys.contains("synth_ice40 -top top"), ys);
        assertTrue(ys.contains("tee -q -o stat.txt stat"), ys);
    }

    /** Salida real de yosys 0.5x (oss-cad-suite 2026-09-15) y el formato anterior. */
    @Test
    void leeLaOcupacion(@TempDir Path tmp) throws Exception {
        Path a = tmp.resolve("a.txt");
        Files.writeString(a, """

                3. Printing statistics.

                === top ===

                        +----------Local Count, excluding submodules.
                        |\s
                       49 wires
                        2 ports
                       70 cells
                       22   SB_CARRY
                       24   SB_DFF
                       24   SB_LUT4
                """);
        ChipSynth.Cells c = ChipSynth.readStat(a).orElseThrow();
        assertEquals(70, c.total());
        assertEquals(3, c.byType().size());
        assertEquals("SB_DFF", c.byType().get(1)[0]);
        assertEquals("24", c.byType().get(1)[1]);

        Path b = tmp.resolve("b.txt");
        Files.writeString(b, """
                === top ===

                   Number of wires:                 49
                   Number of cells:                 37
                     BUFG                            1
                     FDRE                           24

                """);
        ChipSynth.Cells d = ChipSynth.readStat(b).orElseThrow();
        assertEquals(37, d.total());
        assertEquals("FDRE", d.byType().get(1)[0]);
        assertTrue(ChipSynth.readStat(tmp.resolve("no")).isEmpty());
    }
}
