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
}
