package com.vhdllearn.ufbr.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader.ChainDevice;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Catálogo, instalación y limpieza de tarjetas, con un "internet" falso que
 * sirve las plataformas reales de {@code src/test/resources/ufbr/litex}.
 */
public class BoardServiceTest {

    static final String COMMIT = "38a18d082fddd6df3af18ce9584179635d611a41";
    static final Path FIX = Path.of("src/test/resources/ufbr/litex");
    /** {@code boards.jsonc} de apio-definitions en el commit comprobado. */
    public static final Path APIO = Path.of("src/test/resources/ufbr/apio/boards-2fd2c66.jsonc");

    /** Zip como el de GitHub: carpeta raíz con el commit y el commit en el comentario. */
    static byte[] repoZip() throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bos); Stream<Path> files = Files.list(FIX)) {
            z.setComment(COMMIT);
            for (Path f : files.filter(p -> p.toString().endsWith(".py")).sorted().toList()) {
                z.putNextEntry(new ZipEntry("litex-boards-" + COMMIT + "/litex_boards/platforms/" + f.getFileName()));
                z.write(Files.readAllBytes(f));
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry("litex-boards-" + COMMIT + "/litex_boards/platforms/__init__.py"));
            z.closeEntry();
        }
        return bos.toByteArray();
    }

    /** Internet falso; apunta qué se pidió. */
    public static final class FakeNet implements Fetcher {
        final List<URI> requests = new ArrayList<>();
        boolean tamper;

        @Override
        public byte[] get(URI uri, String accept) throws IOException {
            requests.add(uri);
            String u = uri.toString();
            if (u.startsWith("https://codeload.github.com/litex-hub/litex-boards/zip/")) {
                return repoZip();
            }
            String prefix = "https://raw.githubusercontent.com/litex-hub/litex-boards/" + COMMIT + "/litex_boards/platforms/";
            if (u.startsWith(prefix)) {
                byte[] b = Files.readAllBytes(FIX.resolve(u.substring(prefix.length())));
                if (tamper) {
                    b[b.length - 2] ^= 1;
                }
                return b;
            }
            if (u.equals(com.vhdllearn.ufbr.hw.ApioBoards.url().toString())) {
                return Files.readAllBytes(APIO);
            }
            throw new IOException("URL inesperada en la prueba: " + u);
        }
    }

    static ChainDevice fpga(String model) {
        return new ChainDevice(0, 0x1L, "xilinx", "x", model, null);
    }

    @Test
    void elCatalogoSeConstruyeConUnaSolaDescarga(@TempDir Path tmp) throws IOException {
        FakeNet net = new FakeNet();
        BoardService svc = BoardService.at(tmp, net);
        LitexCatalog c = svc.catalogOrDownload();
        assertEquals(1, net.requests.size(), "el commit sale del comentario del zip");
        assertEquals(COMMIT, c.commit());
        assertEquals(List.of("digilent-arty-a7-100", "digilent-arty-a7-35", "digilent-basys3", "icebreaker",
                "radiona-ulx3s-lfe5u-12f", "radiona-ulx3s-lfe5u-25f", "radiona-ulx3s-lfe5u-45f",
                "radiona-ulx3s-lfe5u-85f", "sipeed-tang-nano-9k", "tul-pynq-z2"),
                c.boards().stream().map(LitexCatalog.Entry::id).toList());
        assertTrue(c.boards().stream().allMatch(LitexCatalog.Entry::installable));
        assertTrue(Files.isRegularFile(tmp.resolve("catalog/litex-boards.json")));

        // se guarda: otra instancia no vuelve a descargar
        FakeNet net2 = new FakeNet();
        assertEquals(c, BoardService.at(tmp, net2).catalogOrDownload());
        assertTrue(net2.requests.isEmpty());

        assertEquals(List.of("digilent-arty-a7-35", "digilent-basys3"),
                c.matching("xc7a35").stream().map(LitexCatalog.Entry::id).toList());
        assertEquals(List.of("radiona-ulx3s-lfe5u-85f"),
                c.matching("LFE5U-85").stream().map(LitexCatalog.Entry::id).toList());
        assertEquals(List.of("digilent-basys3"), c.search("basys").stream().map(LitexCatalog.Entry::id).toList());
    }

    @Test
    void candidatosDeInternetSinLosQueYaHay(@TempDir Path tmp) throws IOException {
        BoardService svc = BoardService.at(tmp, new FakeNet());
        List<LitexCatalog.Entry> r = svc.remoteCandidates(List.of(fpga("xc7z020")));
        assertEquals(List.of("tul-pynq-z2"), r.stream().map(LitexCatalog.Entry::id).toList());
        svc.install("tul-pynq-z2", false);
        assertTrue(svc.remoteCandidates(List.of(fpga("xc7z020"))).isEmpty(), "ya instalada");
        assertTrue(svc.remoteCandidates(List.of()).isEmpty());
    }

    @Test
    void instalaUsaYBorraLoQueNoSeMantiene(@TempDir Path tmp) throws IOException {
        BoardService svc = BoardService.at(tmp, new FakeNet());
        svc.install("digilent-basys3", true);         // la pide el usuario: se mantiene
        svc.install("tul-pynq-z2", false);            // la descargó el reconocimiento
        svc.install("digilent-arty-a7-35", false);

        BoardRepository repo = svc.repository();
        assertTrue(repo.find("tul-pynq-z2").orElseThrow().result().ok());
        assertTrue(repo.find("pynq-z2").isPresent(), "la base incluida sigue ahí");
        assertTrue(repo.isIn("tul-pynq-z2", svc.store().boardsDir()));
        assertFalse(repo.isIn("pynq-z2", svc.store().boardsDir()));

        List<String> removed = svc.use("digilent-arty-a7-35");
        assertEquals(List.of("tul-pynq-z2"), removed);
        assertEquals(Set.of("digilent-basys3", "digilent-arty-a7-35"),
                Set.copyOf(svc.repository().ids().stream()
                        .filter(id -> !BoardRepository.bundled().ids().contains(id)).toList()));
        assertFalse(Files.exists(svc.store().boardsDir().resolve("sources/tul-pynq-z2")), "se borra también la fuente");
        assertEquals(LocalDate.now().toString(), svc.store().get("digilent-arty-a7-35").orElseThrow().lastUsed());

        svc.store().setKeep("digilent-basys3", false);
        assertEquals(List.of("digilent-arty-a7-35", "digilent-basys3"), svc.store().prune(Set.of()));
        assertTrue(svc.store().list().isEmpty());

        // los metadatos sobreviven a una nueva instancia
        svc.install("icebreaker", true);
        assertTrue(BoardStore.at(tmp).get("icebreaker").orElseThrow().keep());
    }

    @Test
    void laLimpiezaNoBorraLasTarjetasRecordadas(@TempDir Path tmp) throws IOException {
        java.util.Set<String> remembered = new java.util.HashSet<>(Set.of("tul-pynq-z2"));
        BoardService svc = BoardService.at(tmp, new FakeNet(), () -> Set.copyOf(remembered));
        svc.install("tul-pynq-z2", false);            // recordada para un adaptador
        svc.install("digilent-basys3", false);
        svc.install("digilent-arty-a7-35", false);
        assertTrue(svc.protectedFromCleanup("tul-pynq-z2"));
        assertFalse(svc.protectedFromCleanup("digilent-basys3"));

        // Usar otra tarjeta borra las no mantenidas, salvo la recordada.
        assertEquals(List.of("digilent-basys3"), svc.use("digilent-arty-a7-35"));
        assertTrue(svc.store().isInstalled("tul-pynq-z2"));
        // boards prune / «Borrar las no marcadas», igual.
        assertEquals(List.of("digilent-arty-a7-35"), svc.prune());
        assertTrue(svc.store().isInstalled("tul-pynq-z2"));
        // Si el adaptador se olvida, vuelve a poder limpiarse.
        remembered.clear();
        assertEquals(List.of("tul-pynq-z2"), svc.prune());
    }

    @Test
    void tarjetasDeLosAdaptadoresRecordados(@TempDir Path tmp) throws IOException {
        com.vhdllearn.ufbr.hw.KnownProbes kp = new com.vhdllearn.ufbr.hw.KnownProbes(tmp.resolve("probes.json"));
        assertTrue(kp.boards().isEmpty());
        com.vhdllearn.ufbr.hw.UsbDevice a = new com.vhdllearn.ufbr.hw.UsbDevice("3-1", 3, 6, "0403", "6010", null, null,
                "S1", false);
        com.vhdllearn.ufbr.hw.UsbDevice b = new com.vhdllearn.ufbr.hw.UsbDevice("3-2", 3, 7, "0403", "6010", null, null,
                "S2", false);
        kp.remember(a, new com.vhdllearn.ufbr.hw.KnownProbes.Known("digilent-pynq-z1", "digilent", "0x03727093",
                "xc7z020", "2026-11-12"));
        kp.remember(b, new com.vhdllearn.ufbr.hw.KnownProbes.Known("digilent-pynq-z1", "digilent", "0x03727093",
                "xc7z020", "2026-11-12"));
        assertEquals(Set.of("digilent-pynq-z1"), new com.vhdllearn.ufbr.hw.KnownProbes(tmp.resolve("probes.json")).boards());
    }

    @Test
    void noInstalaUnArchivoQueNoCoincideConElCatalogo(@TempDir Path tmp) throws IOException {
        FakeNet net = new FakeNet();
        BoardService svc = BoardService.at(tmp, net);
        svc.catalogOrDownload();
        net.tamper = true;
        IOException ex = assertThrows(IOException.class, () -> svc.install("tul-pynq-z2", false));
        assertTrue(ex.getMessage().contains("huella"), ex.getMessage());
        assertFalse(Files.exists(svc.store().boardsDir().resolve("tul-pynq-z2.yaml")));
        assertThrows(IOException.class, () -> svc.install("no-existe", false));
    }

    @Test
    void sinConexion(@TempDir Path tmp) {
        BoardService svc = BoardService.at(tmp, Fetcher.offline());
        IOException ex = assertThrows(IOException.class, () -> svc.remoteCandidates(List.of(fpga("xc7z020"))));
        assertTrue(ex.getMessage().contains("sin conexión"), ex.getMessage());
        assertTrue(svc.catalog().isEmpty());
    }

    @Test
    void idsDeVariantesSinRepetirPalabras() throws IOException {
        assertEquals("digilent-arty-s7-25", LitexCatalog.variantId("digilent-arty-s7", "s7-25"));
        assertEquals("alchitry-au", LitexCatalog.variantId("alchitry-au", "au"));
        assertEquals("alchitry-au-v2", LitexCatalog.variantId("alchitry-au", "v2"));
        assertEquals("colorlight-5a-75b-8-2", LitexCatalog.variantId("colorlight-5a-75b", "8.2"));
        assertEquals("b-10cl025", LitexCatalog.slug("10CL025"));
        assertEquals(COMMIT, LitexCatalog.zipComment(repoZip()));
        assertEquals(10, LitexCatalog.fromZip(repoZip(), COMMIT, LocalDate.now()).boards().size());
    }
}
