package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.LitexCatalog;
import com.vhdllearn.ufbr.hw.BoardRecognizer;
import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@code ufbr detect [--all] [--busdev <bus:dev> --cable <cable> [--remember <id>]]},
 * {@code ufbr detect --busdev <bus:dev> --forget}.
 *
 * <p>Sin {@code --busdev}, lista los dispositivos USB y marca los adaptadores
 * JTAG (por el VID:PID de los cables de openFPGALoader) y los ya reconocidos.
 * Con {@code --busdev} y {@code --cable}, lee la cadena JTAG de ese adaptador y
 * propone las tarjetas de la base con ese chip. Es lo mismo que hace la ventana
 * «Conexiones FPGA» de la GUI. Con {@code --remember <id>}, además recuerda que ese
 * adaptador es esa tarjeta (como «Recordar esta tarjeta»), solo si la tarjeta lleva un
 * chip de la cadena leída.
 */
final class DetectCommand {

    private final PrintStream out;
    private final PrintStream err;
    private final Function<Optional<String>, BoardRepository> boards;
    private final Supplier<List<UsbDevice>> usb;
    private final Supplier<Optional<OpenFpgaLoader>> tool;
    private final Supplier<KnownProbes> known;
    /** Catálogo de internet, o {@code null} para no consultarlo. */
    private final Function<Boolean, BoardService> services;

    DetectCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
                  Supplier<List<UsbDevice>> usb, Supplier<Optional<OpenFpgaLoader>> tool,
                  Supplier<KnownProbes> known) {
        this(out, err, boards, usb, tool, known, null);
    }

    DetectCommand(PrintStream out, PrintStream err, Function<Optional<String>, BoardRepository> boards,
                  Supplier<List<UsbDevice>> usb, Supplier<Optional<OpenFpgaLoader>> tool,
                  Supplier<KnownProbes> known, Function<Boolean, BoardService> services) {
        this.out = out;
        this.err = err;
        this.boards = boards;
        this.usb = usb;
        this.tool = tool;
        this.known = known;
        this.services = services;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of("busdev", "cable", "c", "boards-dir", "remember"),
                Set.of("all", "offline", "forget"));
        if (!a.positional.isEmpty()) {
            throw new Args.UsageException("uso: ufbr detect [--all] [--busdev <bus:dev> --cable <cable>"
                    + " [--remember <id>]] [--offline] | ufbr detect --busdev <bus:dev> --forget");
        }
        if ((a.option("remember").isPresent() || a.flag("forget")) && a.option("busdev").isEmpty()) {
            throw new Args.UsageException("--remember y --forget van con --busdev <bus:dev> (ufbr detect lista los USB)");
        }
        if (a.option("remember").isPresent() && a.flag("forget")) {
            throw new Args.UsageException("--remember y --forget no van juntos");
        }
        if (a.flag("forget")) {
            return forget(a.option("busdev").get(), usb.get(), known.get());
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
        BoardRepository repo = boards.apply(a.option("boards-dir"));
        BoardRecognizer.Recognition rec = BoardRecognizer.recognize(det.chain(), repo);
        out.println("Cadena JTAG:");
        det.chain().forEach(d -> out.println("  " + d.index() + ": " + d.describe()));
        rec.notes().forEach(n -> out.println("• " + n));

        List<LitexCatalog.Entry> remote = List.of();
        boolean online = services != null && !a.flag("offline") && a.option("boards-dir").isEmpty();
        BoardService svc = online ? services.apply(false) : null;
        if (online) {
            try {
                if (svc.catalog().isEmpty()) {
                    out.println("Descargando el catálogo de " + LitexCatalog.REPOSITORY + " (≈1,3 MB, una sola vez)...");
                }
                remote = svc.remoteCandidates(det.chain());
            } catch (IOException ex) {
                out.println("• No se pudo consultar el catálogo de internet: " + ex.getMessage());
            }
        }
        if (rec.candidates().isEmpty() && remote.size() == 1) {
            // un único candidato en internet: se descarga y se usa
            LitexCatalog.Entry e = remote.getFirst();
            try {
                out.println("Descargando " + e.id() + " de " + LitexCatalog.REPOSITORY + "...");
                svc.install(e.id(), false);
                List<String> removed = svc.use(e.id());
                if (!removed.isEmpty()) {
                    out.println("Desinstaladas las tarjetas descargadas que ya no se usan: " + String.join(", ", removed));
                }
                rec = BoardRecognizer.recognize(det.chain(), repo);
                remote = List.of();
            } catch (IOException ex) {
                err.println("ufbr: no se pudo instalar " + e.id() + ": " + ex.getMessage());
            }
        }
        if (rec.candidates().isEmpty() && remote.isEmpty()) {
            out.println("Ninguna tarjeta conocida lleva ese chip.");
            return UfbrCli.EXIT_FAILURE;
        }
        if (!rec.candidates().isEmpty()) {
            out.println("Tarjetas candidatas:");
            rec.candidates().forEach(x -> out.println("  " + x.board().id() + "  " + x.name() + "  ("
                    + x.board().fpga().part().value() + (x.exact() ? "" : ", coincidencia parcial") + ")"));
        }
        if (!remote.isEmpty()) {
            out.println((rec.candidates().isEmpty() ? "En internet (" : "Además, en internet (") + LitexCatalog.REPOSITORY
                    + ") hay " + remote.size() + " tarjeta(s) con ese chip:");
            remote.forEach(x -> out.println("  " + x.id() + "  (" + x.part() + (x.summary().isEmpty() ? "" : "; "
                    + x.summary()) + ")"));
            if (a.option("remember").isEmpty()) {
                out.println("Instala la tuya con: ufbr boards install <id>");
            }
        }
        if (a.option("remember").isPresent()) {
            return remember(a.option("remember").get(), dev.get(), c, det.chain(), rec, remote, kp, svc, repo,
                    a.option("boards-dir").isEmpty());
        }
        if (rec.candidates().size() + remote.size() > 0) {
            out.println("Para recordarla: ufbr detect --busdev " + dev.get().busDev() + " --cable " + c
                    + " --remember <id>");
        }
        return UfbrCli.EXIT_OK;
    }

    /**
     * Recuerda que el adaptador {@code dev} es la tarjeta {@code id}. Solo si {@code id} es
     * una candidata: una tarjeta instalada o del catálogo que lleva un chip de la cadena.
     */
    private int remember(String id, UsbDevice dev, String cable, List<OpenFpgaLoader.ChainDevice> chain,
                         BoardRecognizer.Recognition rec, List<LitexCatalog.Entry> remote, KnownProbes kp,
                         BoardService svc, BoardRepository repo, boolean manageStore) {
        Optional<BoardRecognizer.Candidate> local = rec.candidates().stream()
                .filter(x -> x.board().id().equals(id)).findFirst();
        if (local.isEmpty()) {
            Optional<LitexCatalog.Entry> e = remote.stream().filter(x -> x.id().equals(id)).findFirst();
            if (e.isEmpty()) {
                String chips = chain.stream().filter(OpenFpgaLoader.ChainDevice::isFpga)
                        .map(OpenFpgaLoader.ChainDevice::model).toList().toString();
                err.println("ufbr: no se recuerda: '" + id + "' no es una de las tarjetas candidatas para el chip "
                        + chips + " (o no existe). Elige una de la lista de arriba.");
                return UfbrCli.EXIT_FAILURE;
            }
            try {
                out.println("Descargando " + id + " de " + LitexCatalog.REPOSITORY + "...");
                svc.install(id, false);
            } catch (IOException ex) {
                err.println("ufbr: no se pudo instalar " + id + ": " + ex.getMessage());
                return UfbrCli.EXIT_FAILURE;
            }
            local = BoardRecognizer.recognize(chain, repo).candidates().stream()
                    .filter(x -> x.board().id().equals(id)).findFirst();
            if (local.isEmpty()) {
                err.println("ufbr: " + id + " se instaló pero no aparece como candidata; no se recuerda.");
                return UfbrCli.EXIT_FAILURE;
            }
        }
        OpenFpgaLoader.ChainDevice fpga = local.get().fpga();
        try {
            kp.remember(dev, new KnownProbes.Known(id, cable,
                    fpga == null || fpga.idcode() == null ? null : String.format("0x%08x", fpga.idcode()),
                    fpga == null ? null : fpga.model(), java.time.LocalDate.now().toString()));
        } catch (IOException ex) {
            err.println("ufbr: no se pudo guardar en " + kp.file() + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        out.println("✔ Recordado: " + dev.label() + " (" + dev.busDev() + ") es una " + local.get().name() + " ("
                + id + "), cable " + cable + ".");
        if (!local.get().exact()) {
            out.println("• Aviso: el chip coincide solo en parte con el de la tarjeta; compruébalo.");
        }
        if (dev.serial() == null || dev.serial().isBlank()) {
            out.println("• El adaptador no tiene número de serie: se recuerda por el puerto USB (" + dev.sysName()
                    + "). En otro puerto habrá que recordarlo de nuevo.");
        }
        if (manageStore && svc != null) {
            try {
                List<String> removed = svc.use(id);
                if (!removed.isEmpty()) {
                    out.println("Desinstaladas las tarjetas descargadas que ya no se usan: " + String.join(", ", removed));
                }
            } catch (IOException ex) {
                err.println("ufbr: aviso: no se pudo actualizar " + BoardService.dataDir() + ": " + ex.getMessage());
            }
        }
        return UfbrCli.EXIT_OK;
    }

    private int forget(String busdev, List<UsbDevice> devs, KnownProbes kp) {
        Optional<UsbDevice> dev = devs.stream().filter(d -> d.busDev().equals(busdev)).findFirst();
        if (dev.isEmpty()) {
            err.println("ufbr: no hay ningún dispositivo USB en " + busdev + " (ufbr detect los lista).");
            return UfbrCli.EXIT_FAILURE;
        }
        Optional<KnownProbes.Known> k = kp.lookup(dev.get());
        if (k.isEmpty()) {
            out.println(dev.get().label() + " (" + busdev + ") no estaba recordado.");
            return UfbrCli.EXIT_OK;
        }
        try {
            kp.forget(dev.get());
        } catch (IOException ex) {
            err.println("ufbr: no se pudo guardar en " + kp.file() + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        out.println("✔ Olvidado: " + dev.get().label() + " (" + busdev + ") ya no se asocia a " + k.get().board()
                + ". Su tarjeta vuelve a poder borrarse al limpiar.");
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
