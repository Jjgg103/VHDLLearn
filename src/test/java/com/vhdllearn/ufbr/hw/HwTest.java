package com.vhdllearn.ufbr.hw;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader.ChainDevice;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.Fpga;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HwTest {

    private static final Path FIXTURES = Path.of("src/test/resources/ufbr/openfpgaloader");

    /**
     * Salida de {@code --detect} con el formato de openFPGALoader v1.1.1
     * (src/main.cpp, líneas 409-421: {@code "\tidcode 0x%x"} sin ceros a la
     * izquierda para FPGAs, {@code "\tidcode   0x%x\n\ttype ..."} para otros) y los
     * IDCODE de --list-fpga (xc7z020) y de part.hpp (ARM cortex A9). No es una
     * captura de una placa real: no había ninguna conectada.
     */
    static final String DETECT_ZYNQ = """
            index 0:
            \tidcode   0x4ba00477
            \ttype     ARM cortex A9
            \tirlength 4
            index 1:
            \tidcode 0x3727093
            \tmanufacturer xilinx
            \tfamily zynq
            \tmodel  xc7z020
            \tirlength 6
            """;

    private static String fixture(String name) throws IOException {
        return Files.readString(FIXTURES.resolve(name), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------ openFPGALoader

    @Test
    void listaDeCablesReal() throws IOException {
        List<OpenFpgaLoader.Cable> c = OpenFpgaLoader.parseCables(fixture("list-cables-v1.1.1.txt"));
        assertEquals(53, c.size(), "las 53 filas de la tabla (sin la línea 'empty' ni la cabecera)");
        assertTrue(c.contains(new OpenFpgaLoader.Cable("digilent", "0403", "6010")));
        assertTrue(c.contains(new OpenFpgaLoader.Cable("digilent_hs2", "0403", "6014")));
        assertTrue(c.stream().noneMatch(x -> x.name().equals("cable") || x.name().equals("empty")));
        assertTrue(c.stream().filter(x -> x.vidPid().equals("0403:6010")).count() > 1,
                "el mismo FT2232 lo usan muchos cables: el VID:PID no basta para elegir");
    }

    @Test
    void listaDeFpgasRealConFamiliasConEspacios() throws IOException {
        Map<Long, OpenFpgaLoader.FpgaModel> f = OpenFpgaLoader.parseFpgas(fixture("list-fpga-v1.1.1.txt"));
        assertEquals(new OpenFpgaLoader.FpgaModel(0x03727093L, "xilinx", "zynq", "xc7z020"), f.get(0x03727093L));
        assertEquals(new OpenFpgaLoader.FpgaModel(0x0362d093L, "xilinx", "artix a7 35t", "xc7a35"), f.get(0x0362d093L));
        assertTrue(f.size() > 250, "son " + f.size());
    }

    @Test
    void cadenaJtagDeUnaZynq() {
        List<ChainDevice> chain = OpenFpgaLoader.parseDetect(DETECT_ZYNQ);
        assertEquals(2, chain.size());
        ChainDevice arm = chain.get(0);
        assertFalse(arm.isFpga());
        assertEquals("ARM cortex A9", arm.type());
        assertEquals(0x4ba00477L, arm.idcode());
        ChainDevice fpga = chain.get(1);
        assertTrue(fpga.isFpga());
        assertEquals("xc7z020", fpga.model());
        assertEquals(0x03727093L, fpga.idcode());
        assertTrue(fpga.describe().contains("0x03727093"), fpga.describe());
    }

    @Test
    void dispositivoQueOpenFpgaLoaderNoConoce() {
        List<ChainDevice> chain = OpenFpgaLoader.parseDetect("ruido\nindex 0:\nindex 1:\n\tidcode 0x3727093\n"
                + "\tmanufacturer xilinx\n\tfamily zynq\n\tmodel  xc7z020\n\tirlength 6\n");
        assertEquals(2, chain.size());
        assertNull(chain.get(0).idcode());
        assertFalse(chain.get(0).isFpga());
        assertTrue(chain.get(0).describe().contains("no conoce"));
        assertTrue(OpenFpgaLoader.parseDetect("unable to open ftdi device: -4 (usb_open() failed)").isEmpty());
    }

    // ------------------------------------------------------------ USB

    private static void device(Path root, String name, String... kv) throws IOException {
        Path d = Files.createDirectories(root.resolve(name));
        for (int i = 0; i < kv.length; i += 2) {
            Files.writeString(d.resolve(kv[i]), kv[i + 1] + "\n");
        }
    }

    @Test
    void escaneoDeSysfs(@TempDir Path sys) throws IOException {
        device(sys, "3-1", "idVendor", "0403", "idProduct", "6010", "busnum", "3", "devnum", "7",
                "manufacturer", "Digilent", "product", "Digilent Adept USB Device", "serial", "210251A08870",
                "bDeviceClass", "00");
        device(sys, "usb1", "idVendor", "1d6b", "idProduct", "0002", "busnum", "1", "devnum", "1",
                "bDeviceClass", "09");
        device(sys, "3-1:1.0", "bInterfaceClass", "ff");                    // interfaz: se ignora
        device(sys, "2-4", "idVendor", "ABCD", "idProduct", "12EF", "busnum", "2", "devnum", "x");   // corrupto
        List<UsbDevice> l = UsbScanner.scan(sys);
        assertEquals(List.of("usb1", "3-1"), l.stream().map(UsbDevice::sysName).toList());
        UsbDevice d = l.get(1);
        assertEquals("0403:6010", d.vidPid());
        assertEquals("3:7", d.busDev());
        assertEquals("Digilent Adept USB Device", d.label());
        assertEquals("0403:6010#210251A08870", d.key());
        assertTrue(d.devNode().toString().endsWith("/003/007"));
        assertTrue(l.get(0).hub());
        assertTrue(UsbScanner.scan(sys.resolve("no-existe")).isEmpty());
    }

    @Test
    void etiquetaYClaveSinSerie() {
        UsbDevice d = new UsbDevice("1-2", 1, 4, "0403", "6014", "FTDI", "FT232H", null, false);
        assertEquals("FT232H (FTDI)", d.label());
        assertEquals("0403:6014@1-2", d.key(), "sin serie se recuerda por el puerto");
        assertEquals("Dispositivo 1234:abcd",
                new UsbDevice("1-3", 1, 5, "1234", "abcd", null, null, null, false).label());
    }

    // ------------------------------------------------------------ reconocimiento

    private static Board fakeBoard(String id, String device) {
        Fact<String> u = Fact.unknown();
        return new Board(1, id, new Board.Info(Fact.documented(id.toUpperCase(), "prueba"), u, u),
                new Fpga(u, u, Fact.documented(device, "prueba"), u, u, Fact.documented(device + "x", "prueba")),
                List.of(), List.of(), List.of());
    }

    @Test
    void reconoceLaPynqZ2ConLaBaseReal() {
        BoardRecognizer.Recognition r = BoardRecognizer.recognize(OpenFpgaLoader.parseDetect(DETECT_ZYNQ),
                BoardRepository.fromDirectory(Path.of("boards")));
        // las dos tarjetas de la base con el xc7z020, exactas y con datos confiables
        assertEquals(List.of("digilent-arty-z7-20", "pynq-z2"), r.candidates().stream().map(c -> c.board().id()).toList());
        assertTrue(r.candidates().stream().allMatch(c -> c.exact() && c.trusted()));
        assertTrue(r.notes().stream().anyMatch(n -> n.contains("procesador ARM")), r.notes().toString());
    }

    @Test
    void variasTarjetasConElMismoChipNoSeEligen() {
        List<ChainDevice> chain = OpenFpgaLoader.parseDetect(DETECT_ZYNQ);
        BoardRecognizer.Recognition r = BoardRecognizer.recognize(chain,
                List.of(fakeBoard("a", "xc7z020"), fakeBoard("b", "xc7z020"), fakeBoard("c", "xc7a35t")));
        assertEquals(2, r.candidates().size());
        assertTrue(r.notes().stream().anyMatch(n -> n.contains("el USB puede desempatar")), r.notes().toString());
    }

    @Test
    void coincidenciaParcialYSinCoincidencia() {
        List<ChainDevice> artix = List.of(new ChainDevice(0, 0x0362d093L, "xilinx", "artix a7 35t", "xc7a35", null));
        BoardRecognizer.Recognition r = BoardRecognizer.recognize(artix, List.of(fakeBoard("basys", "xc7a35t")));
        assertEquals(1, r.candidates().size());
        assertFalse(r.candidates().getFirst().exact(), "xc7a35 ⊂ xc7a35t");

        BoardRecognizer.Recognition none = BoardRecognizer.recognize(artix, List.of(fakeBoard("z", "xc7z020")));
        assertTrue(none.candidates().isEmpty());
        assertTrue(none.notes().stream().anyMatch(n -> n.contains("Ninguna tarjeta instalada")), none.notes().toString());

        BoardRecognizer.Recognition empty = BoardRecognizer.recognize(List.of(), List.of(fakeBoard("z", "xc7z020")));
        assertTrue(empty.notes().getFirst().contains("No se leyó"));
    }

    // ------------------------------------------------------------ memoria

    @Test
    void recordarYOlvidar(@TempDir Path dir) throws IOException {
        Path f = dir.resolve("ufbr/probes.json");
        UsbDevice d = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "SER1", false);
        KnownProbes k = new KnownProbes(f);
        assertTrue(k.lookup(d).isEmpty());
        k.remember(d, new KnownProbes.Known("pynq-z2", "digilent", "0x03727093", "xc7z020", "2026-11-10"));
        assertTrue(Files.isRegularFile(f));

        // otra sesión: se lee del archivo; reconectado en otro bus/puerto sigue siendo el mismo
        UsbDevice moved = new UsbDevice("1-4", 1, 9, "0403", "6010", "Digilent", "Adept", "SER1", false);
        assertEquals("pynq-z2", new KnownProbes(f).lookup(moved).orElseThrow().board());
        UsbDevice other = new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Adept", "SER2", false);
        assertTrue(new KnownProbes(f).lookup(other).isEmpty(), "otro número de serie es otro adaptador");

        KnownProbes k2 = new KnownProbes(f);
        k2.forget(d);
        assertTrue(new KnownProbes(f).lookup(d).isEmpty());
    }

    @Test
    void archivoDanadoNoRompe(@TempDir Path dir) throws IOException {
        Path f = dir.resolve("probes.json");
        Files.writeString(f, "{ esto no es json");
        UsbDevice d = new UsbDevice("3-1", 3, 7, "0403", "6010", null, null, "S", false);
        KnownProbes k = new KnownProbes(f);
        assertTrue(k.lookup(d).isEmpty());
        k.remember(d, new KnownProbes.Known("pynq-z2", "digilent", null, "xc7z020", "2026-11-10"));
        assertEquals("pynq-z2", new KnownProbes(f).lookup(d).orElseThrow().board());
    }

    @Test
    void cabeceraDeUnBitstreamDeXilinx(@org.junit.jupiter.api.io.TempDir Path tmp) throws java.io.IOException {
        Path b = com.vhdllearn.ufbr.cli.ProgramCommandTestAccess.bit(tmp, "xc7z020clg400-1");
        XilinxBitstream h = XilinxBitstream.read(b).orElseThrow();
        assertEquals("xc7z020clg400-1", h.part());
        assertEquals("top.frames;Generator=xc7frames2bit", h.design());
        assertEquals("2026/11/12", h.date());
        assertEquals("17:09:45", h.time());
        assertTrue(XilinxBitstream.read(java.nio.file.Files.writeString(tmp.resolve("x.bin"), "hola")).isEmpty());
        assertTrue(XilinxBitstream.read(tmp.resolve("no-existe.bit")).isEmpty());
    }

    @Test
    void doneTrasCargar() {
        assertEquals(Boolean.TRUE, OpenFpgaLoader.parseDone("Load SRAM: 100%\nShift IR 35\nir: 1 isc_done 1 isc_ena 0 init 1 done 1\n"));
        assertEquals(Boolean.FALSE, OpenFpgaLoader.parseDone("ir: 1 isc_done 1 isc_ena 0 init 1 done 0"));
        assertEquals(null, OpenFpgaLoader.parseDone("Done\nisc_done 1"));
        assertEquals(List.of("ofl", "-c", "digilent", "--busdev-num", "3:7", "--index-chain", "1", "/x/top.bit"),
                OpenFpgaLoader.programCommand("ofl", new UsbDevice("3-1", 3, 7, "0403", "6010", null, null, null, false),
                        "digilent", 1, Path.of("/x/top.bit")));
    }
}
