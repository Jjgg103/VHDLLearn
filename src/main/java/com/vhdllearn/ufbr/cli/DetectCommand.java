package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.BoardRecognizer;
import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import java.io.PrintStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@code ufbr detect [--all] [--busdev <bus:dev> --cable <cable>]}.
 *
 * <p>Sin {@code --busdev}, lista los dispositivos USB y marca los adaptadores
 * JTAG (por el VID:PID de los cables de openFPGALoader) y los ya reconocidos.
 * Con {@code --busdev} y {@code --cable}, lee la cadena JTAG de ese adaptador y
 * propone las tarjetas de la base con ese chip. Es lo mismo que hace la ventana
 * «Conexiones FPGA» de la GUI.
 */
final class DetectCommand {

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Optional<String>, BoardRepository> boards;
    private final Supplier<List<UsbDevice>> usb;
    private final Supplier<Optional<OpenFpgaLoader>> tool;
    private final Supplier<KnownProbes> known;

    DetectCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
                  Supplier<List<UsbDevice>> usb, Supplier<Optional<OpenFpgaLoader>> tool,
                  Supplier<KnownProbes> known) {
        this.out = out;
        this.err = err;
        this.boards = boards;
        this.usb = usb;
        this.tool = tool;
        this.known = known;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("busdev", "cable", "c", "boards-dir"), Set.of("all"));
        if (!a.positional.isEmpty()) {
            throw new Args.UsageException("uso: ufbr detect [--all] [--busdev <bus:dev> --cable <cable>]");
        }
        Optional<OpenFpgaLoader> ofl = tool.get();
        List<OpenFpgaLoader.Cable> cables = ofl.map(OpenFpgaLoader::listCables).orElse(List.of());
        List<UsbDevice> devs = usb.get();
        KnownProbes kp = known.get();

        Optional<String> busdev = a.option("busdev");
        Optional<String> cable = a.option("cable").or(() -> a.option("c"));
        if (busdev.isEmpty()) {
            if (cable.isPresent()) {
                throw new Args.UsageException("--cable va con --busdev <bus:dev>");
            }
            return list(devs, cables, kp, a.flag("all"), ofl.isPresent());
        }
        if (ofl.isEmpty()) {
            err.println("ufbr: openFPGALoader no está instalado (ufbr doctor).");
            return UfbrCli.EXIT_FAILURE;
        }
        Optional<UsbDevice> dev = devs.stream().filter(d -> d.busDev().equals(busdev.get())).findFirst();
        if (dev.isEmpty()) {
            err.println("ufbr: no hay ningún dispositivo USB en " + busdev.get() + " (ufbr detect los lista).");
            return UfbrCli.EXIT_FAILURE;
        }
        String c = cable.orElseThrow(() -> new Args.UsageException("falta --cable <cable>; los que coinciden con "
                + dev.get().vidPid() + ": " + String.join(", ", matching(cables, dev.get()))));
        if (cables.stream().noneMatch(x -> x.name().equals(c))) {
            throw new Args.UsageException("openFPGALoader no conoce el cable '" + c + "' (openFPGALoader --list-cables)");
        }
        if (!Files.isWritable(dev.get().devNode())) {
            err.println("ufbr: tu usuario no puede escribir en " + dev.get().devNode()
                    + "; instala la regla udev de openFPGALoader (ver la ventana «Conexiones FPGA» o la guía).");
            return UfbrCli.EXIT_FAILURE;
        }
        OpenFpgaLoader.DetectResult det = ofl.get().detect(dev.get(), c);
        out.println("$ " + det.command());
        if (!det.ok() && det.chain().isEmpty()) {
            err.println(det.output().strip());
            return UfbrCli.EXIT_FAILURE;
        }
        BoardRecognizer.Recognition rec = BoardRecognizer.recognize(det.chain(), boards.apply(a.option("boards-dir")));
        out.println("Cadena JTAG:");
        det.chain().forEach(d -> out.println("  " + d.index() + ": " + d.describe()));
        rec.notes().forEach(n -> out.println("• " + n));
        if (rec.candidates().isEmpty()) {
            out.println("Ninguna tarjeta de la base lleva ese chip.");
            return UfbrCli.EXIT_FAILURE;
        }
        out.println("Tarjetas candidatas:");
        rec.candidates().forEach(x -> out.println("  " + x.board().id() + "  " + x.name() + "  ("
                + x.board().fpga().part().value() + (x.exact() ? "" : ", coincidencia parcial") + ")"));
        return UfbrCli.EXIT_OK;
    }

    private int list(List<UsbDevice> devs, List<OpenFpgaLoader.Cable> cables, KnownProbes kp, boolean all,
                     boolean haveTool) {
        int shown = 0;
        int w = devs.stream().mapToInt(d -> d.label().length()).max().orElse(10);
        for (UsbDevice d : devs) {
            if (d.hub() && !all) {
                continue;
            }
            Optional<KnownProbes.Known> k = kp.lookup(d);
            List<String> m = matching(cables, d);
            String mark = k.isPresent() ? "✔ reconocida: " + k.get().board() + " (" + k.get().model() + ")"
                    : !m.isEmpty() ? "◆ adaptador JTAG (" + String.join(", ", m) + ")" : "";
            out.printf("  %-7s %s  %-" + w + "s  %s%n", d.busDev(), d.vidPid(), d.label(), mark);
            shown++;
        }
        if (shown == 0) {
            out.println("No hay dispositivos USB" + (all ? "." : " (sin contar concentradores; --all los muestra)."));
        }
        if (!haveTool) {
            err.println("openFPGALoader no está instalado: no se pueden marcar los adaptadores JTAG (ufbr doctor).");
        }
        return UfbrCli.EXIT_OK;
    }

    private static List<String> matching(List<OpenFpgaLoader.Cable> cables, UsbDevice d) {
        return cables.stream().filter(c -> c.vidPid().equals(d.vidPid())).map(OpenFpgaLoader.Cable::name).toList();
    }
}
