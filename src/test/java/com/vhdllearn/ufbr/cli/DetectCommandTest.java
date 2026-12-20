package com.vhdllearn.ufbr.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.BoardServiceTest;
import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code ufbr detect} con un openFPGALoader falso: un script que devuelve las
 * listas reales de v1.1.1 y una cadena JTAG con el formato de esa versión.
 */
class DetectCommandTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private static final UsbDevice CAM = new UsbDevice("3-7", 3, 2, "0408", "4033", "Quanta", "Camera", null, false);
    private static final UsbDevice HUB = new UsbDevice("usb1", 1, 1, "1d6b", "0002", "Linux", "xHCI", null, true);

    static final String DETECT_ZYNQ = "index 0:\\n\\tidcode   0x4ba00477\\n\\ttype     ARM cortex A9\\n\\tirlength 4\\n"
            + "index 1:\\n\\tidcode 0x3727093\\n\\tmanufacturer xilinx\\n\\tfamily zynq\\n\\tmodel  xc7z020\\n"
            + "\\tirlength 6\\n";
    static final String DETECT_A35 = "index 0:\\n\\tidcode 0x362d093\\n\\tmanufacturer xilinx\\n\\tfamily artix a7 35t\\n"
            + "\\tmodel  xc7a35\\n\\tirlength 6\\n";

    private Path fakeTool(Path dir) throws IOException {
        return fakeTool(dir, "printf '" + DETECT_ZYNQ + "'");
    }

    /** @param detect orden de shell que imita la salida de {@code --detect} */
    private Path fakeTool(Path dir, String detect) throws IOException {
        Path fx = Path.of("src/test/resources/ufbr/openfpgaloader").toAbsolutePath();
        Path s = dir.resolve("openFPGALoader");
        Files.writeString(s, """
                #!/bin/sh
                case "$*" in
                  *--list-cables*) cat %s/list-cables-v1.1.1.txt;;
                  *--list-boards*) cat %s/list-boards-v1.1.1.txt;;
                  *--list-fpga*) cat %s/list-fpga-v1.1.1.txt;;
                  *--detect*) %s;;
                esac
                """.formatted(fx, fx, fx, detect));
        Files.setPosixFilePermissions(s, PosixFilePermissions.fromString("rwxr-xr-x"));
        return s;
    }

    private int run(Path tmp, List<UsbDevice> devs, boolean tool, String... args) throws Exception {
        Optional<OpenFpgaLoader> t = tool ? Optional.of(new OpenFpgaLoader(fakeTool(tmp))) : Optional.empty();
        KnownProbes kp = new KnownProbes(tmp.resolve("probes.json"));
        return new DetectCommand(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8),
                dir -> BoardRepository.fromDirectory(Path.of("boards")), () -> devs, () -> t, () -> kp)
                .run(List.of(args));
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void listaYMarcaLosAdaptadoresJtag(@TempDir Path tmp) throws Exception {
        UsbDevice ftdi = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "S1", false);
        assertEquals(UfbrCli.EXIT_OK, run(tmp, List.of(HUB, CAM, ftdi), true));
        assertTrue(out().contains("adaptador JTAG (bus_blaster"), out());
        assertTrue(out().contains("digilent"), out());
        assertTrue(!out().contains("xHCI"), "los concentradores solo con --all");
        assertTrue(out().matches("(?s).*3:2\\s+0408:4033\\s+Camera \\(Quanta\\)\\s*\\n.*"), out());
    }

    @Test
    void reconoceLaPynqZ2(@TempDir Path tmp) throws Exception {
        Path dev = Files.createDirectories(tmp.resolve("dev/003"));
        Files.createFile(dev.resolve("007"));
        String old = System.getProperty("ufbr.usb.devroot");
        System.setProperty("ufbr.usb.devroot", tmp.resolve("dev").toString());
        try {
            UsbDevice ftdi = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "S1", false);
            assertEquals(UfbrCli.EXIT_OK, run(tmp, List.of(ftdi), true, "--busdev", "3:7", "--cable", "digilent"),
                    err());
            assertTrue(out().contains("$ openFPGALoader -c digilent --busdev-num 3:7 --detect"), out());
            assertTrue(out().contains("1: xc7z020 (xilinx zynq, 0x03727093)"), out());
            assertTrue(out().contains("procesador ARM"), out());
            // la base incluida tiene dos tarjetas con el xc7z020: no se elige ninguna
            assertTrue(out().contains("pynq-z2  PYNQ-Z2  (xc7z020clg400-1)"), out());
            assertTrue(out().contains("digilent-arty-z7-20  Arty Z7-20  (xc7z020clg400-1)"), out());
            assertTrue(out().contains("Es una de estas tarjetas — 2 tarjetas encajan con el chip"), out());
            assertTrue(out().contains("no se buscó en el catálogo de internet"), out());
        } finally {
            if (old == null) {
                System.clearProperty("ufbr.usb.devroot");
            } else {
                System.setProperty("ufbr.usb.devroot", old);
            }
        }
    }

    @Test
    void recuerdaYOlvidaElAdaptador(@TempDir Path tmp) throws Exception {
        Path dev = Files.createDirectories(tmp.resolve("dev/003"));
        Files.createFile(dev.resolve("007"));
        String old = System.getProperty("ufbr.usb.devroot");
        System.setProperty("ufbr.usb.devroot", tmp.resolve("dev").toString());
        try {
            UsbDevice ftdi = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "S1", false);
            assertEquals(UfbrCli.EXIT_OK, run(tmp, List.of(ftdi), true, "--busdev", "3:7", "--cable", "digilent"));
            assertTrue(out().contains("Para recordarla: ufbr detect --busdev 3:7 --cable digilent --remember <id>"),
                    out());

            // Una tarjeta que no lleva el chip de la cadena no se recuerda.
            assertEquals(UfbrCli.EXIT_FAILURE, run(tmp, List.of(ftdi), true, "--busdev", "3:7", "--cable", "digilent",
                    "--remember", "basys3"));
            assertTrue(err().contains("'basys3' no es una de las tarjetas candidatas para el chip [xc7z020]"), err());
            KnownProbes kp = new KnownProbes(tmp.resolve("probes.json"));
            assertTrue(kp.lookup(ftdi).isEmpty());

            assertEquals(UfbrCli.EXIT_OK, run(tmp, List.of(ftdi), true, "--busdev", "3:7", "--cable", "digilent",
                    "--remember", "pynq-z2"), err());
            assertTrue(out().contains("✔ Recordado: Adept (Digilent) (3:7) es una PYNQ-Z2 (pynq-z2), cable digilent."),
                    out());
            KnownProbes.Known k = new KnownProbes(tmp.resolve("probes.json")).lookup(ftdi).orElseThrow();
            assertEquals(new KnownProbes.Known("pynq-z2", "digilent", "0x03727093", "xc7z020", k.date()), k);
            assertEquals(UfbrCli.EXIT_OK, run(tmp, List.of(ftdi), true));
            assertTrue(out().contains("✔ reconocida: pynq-z2 (xc7z020)"), out());

            assertEquals(UfbrCli.EXIT_OK, run(tmp, List.of(ftdi), false, "--busdev", "3:7", "--forget"));
            assertTrue(out().contains("✔ Olvidado: Adept (Digilent) (3:7) ya no se asocia a pynq-z2"), out());
            assertTrue(new KnownProbes(tmp.resolve("probes.json")).lookup(ftdi).isEmpty());
            assertEquals(UfbrCli.EXIT_OK, run(tmp, List.of(ftdi), false, "--busdev", "3:7", "--forget"));
            assertTrue(out().contains("no estaba recordado"), out());
        } finally {
            if (old == null) {
                System.clearProperty("ufbr.usb.devroot");
            } else {
                System.setProperty("ufbr.usb.devroot", old);
            }
        }
    }

    @Test
    void rememberYForgetSoloConBusdev(@TempDir Path tmp) {
        assertThrows(Args.UsageException.class, () -> new DetectCommand(System.out, System.err,
                dir -> BoardRepository.fromDirectory(Path.of("boards")), List::of, Optional::empty,
                () -> new KnownProbes(tmp.resolve("p.json"))).run(List.of("--remember", "pynq-z2")));
        assertThrows(Args.UsageException.class, () -> new DetectCommand(System.out, System.err,
                dir -> BoardRepository.fromDirectory(Path.of("boards")), List::of, Optional::empty,
                () -> new KnownProbes(tmp.resolve("p.json"))).run(List.of("--busdev", "3:7", "--forget", "--remember",
                "x")));
    }

    @Test
    void sinPermisoNoEjecutaNada(@TempDir Path tmp) throws Exception {
        UsbDevice ftdi = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "S1", false);
        String old = System.getProperty("ufbr.usb.devroot");
        System.setProperty("ufbr.usb.devroot", tmp.resolve("no-existe").toString());
        try {
            assertEquals(UfbrCli.EXIT_FAILURE, run(tmp, List.of(ftdi), true, "--busdev", "3:7", "--cable", "digilent"));
            assertTrue(err().contains("regla udev"), err());
            assertTrue(out().isEmpty(), out());
        } finally {
            if (old == null) {
                System.clearProperty("ufbr.usb.devroot");
            } else {
                System.setProperty("ufbr.usb.devroot", old);
            }
        }
    }

    @Test
    void erroresDeUso(@TempDir Path tmp) throws Exception {
        UsbDevice ftdi = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "S1", false);
        Args.UsageException e = assertThrows(Args.UsageException.class,
                () -> run(tmp, List.of(ftdi), true, "--busdev", "3:7"));
        assertTrue(e.getMessage().contains("digilent"), "sugiere los cables que coinciden: " + e.getMessage());
        assertThrows(Args.UsageException.class, () -> run(tmp, List.of(ftdi), true, "--busdev", "3:7", "--cable", "nope"));
        assertThrows(Args.UsageException.class, () -> run(tmp, List.of(ftdi), true, "--cable", "digilent"));
        assertEquals(UfbrCli.EXIT_FAILURE, run(tmp, List.of(ftdi), true, "--busdev", "9:9", "--cable", "digilent"));
        assertEquals(UfbrCli.EXIT_FAILURE, run(tmp, List.of(ftdi), false, "--busdev", "3:7", "--cable", "digilent"));
    }

    @Test
    void siNoHayTarjetaInstaladaLaDescargaDeInternet(@TempDir Path tmp) throws Exception {
        Path dev = Files.createDirectories(tmp.resolve("dev/003"));
        Files.createFile(dev.resolve("007"));
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        String old = System.getProperty("ufbr.usb.devroot");
        System.setProperty("ufbr.usb.devroot", tmp.resolve("dev").toString());
        try {
            UsbDevice ftdi = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "S1", false);
            Optional<OpenFpgaLoader> t = Optional.of(new OpenFpgaLoader(fakeTool(tmp)));
            KnownProbes kp = new KnownProbes(tmp.resolve("probes.json"));
            int code = new DetectCommand(new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8),
                    dir -> svc.store().repository(), () -> List.of(ftdi), () -> t, () -> kp, offline -> svc)
                    .run(List.of("--busdev", "3:7", "--cable", "digilent"));
            assertEquals(UfbrCli.EXIT_OK, code, err());
            assertTrue(out().contains("Descargando tul-pynq-z2"), out());
            assertTrue(out().contains("tul-pynq-z2  tul pynq z2  (xc7z020clg400-1)"), out());
            assertTrue(svc.store().isInstalled("tul-pynq-z2"));
            assertFalse(svc.store().get("tul-pynq-z2").orElseThrow().keep(), "la descargó UFBR: no se mantiene");
        } finally {
            if (old == null) {
                System.clearProperty("ufbr.usb.devroot");
            } else {
                System.setProperty("ufbr.usb.devroot", old);
            }
        }
    }

    /** Ejecuta detect con un catálogo y una tabla de apio «de internet» falsos. */
    private int runOnline(Path tmp, BoardService svc, UsbDevice d, String detect, String... args) throws Exception {
        Path dev = Files.createDirectories(tmp.resolve("dev/" + String.format("%03d", d.bus())));
        Path node = dev.resolve(String.format("%03d", d.device()));
        if (!Files.exists(node)) {
            Files.createFile(node);
        }
        String old = System.getProperty("ufbr.usb.devroot");
        System.setProperty("ufbr.usb.devroot", tmp.resolve("dev").toString());
        try {
            Optional<OpenFpgaLoader> t = Optional.of(new OpenFpgaLoader(fakeTool(tmp, detect)));
            KnownProbes kp = new KnownProbes(tmp.resolve("probes.json"));
            return new DetectCommand(new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8),
                    dir -> svc.store().repository(), () -> List.of(d), () -> t, () -> kp, offline -> svc)
                    .run(List.of(args));
        } finally {
            if (old == null) {
                System.clearProperty("ufbr.usb.devroot");
            } else {
                System.setProperty("ufbr.usb.devroot", old);
            }
        }
    }

    @Test
    void elProductoDelUsbDesempataDosTarjetasConElMismoChip(@TempDir Path tmp) throws Exception {
        // Basys 3 y Arty A7-35 llevan xc7a35t; apio dice que la Basys 3 se presenta como «Digilent USB Device».
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        UsbDevice basys = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Digilent USB Device", "B1", false);
        assertEquals(UfbrCli.EXIT_OK, runOnline(tmp, svc, basys, "printf '" + DETECT_A35 + "'",
                "--busdev", "3:7", "--cable", "digilent"), err());
        assertTrue(out().contains("Es una de estas tarjetas — 2 tarjetas encajan con el chip; la más probable es"
                + " digilent-basys3"), out());
        assertTrue(out().contains("cumple «^Digilent USB Device*», el de basys3 [apio boards.jsonc:1099"), out());
        assertTrue(out().indexOf("  digilent-basys3") < out().indexOf("  digilent-arty-a7-35"), "primero la Basys 3");
        // de la Arty las tablas no dan la cadena de producto: no se elige sola ni se descarga nada
        assertFalse(svc.store().isInstalled("digilent-basys3"));
        assertFalse(svc.store().isInstalled("digilent-arty-a7-35"));
    }

    @Test
    void elUsbDescartaUnaTarjetaQueNoEncaja(@TempDir Path tmp) throws Exception {
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        UsbDevice adept = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Digilent Adept USB Device", "A1",
                false);
        assertEquals(UfbrCli.EXIT_OK, runOnline(tmp, svc, adept, "printf '" + DETECT_A35 + "'",
                "--busdev", "3:7", "--cable", "digilent"), err());
        assertTrue(out().contains("Es esta tarjeta: digilent-arty-a7-35 — de las 2 tarjetas con xc7a35, el USB"
                + " descarta las demás"), out());
        assertTrue(out().contains("Descartadas por el USB"), out());
        assertTrue(out().contains("no cumple «^Digilent USB Device*»"), out());
        // aun descartada, se puede recordar (con aviso) por si la tabla estuviera mal
        out.reset();
        assertEquals(UfbrCli.EXIT_OK, runOnline(tmp, svc, adept, "printf '" + DETECT_A35 + "'",
                "--busdev", "3:7", "--cable", "digilent", "--remember", "digilent-basys3"), err());
        assertTrue(out().contains("el USB no encaja con lo que las tablas dicen de digilent-basys3"), out());
    }

    @Test
    void sinChipLaIcebreakerSeReconocePorUsb(@TempDir Path tmp) throws Exception {
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        UsbDevice ib = new UsbDevice("3-2", 3, 9, "0403", "6010", "1BitSquared", "iCEBreaker V1.0e", "ib1", false);
        String fail = "echo 'JTAG init failed'; exit 1";
        assertEquals(UfbrCli.EXIT_OK, runOnline(tmp, svc, ib, fail, "--busdev", "3:9", "--cable", "ft2232"), err());
        assertTrue(out().contains("solo por el USB"), out());
        assertTrue(out().contains("Es esta tarjeta: icebreaker — el USB solo encaja con icebreaker"), out());
        assertTrue(svc.store().isInstalled("icebreaker"));

        out.reset();
        assertEquals(UfbrCli.EXIT_OK, runOnline(tmp, svc, ib, fail, "--busdev", "3:9", "--cable", "ft2232",
                "--remember", "icebreaker"), err());
        KnownProbes.Known k = new KnownProbes(tmp.resolve("probes.json")).lookup(ib).orElseThrow();
        assertEquals("icebreaker", k.board());
        assertEquals(null, k.idcode(), "sin IDCODE");
        assertEquals("ice40-up5k-sg48", k.model());
    }

    @Test
    void sinChipNiUsbConocidoFalla(@TempDir Path tmp) throws Exception {
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        UsbDevice x = new UsbDevice("3-1", 3, 7, "0403", "6010", "Acme", "Cosa", null, false);
        assertEquals(UfbrCli.EXIT_FAILURE, runOnline(tmp, svc, x, "echo 'JTAG init failed'; exit 1",
                "--busdev", "3:7", "--cable", "digilent"));
        assertTrue(err().contains("JTAG init failed"), err());
        assertTrue(out().contains("tampoco identifica la tarjeta"), out());
    }

    @Test
    void soloElChip(@TempDir Path tmp) throws Exception {
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        UsbDevice x = new UsbDevice("3-1", 3, 7, "0403", "6010", "Acme", "Cosa", null, false);
        String k7 = "printf 'index 0:\\n\\tidcode 0x3647093\\n\\tmanufacturer xilinx\\n\\tfamily kintex7\\n"
                + "\\tmodel  xc7k70t\\n\\tirlength 6\\n'";
        assertEquals(UfbrCli.EXIT_FAILURE, runOnline(tmp, svc, x, k7, "--busdev", "3:7", "--cable", "digilent"));
        assertTrue(out().contains("Solo sé el chip"), out());
        assertTrue(out().contains("ufbr synth <top.vhd> --part xc7k70t"), out());
    }

    @Test
    void laListaDiceQueTarjetaPareceElUsb(@TempDir Path tmp) throws Exception {
        BoardService svc = BoardService.at(tmp.resolve("data"), new BoardServiceTest.FakeNet());
        svc.usbTable().orElseThrow();      // queda guardada: listar no descarga nada
        UsbDevice ib = new UsbDevice("3-2", 3, 9, "0403", "6010", "1BitSquared", "iCEBreaker V1.0e", "ib1", false);
        assertEquals(UfbrCli.EXIT_OK, runOnline(tmp, svc, ib, "true"));
        assertTrue(out().contains("por USB puede ser iCEBreaker (apio)"), out());
    }
}
