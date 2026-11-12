package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import com.vhdllearn.ufbr.hw.UsbScanner;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Acceso al hardware para {@code detect}, {@code program} y {@code build --program}:
 * los USB conectados, openFPGALoader y los adaptadores ya reconocidos. Los tests
 * lo sustituyen por uno falso.
 */
record Hardware(Supplier<List<UsbDevice>> usb, Supplier<Optional<OpenFpgaLoader>> tool,
                Supplier<KnownProbes> known) {

    static Hardware standard() {
        return new Hardware(UsbScanner::scan, OpenFpgaLoader::locate, KnownProbes::standard);
    }
}
