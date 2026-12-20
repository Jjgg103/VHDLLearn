package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import com.vhdllearn.ufbr.hw.XilinxBitstream;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Fact;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Carga un bitstream en la tarjeta con openFPGALoader. Lo comparten
 * {@code ufbr program} y {@code ufbr build --program}.
 *
 * <p>Antes de cargar, tres comprobaciones, porque cargar en la tarjeta equivocada
 * es el error que hay que evitar:
 * <ol>
 *   <li>El part de la cabecera del bitstream (Xilinx) es el del chip de la tarjeta.</li>
 *   <li>El adaptador es el recordado para esa tarjeta ({@code ufbr detect} / «Conexiones
 *       FPGA»), el único adaptador JTAG conectado o el indicado con {@code --busdev}.</li>
 *   <li>La cadena JTAG leída en ese momento contiene el chip de la tarjeta; su posición
 *       es el {@code --index-chain} (en Zynq, el 1: el 0 es el ARM).</li>
 * </ol>
 * La carga va a la SRAM (volátil) y se comprueba el pin DONE.
 */
final class Programmer {

    /**
     * @param busdev {@code --busdev <bus:dev>}
     * @param cable  {@code --cable <cable>}
     * @param dryRun solo comprobar y enseñar la orden
     */
    record Options(Optional<String> busdev, Optional<String> cable, boolean dryRun) {

        static Options of(Args a) {
            return new Options(a.option("busdev"), a.option("cable").or(() -> a.option("c")), a.flag("dry-run"));
        }
    }

    private final PrintStream out;
    private final PrintStream err;
    private final Hardware hw;

    Programmer(PrintStream out, PrintStream err, Hardware hw) {
        this.out = out;
        this.err = err;
        this.hw = hw;
    }

    int program(Board board, Path bitstream, Options o) {
        if (!Files.isRegularFile(bitstream)) {
            err.println("ufbr: no existe el bitstream " + bitstream);
            return UfbrCli.EXIT_FAILURE;
        }
        String device = lower(board.fpga().device());
        if (device == null) {
            err.println("ufbr: la tarjeta " + board.id() + " no indica su chip; no se puede comprobar la cadena JTAG");
            return UfbrCli.EXIT_FAILURE;
        }
        if (!checkBitstream(board, device, bitstream)) {
            return UfbrCli.EXIT_FAILURE;
        }
        Optional<OpenFpgaLoader> ofl = hw.tool().get();
        if (ofl.isEmpty()) {
            err.println("ufbr: openFPGALoader no está instalado (ufbr doctor).");
            return UfbrCli.EXIT_FAILURE;
        }
        List<OpenFpgaLoader.Cable> cables = ofl.get().listCables();
        KnownProbes kp = hw.known().get();

        Optional<UsbDevice> dev = chooseDevice(board, hw.usb().get(), cables, kp, o);
        if (dev.isEmpty()) {
            return UfbrCli.EXIT_FAILURE;
        }
        Optional<String> cable = chooseCable(dev.get(), cables, kp, o);
        if (cable.isEmpty()) {
            return UfbrCli.EXIT_FAILURE;
        }
        if (!Files.isWritable(dev.get().devNode())) {
            err.println("ufbr: tu usuario no puede escribir en " + dev.get().devNode()
                    + "; instala la regla udev de openFPGALoader (ver la ventana «Conexiones FPGA» o la guía).");
            return UfbrCli.EXIT_FAILURE;
        }

        OpenFpgaLoader.DetectResult det = ofl.get().detect(dev.get(), cable.get());
        out.println("$ " + det.command());
        if (det.chain().isEmpty()) {
            err.println(det.output().strip());
            err.println("ufbr: no se pudo leer la cadena JTAG de " + dev.get().label() + " con el cable "
                    + cable.get() + ": ¿está encendida la tarjeta?");
            return UfbrCli.EXIT_FAILURE;
        }
        List<OpenFpgaLoader.ChainDevice> targets = det.chain().stream()
                .filter(d -> d.model() != null && d.model().toLowerCase(Locale.ROOT).equals(device)).toList();
        if (targets.isEmpty()) {
            err.println("ufbr: la cadena JTAG de " + dev.get().label() + " no tiene el chip de " + board.id()
                    + " (" + device + "):");
            det.chain().forEach(d -> err.println("  " + d.index() + ": " + d.describe()));
            err.println("¿Está conectada otra tarjeta? ufbr detect --busdev " + dev.get().busDev() + " --cable "
                    + cable.get() + " propone cuál es.");
            return UfbrCli.EXIT_FAILURE;
        }
        if (targets.size() > 1) {
            err.println("ufbr: la cadena JTAG tiene " + targets.size() + " chips " + device
                    + "; UFBR todavía no sabe elegir entre ellos.");
            return UfbrCli.EXIT_FAILURE;
        }
        OpenFpgaLoader.ChainDevice target = targets.getFirst();
        out.println("Cadena JTAG: " + det.chain().stream().map(d -> d.index() + ": " + d.describe())
                .reduce((a, b) -> a + "; " + b).orElse("") + " → FPGA en la posición " + target.index());

        if (o.dryRun()) {
            out.println("Se ejecutaría: " + String.join(" ", OpenFpgaLoader.programCommand("openFPGALoader", dev.get(),
                    cable.get(), target.index(), bitstream)));
            err.println("✔ Comprobaciones superadas (--dry-run: no se ha cargado nada)");
            return UfbrCli.EXIT_OK;
        }

        out.println("Cargando " + bitstream.getFileName() + " en la SRAM de la FPGA (se borra al apagar la tarjeta)...");
        OpenFpgaLoader.ProgramResult r = ofl.get().program(dev.get(), cable.get(), target.index(), bitstream);
        out.println("$ " + r.command());
        if (!r.loaded()) {
            r.output().lines().filter(l -> !l.contains("Load SRAM:")).forEach(l -> err.println("  │ " + l));
            err.println(Boolean.FALSE.equals(r.done())
                    ? "✘ La FPGA no arrancó (DONE bajo): el bitstream no es válido para este chip o se corrompió"
                    : "✘ openFPGALoader falló");
            return UfbrCli.EXIT_FAILURE;
        }
        err.println(r.done() == null
                ? "✔ Cargado en " + board.id() + " (openFPGALoader no informa del pin DONE en esta familia)"
                : "✔ Cargado en " + board.id() + ": la FPGA está configurada (DONE alto)");
        return UfbrCli.EXIT_OK;
    }

    /**
     * Si es un {@code .bit} de Xilinx, su part tiene que ser el del chip de la tarjeta:
     * mismo dispositivo y, si la tarjeta lo dice, mismo encapsulado (los pines cambian).
     */
    private boolean checkBitstream(Board board, String device, Path bitstream) {
        Optional<XilinxBitstream> h = XilinxBitstream.read(bitstream);
        if (h.isEmpty()) {
            if (bitstream.toString().toLowerCase(Locale.ROOT).endsWith(".bit")) {
                out.println("• " + bitstream.getFileName() + " no tiene cabecera de Xilinx: no se comprueba su part.");
            }
            return true;
        }
        String part = h.get().part().toLowerCase(Locale.ROOT);
        String pkg = lower(board.fpga().pkg());
        // Vivado escribe a veces el part sin "xc" (7z020clg400).
        String norm = part.startsWith("xc") ? part : "xc" + part;
        String expected = device + (pkg == null ? "" : pkg);
        if (!norm.startsWith(expected)) {
            err.println("ufbr: el bitstream es para " + h.get().part() + ", pero " + board.id() + " lleva un "
                    + expected + ": no se carga (compílalo para esta tarjeta con ufbr build --board " + board.id()
                    + ")");
            return false;
        }
        out.println("Bitstream: " + bitstream + " (" + h.get().part() + ", " + h.get().date() + " "
                + h.get().time() + ")");
        return true;
    }

    private Optional<UsbDevice> chooseDevice(Board board, List<UsbDevice> devs, List<OpenFpgaLoader.Cable> cables,
                                             KnownProbes kp, Options o) {
        if (o.busdev().isPresent()) {
            Optional<UsbDevice> d = devs.stream().filter(x -> x.busDev().equals(o.busdev().get())).findFirst();
            if (d.isEmpty()) {
                err.println("ufbr: no hay ningún dispositivo USB en " + o.busdev().get() + " (ufbr detect los lista).");
            }
            d.flatMap(kp::lookup).filter(k -> !k.board().equals(board.id())).ifPresent(k -> out.println(
                    "• Aviso: " + o.busdev().get() + " está recordado como " + k.board() + ", no como " + board.id()
                            + "; se carga porque lo has pedido con --busdev."));
            return d;
        }
        List<UsbDevice> remembered = devs.stream()
                .filter(d -> kp.lookup(d).map(k -> k.board().equals(board.id())).orElse(false)).toList();
        if (remembered.size() == 1) {
            out.println("Adaptador: " + remembered.getFirst().label() + " en " + remembered.getFirst().busDev()
                    + " (recordado para " + board.id() + ")");
            return Optional.of(remembered.getFirst());
        }
        if (remembered.size() > 1) {
            err.println("ufbr: hay " + remembered.size() + " tarjetas " + board.id() + " conectadas; elige una con"
                    + " --busdev: " + remembered.stream().map(UsbDevice::busDev).toList());
            return Optional.empty();
        }
        List<UsbDevice> adapters = devs.stream().filter(d -> !matching(cables, d).isEmpty()).toList();
        if (adapters.size() == 1 && kp.lookup(adapters.getFirst()).isPresent()) {
            // Recordado como otra tarjeta: puede llevar el mismo chip (PYNQ-Z1 y PYNQ-Z2) y la
            // cadena JTAG no lo distinguiría, pero los pines son otros.
            UsbDevice d = adapters.getFirst();
            err.println("ufbr: el adaptador conectado (" + d.label() + ", " + d.busDev() + ") está recordado como "
                    + kp.lookup(d).get().board() + ", no como " + board.id() + ". Un bitstream para otra tarjeta"
                    + " puede poner salidas contra salidas. Si de verdad es una " + board.id() + ", reconócela de"
                    + " nuevo (ufbr detect --busdev " + d.busDev() + " --cable <cable> --remember " + board.id()
                    + ", o «Conexiones FPGA») o usa --busdev "
                    + d.busDev() + ".");
            return Optional.empty();
        }
        if (adapters.size() == 1) {
            out.println("Adaptador: " + adapters.getFirst().label() + " en " + adapters.getFirst().busDev()
                    + " (el único adaptador JTAG conectado)");
            return Optional.of(adapters.getFirst());
        }
        if (adapters.isEmpty()) {
            err.println("ufbr: no hay ninguna tarjeta conectada (ningún adaptador JTAG en los USB; ufbr detect"
                    + " los lista).");
        } else {
            err.println("ufbr: hay " + adapters.size() + " adaptadores JTAG conectados y ninguno está recordado para "
                    + board.id() + "; elige uno con --busdev: " + adapters.stream()
                    .map(d -> d.busDev() + " (" + d.label() + ")").toList());
        }
        return Optional.empty();
    }

    private Optional<String> chooseCable(UsbDevice dev, List<OpenFpgaLoader.Cable> cables, KnownProbes kp,
                                         Options o) {
        List<String> m = matching(cables, dev);
        if (o.cable().isPresent()) {
            String c = o.cable().get();
            if (cables.stream().noneMatch(x -> x.name().equals(c))) {
                err.println("ufbr: openFPGALoader no conoce el cable '" + c + "' (openFPGALoader --list-cables)");
                return Optional.empty();
            }
            return Optional.of(c);
        }
        Optional<KnownProbes.Known> k = kp.lookup(dev);
        if (k.isPresent() && k.get().cable() != null) {
            return Optional.of(k.get().cable());
        }
        if (m.size() == 1) {
            return Optional.of(m.getFirst());
        }
        err.println("ufbr: " + dev.vidPid() + " puede ser varios cables de openFPGALoader (" + String.join(", ", m)
                + "); elige uno con --cable, o recuerda la tarjeta una vez con ufbr detect --busdev "
                + dev.busDev() + " --cable <cable> --remember <id> o en la ventana «Conexiones FPGA»");
        return Optional.empty();
    }

    private static List<String> matching(List<OpenFpgaLoader.Cable> cables, UsbDevice d) {
        return cables.stream().filter(c -> c.vidPid().equals(d.vidPid())).map(OpenFpgaLoader.Cable::name).toList();
    }

    private static String lower(Fact<String> f) {
        return f.known() ? f.value().strip().toLowerCase(Locale.ROOT) : null;
    }
}
