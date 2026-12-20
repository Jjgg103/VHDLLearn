package com.vhdllearn.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.hw.UsbDevice;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Lógica de la ventana que no necesita pantalla. */
class FpgaConnectionsDialogTest {

    private static final UsbDevice ADEPT =
            new UsbDevice("3-1", 3, 7, "0403", "6010", "Digilent", "Digilent Adept USB Device", "S1", false);

    @Test
    void losCablesSugeridosVanPrimeroSinPerderNinguno() {
        List<String> in = List.of("bus_blaster", "digilent", "ft2232", "digilent_b");
        List<String> out = FpgaConnectionsDialog.sortBySuggestion(ADEPT, in);
        assertEquals(List.of("digilent", "digilent_b", "bus_blaster", "ft2232"), out);
        assertTrue(FpgaConnectionsDialog.isSuggested(ADEPT, "digilent_hs2"));
        assertFalse(FpgaConnectionsDialog.isSuggested(ADEPT, "ft2232"));
        UsbDevice noName = new UsbDevice("3-1", 3, 7, "0403", "6010", null, null, null, false);
        assertEquals(in, FpgaConnectionsDialog.sortBySuggestion(noName, in));
    }

    @Test
    void ayudaDePermisosCitaLaReglaOficial() {
        String h = FpgaConnectionsDialog.permissionHelp(ADEPT);
        assertTrue(h.contains("/003/007"), h);
        assertTrue(h.contains("openFPGALoader/v1.1.1/99-openfpgaloader.rules"), h);
        assertTrue(h.contains("udevadm control --reload-rules"), h);
    }

    @Test
    void cargarPasaElAdaptadorYLaTarjetaAlCli() {
        java.nio.file.Path f = java.nio.file.Path.of("/tmp/x/top.vhd");
        assertEquals(List.of("build", "/tmp/x/top.vhd", "--board", "digilent-pynq-z1", "--program", "--busdev", "3:7"),
                FpgaConnectionsDialog.loadArgs("build", f, "digilent-pynq-z1", ADEPT, true));
        assertEquals(List.of("program", "/tmp/x/top.bit", "--board", "digilent-pynq-z1", "--busdev", "3:7"),
                FpgaConnectionsDialog.loadArgs("program", java.nio.file.Path.of("/tmp/x/top.bit"), "digilent-pynq-z1",
                        ADEPT, false));
    }

    @Test
    void laSalidaDelCliLlegaPorLineasSinCortarCaracteres() throws java.io.IOException {
        List<String> got = new java.util.ArrayList<>();
        LineSink sink = new LineSink(got::add);
        byte[] b = "[1/4] Síntesis... ✔ 2,3 s\nfin".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        // Se escribe en dos trozos que parten la «✔» (3 bytes) por la mitad.
        int cut = new String(b, java.nio.charset.StandardCharsets.UTF_8).indexOf('✔');
        int byteCut = "[1/4] Síntesis... ".getBytes(java.nio.charset.StandardCharsets.UTF_8).length + 1;
        sink.write(b, 0, byteCut);
        sink.flush();
        sink.write(b, byteCut, b.length - byteCut);
        sink.flush();
        assertEquals("[1/4] Síntesis... ✔ 2,3 s\nfin", String.join("", got));
        assertEquals("[1/4] Síntesis... ", got.getFirst(), "el trozo antes del corte no incluye media «✔»");
        assertTrue(cut > 0);
        assertEquals(3, LineSink.completeUtf8(new byte[]{'a', 'b', 'c'}));
        assertEquals(1, LineSink.completeUtf8(new byte[]{'a', (byte) 0xE2, (byte) 0x9C}));
    }
}
