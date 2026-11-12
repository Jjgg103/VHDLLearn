package com.vhdllearn.ufbr.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.backend.Backend;
import com.vhdllearn.ufbr.backend.Backends;
import com.vhdllearn.ufbr.backend.BuildPlan;
import com.vhdllearn.ufbr.backend.BuildRequest;
import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.tools.ToolInventory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code ufbr program} y {@code ufbr build --program} con un openFPGALoader falso:
 * da las listas reales de v1.1.1, la cadena de {@code chain.txt}, y al cargar apunta
 * sus argumentos en {@code calls.txt} e imprime la línea de DONE de {@code done.txt}.
 */
class ProgramCommandTest {

    /** Adaptador Digilent (FT2232H): coincide con varios cables de openFPGALoader. */
    private static final UsbDevice FTDI = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "S1", false);
    private static final UsbDevice OTHER = new UsbDevice("3-2", 3, 8, "0403", "6010", "Digilent", "Adept", "S2", false);

    private static final String ZYNQ = "index 0:\n\tidcode   0x4ba00477\n\ttype     ARM cortex A9\n\tirlength 4\n"
            + "index 1:\n\tidcode 0x3727093\n\tmanufacturer xilinx\n\tfamily zynq\n\tmodel  xc7z020\n\tirlength 6\n";
    private static final String ARTIX = "index 0:\n\tidcode 0x362d093\n\tmanufacturer xilinx\n\tfamily artix a7 35t\n"
            + "\tmodel  xc7a35\n\tirlength 6\n";

    @TempDir
    Path tmp;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private KnownProbes known;
    private String oldDevRoot;

    @BeforeEach
    void setUp() throws IOException {
        known = new KnownProbes(tmp.resolve("probes.json"));
        Files.writeString(tmp.resolve("chain.txt"), ZYNQ);
        Files.writeString(tmp.resolve("done.txt"), "ir: 1 isc_done 1 isc_ena 0 init 1 done 1\n");
        // Nodos USB escribibles, como con la regla udev.
        Files.createDirectories(tmp.resolve("dev/003"));
        Files.writeString(tmp.resolve("dev/003/007"), "");
        Files.writeString(tmp.resolve("dev/003/008"), "");
        oldDevRoot = System.getProperty("ufbr.usb.devroot");
        System.setProperty("ufbr.usb.devroot", tmp.resolve("dev").toString());
    }

    @AfterEach
    void tearDown() {
        if (oldDevRoot == null) {
            System.clearProperty("ufbr.usb.devroot");
        } else {
            System.setProperty("ufbr.usb.devroot", oldDevRoot);
        }
    }

    private Path fakeTool() throws IOException {
        Path fx = Path.of("src/test/resources/ufbr/openfpgaloader").toAbsolutePath();
        Path s = tmp.resolve("openFPGALoader");
        Files.writeString(s, """
                #!/bin/sh
                case "$*" in
                  *--list-cables*) cat %1$s/list-cables-v1.1.1.txt;;
                  *--detect*) cat %2$s/chain.txt;;
                  *) echo "$*" >> %2$s/calls.txt; echo 'Load SRAM: [====] 100.00%%'; cat %2$s/done.txt;;
                esac
                """.formatted(fx, tmp));
        Files.setPosixFilePermissions(s, PosixFilePermissions.fromString("rwxr-xr-x"));
        return s;
    }

    private Hardware hw(UsbDevice... devs) throws IOException {
        Optional<OpenFpgaLoader> t = Optional.of(new OpenFpgaLoader(fakeTool()));
        return new Hardware(() -> List.of(devs), () -> t, () -> known);
    }

    private int run(Hardware hw, String... args) {
        ToolInventory inv = new ToolInventory(n -> Optional.empty(), false);
        return new UfbrCli(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), inv,
                dir -> BoardRepository.fromDirectory(Path.of("boards"))).withHardware(hw).run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private List<String> calls() throws IOException {
        Path c = tmp.resolve("calls.txt");
        return Files.exists(c) ? Files.readAllLines(c) : List.of();
    }

    /** Un .bit con la cabecera de Xilinx para {@code part}. */
    static Path bit(Path dir, String part) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.writeBytes(new byte[]{0x00, 0x09, 0x0f, (byte) 0xf0, 0x0f, (byte) 0xf0, 0x0f, (byte) 0xf0, 0x0f,
                (byte) 0xf0, 0x00, 0x00, 0x01});
        String[] fields = {"top.frames;Generator=xc7frames2bit", part, "2026/11/12", "17:09:45"};
        for (int i = 0; i < fields.length; i++) {
            byte[] v = (fields[i] + "\0").getBytes(StandardCharsets.US_ASCII);
            b.write('a' + i);
            b.write(v.length >> 8);
            b.write(v.length & 0xff);
            b.writeBytes(v);
        }
        b.write('e');
        b.writeBytes(new byte[]{0, 0, 0, 4, (byte) 0xaa, (byte) 0x99, 0x55, 0x66});
        return Files.write(dir.resolve("top.bit"), b.toByteArray());
    }

    private void remember(UsbDevice d, String board) throws IOException {
        known.remember(d, new KnownProbes.Known(board, "digilent", "0x03727093", "xc7z020", "2026-11-12"));
    }

    @Test
    void cargaConElAdaptadorRecordadoYLaPosicionDeLaCadena() throws IOException {
        remember(FTDI, "pynq-z2");
        Path b = bit(tmp, "xc7z020clg400-1");
        assertEquals(UfbrCli.EXIT_OK, run(hw(FTDI), "program", b.toString(), "--board", "pynq-z2"), err());
        assertEquals(List.of("-c digilent --busdev-num 3:7 --index-chain 1 " + b), calls());
        assertTrue(out().contains("Bitstream: " + b + " (xc7z020clg400-1, 2026/11/12 17:09:45)"), out());
        assertTrue(out().contains("(recordado para pynq-z2)"), out());
        assertTrue(out().contains("→ FPGA en la posición 1"), out());
        assertTrue(err().contains("✔ Cargado en pynq-z2: la FPGA está configurada (DONE alto)"), err());
    }

    @Test
    void dryRunCompruebaSinCargar() throws IOException {
        remember(FTDI, "pynq-z2");
        Path b = bit(tmp, "xc7z020clg400-1");
        assertEquals(UfbrCli.EXIT_OK, run(hw(FTDI), "program", b.toString(), "-b", "pynq-z2", "--dry-run"), err());
        assertTrue(calls().isEmpty());
        assertTrue(out().contains("Se ejecutaría: openFPGALoader -c digilent --busdev-num 3:7 --index-chain 1"), out());
    }

    @Test
    void rechazaUnBitstreamDeOtroChip() throws IOException {
        remember(FTDI, "pynq-z2");
        Path b = bit(tmp, "xc7a35tcpg236-1");
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", b.toString(), "-b", "pynq-z2"));
        assertTrue(err().contains("el bitstream es para xc7a35tcpg236-1, pero pynq-z2 lleva un xc7z020clg400"), err());
        assertTrue(calls().isEmpty());
        // Otro encapsulado del mismo chip tampoco: los pines cambian.
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", bit(tmp, "xc7z020clg484-1").toString(),
                "-b", "pynq-z2"));
        // Vivado escribe a veces el part sin «xc».
        assertEquals(UfbrCli.EXIT_OK, run(hw(FTDI), "program", bit(tmp, "7z020clg400").toString(), "-b", "pynq-z2"),
                err());
    }

    @Test
    void rechazaSiLaCadenaNoTieneElChip() throws IOException {
        remember(FTDI, "pynq-z2");
        Files.writeString(tmp.resolve("chain.txt"), ARTIX);
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", bit(tmp, "xc7z020clg400-1").toString(),
                "-b", "pynq-z2"));
        assertTrue(err().contains("no tiene el chip de pynq-z2 (xc7z020)"), err());
        assertTrue(err().contains("0: xc7a35"), err());
        assertTrue(calls().isEmpty());
    }

    @Test
    void noUsaUnAdaptadorRecordadoComoOtraTarjeta() throws IOException {
        // Misma FPGA (xc7z020) pero otra tarjeta: la cadena JTAG no lo distinguiría.
        remember(FTDI, "digilent-pynq-z1");
        Path b = bit(tmp, "xc7z020clg400-1");
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", b.toString(), "-b", "pynq-z2"));
        assertTrue(err().contains("está recordado como digilent-pynq-z1, no como pynq-z2"), err());
        assertTrue(calls().isEmpty());
        // Pedido expresamente con --busdev, se carga con un aviso.
        assertEquals(UfbrCli.EXIT_OK, run(hw(FTDI), "program", b.toString(), "-b", "pynq-z2", "--busdev", "3:7"),
                err());
        assertTrue(out().contains("Aviso: 3:7 está recordado como digilent-pynq-z1"), out());
        assertEquals(1, calls().size());
    }

    @Test
    void sinRecordarHayQueElegirCableYAdaptador() throws IOException {
        Path b = bit(tmp, "xc7z020clg400-1");
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", b.toString(), "-b", "pynq-z2"));
        assertTrue(err().contains("0403:6010 puede ser varios cables de openFPGALoader"), err());
        assertTrue(err().contains("digilent"), err());
        assertEquals(UfbrCli.EXIT_OK, run(hw(FTDI), "program", b.toString(), "-b", "pynq-z2", "--cable", "digilent"),
                err());
        assertTrue(out().contains("(el único adaptador JTAG conectado)"), out());

        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI, OTHER), "program", b.toString(), "-b", "pynq-z2",
                "--cable", "digilent"));
        assertTrue(err().contains("hay 2 adaptadores JTAG conectados"), err());
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(), "program", b.toString(), "-b", "pynq-z2"));
        assertTrue(err().contains("no hay ninguna tarjeta conectada"), err());
    }

    @Test
    void doneBajoEsUnFallo() throws IOException {
        remember(FTDI, "pynq-z2");
        Files.writeString(tmp.resolve("done.txt"), "ir: 1 isc_done 0 isc_ena 0 init 1 done 0\n");
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", bit(tmp, "xc7z020clg400-1").toString(),
                "-b", "pynq-z2"));
        assertTrue(err().contains("La FPGA no arrancó (DONE bajo)"), err());
        assertFalse(err().contains("Load SRAM"), "la barra de progreso no se repite");
    }

    @Test
    void sinPermisoEnElNodoUsb() throws IOException {
        remember(FTDI, "pynq-z2");
        Files.delete(tmp.resolve("dev/003/007"));
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", bit(tmp, "xc7z020clg400-1").toString(),
                "-b", "pynq-z2"));
        assertTrue(err().contains("regla udev"), err());
    }

    @Test
    void erroresDeUso() throws IOException {
        assertEquals(UfbrCli.EXIT_USAGE, run(hw(FTDI), "program", "x.bit"));
        assertEquals(UfbrCli.EXIT_FAILURE, run(hw(FTDI), "program", tmp.resolve("no.bit").toString(), "-b", "pynq-z2"));
        assertTrue(err().contains("no existe el bitstream"), err());
    }

    // ------------------------------------------------------------------- build --program

    /** Backend que "compila" copiando un .bit ya hecho. */
    private static Backends copying(Path bit, boolean ok) {
        Backend b = new Backend() {
            public String id() {
                return "sh";
            }

            public String description() {
                return "pruebas";
            }

            public Optional<String> unsupported(Board board) {
                return Optional.empty();
            }

            public List<String> requiredTools() {
                return List.of();
            }

            public BuildPlan plan(BuildRequest r) {
                String sh = ok ? "cp '" + bit + "' top.bit" : "exit 1";
                return new BuildPlan("sh", "x", r.outDir(), List.of(),
                        List.of(new BuildPlan.Step("Todo", List.of("/bin/sh", "-c", sh), "todo.log", 30)),
                        "top.bit", List.of());
            }
        };
        return new Backends(List.of(b), n -> Optional.empty());
    }

    private int build(Backends b, String... extra) throws IOException {
        Path f = Files.writeString(tmp.resolve("top.vhd"), """
                library ieee; use ieee.std_logic_1164.all;
                entity top is port (clk : in std_logic; led : out std_logic_vector(1 downto 0)); end;
                architecture a of top is begin led <= (others => clk); end;
                """);
        List<String> args = new java.util.ArrayList<>(List.of("build", f.toString(), "-b", "pynq-z2", "--no-ghdl",
                "--boards-dir", "boards", "-o", tmp.resolve("out").toString()));
        args.addAll(List.of(extra));
        ToolInventory inv = new ToolInventory(n -> Optional.empty(), false);
        return new UfbrCli(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8), inv)
                .withBackends(b).withHardware(hw(FTDI)).run(args.toArray(String[]::new));
    }

    @Test
    void buildProgramCargaElResultado() throws IOException {
        remember(FTDI, "pynq-z2");
        Path src = Files.createDirectories(tmp.resolve("hecho"));
        assertEquals(UfbrCli.EXIT_OK, build(copying(bit(src, "xc7z020clg400-1"), true), "--program"), err());
        assertEquals(List.of("-c digilent --busdev-num 3:7 --index-chain 1 " + tmp.resolve("out/top.bit")), calls());
        assertTrue(err().contains("✔ Cargado en pynq-z2"), err());
    }

    @Test
    void buildProgramNoCargaSiLaCompilacionFalla() throws IOException {
        remember(FTDI, "pynq-z2");
        assertEquals(UfbrCli.EXIT_FAILURE, build(copying(tmp, false), "--program"));
        assertTrue(err().contains("No se carga en la tarjeta"), err());
        assertTrue(calls().isEmpty());
        assertEquals(UfbrCli.EXIT_USAGE, build(copying(tmp, true), "--busdev", "3:7"));
    }
}
