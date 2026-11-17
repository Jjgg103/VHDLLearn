package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.store.LitexCatalog;
import com.vhdllearn.ufbr.hw.ApioBoards;
import com.vhdllearn.ufbr.hw.BoardRecognizer;
import com.vhdllearn.ufbr.hw.KnownProbes;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader;
import com.vhdllearn.ufbr.hw.UsbDevice;
import com.vhdllearn.ufbr.hw.UsbEvidence;
import com.vhdllearn.ufbr.hw.Verdict;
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
            // sin red: la tabla USB del apio instalado o la ya descargada
            ApioBoards apio = services == null ? null : services.apply(true).usbTable().orElse(null);
            return list(devs, cables, kp, apio, a.flag("all"), ofl.isPresent());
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
        BoardRepository repo = boards.apply(a.option("boards-dir"));
        boolean online = services != null && !a.flag("offline") && a.option("boards-dir").isEmpty();
        BoardService svc = online ? services.apply(false) : null;
        // La tabla USB se lee aunque no haya red (apio instalado o ya descargada).
        BoardService usbSvc = svc != null ? svc : services != null ? services.apply(true) : null;
        UsbEvidence usb = new UsbEvidence(dev.get(), usbSvc == null ? null : usbSvc.usbTable().orElse(null),
                ofl.get().listBoards(), cables, ofl.get().version(), kp.lookup(dev.get()));

        boolean chip = det.chain().stream().anyMatch(OpenFpgaLoader.ChainDevice::isFpga);
        if (!det.chain().isEmpty()) {
            out.println("Cadena JTAG:");
            det.chain().forEach(d -> out.println("  " + d.index() + ": " + d.describe()));
        }
        if (!chip) {
            return usbOnly(a, det, dev.get(), c, usb, usbSvc, svc, kp, repo);
        }

        BoardRecognizer.Recognition rec = BoardRecognizer.recognize(det.chain(), repo);
        rec.notes().forEach(n -> out.println("• " + n));
        List<LitexCatalog.Entry> remote = List.of();
        boolean searched = false;
        if (online) {
            try {
                if (svc.catalog().isEmpty()) {
                    out.println("Descargando el catálogo de " + LitexCatalog.REPOSITORY + " (≈1,3 MB, una sola vez)...");
                }
                remote = svc.remoteCandidates(det.chain());
                searched = true;
            } catch (IOException ex) {
                out.println("• No se pudo consultar el catálogo de internet: " + ex.getMessage());
            }
        }
        Verdict v = BoardService.verdict(rec, remote, usb, searched);
        Optional<Verdict.Option> toInstall = v.answer().filter(o -> !o.installed());
        if (toInstall.isPresent() && svc != null && a.option("remember").isEmpty()) {
            // el reconocimiento da una sola tarjeta y está en internet: se descarga y se usa
            String id = toInstall.get().id();
            try {
                out.println("Descargando " + id + " de " + LitexCatalog.REPOSITORY + "...");
                svc.install(id, false);
                List<String> removed = svc.use(id);
                if (!removed.isEmpty()) {
                    out.println("Desinstaladas las tarjetas descargadas que ya no se usan: " + String.join(", ", removed));
                }
                rec = BoardRecognizer.recognize(det.chain(), repo);
                Set<String> have = Set.copyOf(repo.ids());
                remote = remote.stream().filter(e -> !have.contains(e.id())).toList();
                v = BoardService.verdict(rec, remote, usb, true);
            } catch (IOException ex) {
                err.println("ufbr: no se pudo instalar " + id + ": " + ex.getMessage());
            }
        }
        if (v.level() == Verdict.Level.CHIP_ONLY) {
            out.println("Ninguna tarjeta conocida lleva ese chip.");
            printVerdict(v, rec);
            out.println("Sin la tarjeta no se conocen los pines, pero el diseño se puede sintetizar para el chip:");
            out.println("  ufbr synth <top.vhd> --part " + v.chips().getFirst());
            return UfbrCli.EXIT_FAILURE;
        }
        printVerdict(v, rec);
        if (v.options().stream().anyMatch(o -> !o.installed()) && a.option("remember").isEmpty()) {
            out.println("Instala la tuya con: ufbr boards install <id>");
        }
        if (a.option("remember").isPresent()) {
            return remember(a.option("remember").get(), dev.get(), c, det.chain(), v, kp, svc, repo,
                    a.option("boards-dir").isEmpty());
        }
        out.println("Para recordarla: ufbr detect --busdev " + dev.get().busDev() + " --cable " + c
                + " --remember <id>");
        return UfbrCli.EXIT_OK;
    }

    /**
     * Sin chip en la cadena (JTAG falló, o la FPGA no tiene IDCODE, como las iCE40):
     * se intenta reconocer la tarjeta solo por la cadena de producto del USB.
     */
    private int usbOnly(Args a, OpenFpgaLoader.DetectResult det, UsbDevice dev, String cable, UsbEvidence usb,
                        BoardService usbSvc, BoardService svc, KnownProbes kp, BoardRepository repo) {
        Verdict v = usbSvc == null ? Verdict.grade(List.of(), List.of(), true) : usbSvc.usbOnly(usb);
        if (v.level() == Verdict.Level.UNKNOWN) {
            if (!det.ok()) {
                err.println(det.output().strip());
            } else {
                out.println("• No se leyó ninguna FPGA en la cadena JTAG.");
            }
            out.println("• El USB (" + dev.vidPid() + (dev.product() == null ? "" : ", «" + dev.product() + "»")
                    + ") tampoco identifica la tarjeta"
                    + (usb.apio() == null ? " (no hay tabla USB de apio: sin red y sin apio instalado)." : "."));
            out.println("• Algunas FPGA (iCE40) no se pueden leer por JTAG y solo se reconocen por USB; si es una de"
                    + " ellas, su adaptador no está en la tabla.");
            return UfbrCli.EXIT_FAILURE;
        }
        out.println("• No se leyó ninguna FPGA por JTAG"
                + (det.ok() ? "" : " (openFPGALoader falló)") + "; la tarjeta se reconoce solo por el USB."
                + " Las iCE40, por ejemplo, no tienen IDCODE: se programan por SPI.");
        Optional<Verdict.Option> toInstall = v.answer().filter(o -> !o.installed());
        if (toInstall.isPresent() && svc != null && a.option("remember").isEmpty()) {
            String id = toInstall.get().id();
            try {
                out.println("Descargando " + id + " de " + LitexCatalog.REPOSITORY + "...");
                svc.install(id, false);
                svc.use(id);
                v = svc.usbOnly(usb);
            } catch (IOException ex) {
                err.println("ufbr: no se pudo instalar " + id + ": " + ex.getMessage());
            }
        }
        printVerdict(v, null);
        if (a.option("remember").isPresent()) {
            return remember(a.option("remember").get(), dev, cable, det.chain(), v, kp, svc, repo,
                    a.option("boards-dir").isEmpty());
        }
        out.println("Para recordarla: ufbr detect --busdev " + dev.busDev() + " --cable " + cable
                + " --remember <id>");
        return UfbrCli.EXIT_OK;
    }

    private void printVerdict(Verdict v, BoardRecognizer.Recognition rec) {
        out.println(v.level().label + (v.level() == Verdict.Level.BOARD ? ": " + v.options().getFirst().id() : "")
                + " — " + v.basis() + ".");
        if (v.options().isEmpty()) {
            return;
        }
        out.println(v.level() == Verdict.Level.BOARD && v.options().size() > 1 ? "Tarjeta (y otras posibles):"
                : v.level() == Verdict.Level.SHORTLIST && v.options().size() > 1 && v.options().getFirst().usb().support()
                        .compareTo(v.options().get(1).usb().support()) < 0
                        ? "Tarjetas candidatas (la primera es la más probable):" : "Tarjetas candidatas:");
        v.options().forEach(o -> printOption(o, rec));
        if (!v.discarded().isEmpty()) {
            out.println("Descartadas por el USB (tienen el chip, pero el USB no encaja):");
            v.discarded().forEach(o -> printOption(o, rec));
        }
    }

    private void printOption(Verdict.Option o, BoardRecognizer.Recognition rec) {
        boolean partial = rec != null && rec.candidates().stream()
                .anyMatch(x -> x.board().id().equals(o.id()) && !x.exact());
        String mark = switch (o.usb().support()) {
            case REMEMBERED -> "  ✔ recordada";
            case PRODUCT -> "  ✔ USB";
            case VIDPID -> "  · USB compatible";
            case CONTRADICTS -> "  ✘ USB";
            case NONE -> "";
        };
        out.println("  " + o.id() + "  " + o.name() + "  (" + o.part() + (partial ? ", coincidencia parcial" : "")
                + ")" + (o.installed() ? "" : "  [en internet: " + LitexCatalog.REPOSITORY + "]") + mark);
        o.usb().reasons().forEach(r -> out.println("      " + r));
    }

    /**
     * Recuerda que el adaptador {@code dev} es la tarjeta {@code id}. Solo si {@code id} es
     * una candidata del reconocimiento (por chip o, sin chip, por USB).
     */
    private int remember(String id, UsbDevice dev, String cable, List<OpenFpgaLoader.ChainDevice> chain,
                         Verdict v, KnownProbes kp, BoardService svc, BoardRepository repo, boolean manageStore) {
        Optional<Verdict.Option> opt = java.util.stream.Stream.concat(v.options().stream(), v.discarded().stream())
                .filter(o -> o.id().equals(id)).findFirst();
        if (opt.isEmpty()) {
            String chips = chain.stream().filter(OpenFpgaLoader.ChainDevice::isFpga)
                    .map(OpenFpgaLoader.ChainDevice::model).toList().toString();
            err.println("ufbr: no se recuerda: '" + id + "' no es una de las tarjetas candidatas para "
                    + (v.byUsbOnly() ? "ese USB" : "el chip " + chips) + " (o no existe). Elige una de la lista de"
                    + " arriba.");
            return UfbrCli.EXIT_FAILURE;
        }
        if (!opt.get().installed()) {
            if (svc == null) {
                err.println("ufbr: " + id + " no está instalada y no hay conexión (--offline o --boards-dir).");
                return UfbrCli.EXIT_FAILURE;
            }
            try {
                out.println("Descargando " + id + " de " + LitexCatalog.REPOSITORY + "...");
                svc.install(id, false);
            } catch (IOException ex) {
                err.println("ufbr: no se pudo instalar " + id + ": " + ex.getMessage());
                return UfbrCli.EXIT_FAILURE;
            }
        }
        String idcode = null;
        String model = opt.get().part();
        boolean exact = true;
        if (!v.byUsbOnly()) {
            Optional<BoardRecognizer.Candidate> local = BoardRecognizer.recognize(chain, repo).candidates().stream()
                    .filter(x -> x.board().id().equals(id)).findFirst();
            if (local.isEmpty()) {
                err.println("ufbr: " + id + " se instaló pero no aparece como candidata; no se recuerda.");
                return UfbrCli.EXIT_FAILURE;
            }
            OpenFpgaLoader.ChainDevice fpga = local.get().fpga();
            idcode = fpga == null || fpga.idcode() == null ? null : String.format("0x%08x", fpga.idcode());
            model = fpga == null ? null : fpga.model();
            exact = local.get().exact();
        }
        try {
            kp.remember(dev, new KnownProbes.Known(id, cable, idcode, model, java.time.LocalDate.now().toString()));
        } catch (IOException ex) {
            err.println("ufbr: no se pudo guardar en " + kp.file() + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }
        out.println("✔ Recordado: " + dev.label() + " (" + dev.busDev() + ") es una " + opt.get().name() + " ("
                + id + "), cable " + cable + ".");
        if (!exact) {
            out.println("• Aviso: el chip coincide solo en parte con el de la tarjeta; compruébalo.");
        }
        if (opt.get().usb().support() == UsbEvidence.Support.CONTRADICTS) {
            out.println("• Aviso: el USB no encaja con lo que las tablas dicen de " + id + "; compruébalo.");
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

    private int list(List<UsbDevice> devs, List<OpenFpgaLoader.Cable> cables, KnownProbes kp, ApioBoards apio,
                     boolean all, boolean haveTool) {
        int shown = 0;
        int w = devs.stream().mapToInt(d -> d.label().length()).max().orElse(10);
        for (UsbDevice d : devs) {
            if (d.hub() && !all) {
                continue;
            }
            Optional<KnownProbes.Known> k = kp.lookup(d);
            List<String> m = matching(cables, d);
            List<ApioBoards.Entry> byUsb = apio == null ? List.of() : apio.byProduct(d);
            String mark = k.isPresent() ? "✔ reconocida: " + k.get().board() + " (" + k.get().model() + ")"
                    : !m.isEmpty() ? "◆ adaptador JTAG (" + String.join(", ", m) + ")" : "";
            if (k.isEmpty() && !byUsb.isEmpty()) {
                List<String> names = byUsb.stream().map(ApioBoards.Entry::description).distinct().toList();
                mark += (mark.isEmpty() ? "" : "; ") + "por USB puede ser "
                        + String.join(" o ", names.subList(0, Math.min(3, names.size())))
                        + (names.size() > 3 ? " (y " + (names.size() - 3) + " más)" : "") + " (apio)";
            }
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
