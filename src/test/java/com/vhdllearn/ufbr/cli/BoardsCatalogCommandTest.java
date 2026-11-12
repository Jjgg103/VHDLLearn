package com.vhdllearn.ufbr.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.BoardServiceTest;
import com.vhdllearn.ufbr.tools.ToolInventory;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code ufbr boards search/install/keep/unkeep/prune/remove} y {@code map} con tarjetas descargadas. */
class BoardsCatalogCommandTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(BoardService svc, String... args) {
        out.reset();
        err.reset();
        ToolInventory inv = new ToolInventory(name -> Optional.empty(), false);
        return new UfbrCli(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), inv,
                dir -> dir.map(d -> BoardRepository.fromDirectory(Path.of(d))).orElseGet(svc::repository),
                noGhdl -> new HdlAnalyzer(Optional::empty), offline -> svc).run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    void buscarInstalarMantenerYBorrar(@TempDir Path tmp) {
        BoardService svc = BoardService.at(tmp, new BoardServiceTest.FakeNet());
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "search", "xc7a35"));
        assertTrue(out().contains("Descargando el catálogo"), out());
        assertTrue(out().contains("digilent-basys3"), out());
        assertTrue(out().contains("16 LED, 16 interruptores"), out());
        assertEquals(UfbrCli.EXIT_FAILURE, run(svc, "boards", "search", "nada-parecido"));

        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "install", "digilent-basys3", "icebreaker"));
        assertTrue(out().contains("✔ digilent-basys3 instalada"), out());
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "list"));
        assertTrue(out().matches("(?s).*digilent-basys3 .*descargada, se mantiene.*"), out());
        assertTrue(out().matches("(?s).*pynq-z2 .*incluida.*"), out());
        assertTrue(out().contains("Descargadas: 2"), out());

        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "unkeep", "icebreaker"));
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "prune"));
        assertTrue(out().contains("Desinstaladas: icebreaker"), out());
        assertFalse(svc.store().isInstalled("icebreaker"));

        assertEquals(UfbrCli.EXIT_FAILURE, run(svc, "boards", "remove", "pynq-z2"), "las incluidas no se desinstalan");
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "remove", "digilent-basys3"));
        assertTrue(svc.store().list().isEmpty());
    }

    @Test
    void lasRecordadasSeVenYNoSeBorranSolas(@TempDir Path tmp) {
        BoardService svc = BoardService.at(tmp, new BoardServiceTest.FakeNet(), () -> java.util.Set.of("icebreaker"));
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "install", "icebreaker"));
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "unkeep", "icebreaker"));
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "list"));
        assertTrue(out().matches("(?s).*icebreaker .*descargada, recordada.*"), out());
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "prune"));
        assertTrue(out().contains("todas las instaladas se mantienen o están recordadas"), out());
        assertTrue(svc.store().isInstalled("icebreaker"));
        // Desinstalarla a propósito sí se puede, con aviso.
        assertEquals(UfbrCli.EXIT_OK, run(svc, "boards", "remove", "icebreaker"));
        assertTrue(out().contains("Estaba recordada para un adaptador"), out());
        assertFalse(svc.store().isInstalled("icebreaker"));
    }

    @Test
    void mapDescargaLaTarjetaSiEstaEnElCatalogo(@TempDir Path tmp) throws Exception {
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        svc.catalogOrDownload();
        svc.install("icebreaker", false);
        Path f = tmp.resolve("top.vhd");
        Files.writeString(f, """
                library ieee;
                use ieee.std_logic_1164.all;
                entity top is
                    port (sw : in std_logic_vector(3 downto 0);
                          led : out std_logic_vector(3 downto 0));
                end entity;
                architecture rtl of top is
                begin
                    led <= sw;
                end architecture;
                """);
        assertEquals(UfbrCli.EXIT_OK, run(svc, "map", f.toString(), "--board", "digilent-basys3", "--no-ghdl"),
                err.toString(StandardCharsets.UTF_8));
        assertTrue(out().contains("Descargando la tarjeta digilent-basys3"), out());
        assertTrue(out().contains("Desinstaladas las tarjetas descargadas que ya no se usan: icebreaker"), out());
        assertTrue(out().contains("U16"), "led[0] va al pin U16 de la Basys 3: " + out());
        assertTrue(svc.store().isInstalled("digilent-basys3"));
    }
}
