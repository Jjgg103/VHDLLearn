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

    private Path fakeTool(Path dir) throws IOException {
        Path fx = Path.of("src/test/resources/ufbr/openfpgaloader").toAbsolutePath();
        Path s = dir.resolve("openFPGALoader");
        Files.writeString(s, """
                #!/bin/sh
                case "$*" in
                  *--list-cables*) cat %s/list-cables-v1.1.1.txt;;
                  *--list-fpga*) cat %s/list-fpga-v1.1.1.txt;;
                  *--detect*) printf 'index 0:\\n\\tidcode   0x4ba00477\\n\\ttype     ARM cortex A9\\n\\tirlength 4\\nindex 1:\\n\\tidcode 0x3727093\\n\\tmanufacturer xilinx\\n\\tfamily zynq\\n\\tmodel  xc7z020\\n\\tirlength 6\\n';;
                esac
                """.formatted(fx, fx));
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
            assertTrue(out().contains("pynq-z2  PYNQ-Z2  (xc7z020clg400-1)"), out());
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
}
