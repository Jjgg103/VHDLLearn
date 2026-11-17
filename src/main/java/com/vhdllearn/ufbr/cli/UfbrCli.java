package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.backend.Backends;
import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.store.BoardService;
import com.vhdllearn.ufbr.tools.ExternalTool;
import com.vhdllearn.ufbr.tools.ToolInventory;
import com.vhdllearn.ufbr.tools.ToolLocator;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Línea de comandos de UFBR (Universal FPGA Board Recognition).
 *
 * <p>Se invoca con el script {@code ufbr} o con
 * {@code java -jar VHDLLearn.jar <comando> ...}. Sin argumentos, el jar abre
 * la GUI de VHDLLearn; el script muestra esta ayuda.
 */
public final class UfbrCli {

    public static final String VERSION = "0.1.0-dev";

    public static final int EXIT_OK = 0;
    public static final int EXIT_FAILURE = 1;
    public static final int EXIT_USAGE = 2;
    public static final int EXIT_NOT_IMPLEMENTED = 3;


    private final PrintStream out;
    private final PrintStream err;
    private final ToolInventory inventory;
    /** Base de tarjetas según {@code --boards-dir} (vacío = la estándar). */
    private final Function<Optional<String>, BoardRepository> boards;
    /** Analizador de VHDL; el argumento es {@code true} con --no-ghdl. */
    private final Function<Boolean, HdlAnalyzer> analyzers;
    /** Tarjetas instaladas y catálogo de internet; el argumento es {@code true} con --offline. */
    private final Function<Boolean, BoardService> services;
    /** Backends de compilación; los tests ponen unos con herramientas falsas. */
    private Backends backends = Backends.standard(ToolLocator.standard());
    /** USB, openFPGALoader y adaptadores recordados; los tests ponen uno falso. */
    private Hardware hardware = Hardware.standard();

    public UfbrCli(PrintStream out, PrintStream err, ToolInventory inventory) {
        this(out, err, inventory, dir -> dir.map(d -> BoardRepository.fromDirectory(Path.of(d)))
                .orElseGet(BoardRepository::standard));
    }

    public UfbrCli(PrintStream out, PrintStream err, ToolInventory inventory,
                   Function<Optional<String>, BoardRepository> boards) {
        this(out, err, inventory, boards,
                noGhdl -> noGhdl ? new HdlAnalyzer(Optional::empty) : new HdlAnalyzer());
    }

    public UfbrCli(PrintStream out, PrintStream err, ToolInventory inventory,
                   Function<Optional<String>, BoardRepository> boards,
                   Function<Boolean, HdlAnalyzer> analyzers) {
        this(out, err, inventory, boards, analyzers,
                offline -> offline ? BoardService.standardOffline() : BoardService.standard());
    }

    public UfbrCli(PrintStream out, PrintStream err, ToolInventory inventory,
                   Function<Optional<String>, BoardRepository> boards,
                   Function<Boolean, HdlAnalyzer> analyzers, Function<Boolean, BoardService> services) {
        this.out = out;
        this.err = err;
        this.inventory = inventory;
        this.boards = boards;
        this.analyzers = analyzers;
        this.services = services;
    }

    /** Para pruebas: otros backends. */
    public UfbrCli withBackends(Backends b) {
        this.backends = b;
        return this;
    }

    /** Para pruebas: otro hardware. */
    UfbrCli withHardware(Hardware h) {
        this.hardware = h;
        return this;
    }

    public static void main(String[] args) {
        System.exit(new UfbrCli(System.out, System.err, new ToolInventory()).run(args));
    }

    public int run(String[] args) {
        if (args.length == 0) {
            printHelp();
            return EXIT_OK;
        }
        String cmd = args[0];
        List<String> rest = Arrays.asList(args).subList(1, args.length);
        return switch (cmd) {
            case "help", "-h", "--help" -> {
                printHelp();
                yield EXIT_OK;
            }
            case "version", "--version", "-V" -> {
                out.println("ufbr " + VERSION);
                yield EXIT_OK;
            }
            case "doctor" -> doctor(rest);
            case "boards" -> usage(() -> new BoardsCommand(out, err, boards, services).run(rest));
            case "import" -> usage(() -> new ImportCommand(out, err).run(rest));
            case "ports" -> usage(() -> new PortsCommand(out, err, analyzers).run(rest));
            case "map" -> usage(() -> new MapCommand(out, err, boards, analyzers, services).run(rest));
            case "adapt" -> usage(() -> new AdaptCommand(out, err, boards, analyzers, services).run(rest));
            case "build" -> usage(() -> new BuildCommand(out, err, boards, analyzers, services, backends, hardware)
                    .run(rest));
            case "synth" -> usage(() -> new SynthCommand(out, err, analyzers, backends.tools()).run(rest));
            case "program" -> usage(() -> new ProgramCommand(out, err, boards, analyzers, services, hardware)
                    .run(rest));
            case "detect" -> usage(() -> new DetectCommand(out, err, boards, hardware.usb(), hardware.tool(),
                    hardware.known(), services).run(rest));
            default -> {
                err.println("ufbr: comando desconocido '" + cmd + "'. Usa 'ufbr help'.");
                yield EXIT_USAGE;
            }
        };
    }

    private interface Command {
        int run() throws Args.UsageException;
    }

    /** Ejecuta un subcomando convirtiendo los errores de uso en mensaje + código 2. */
    private int usage(Command c) {
        try {
            return c.run();
        } catch (Args.UsageException ex) {
            err.println("ufbr: " + ex.getMessage());
            return EXIT_USAGE;
        }
    }

    private void printHelp() {
        out.println("""
                ufbr %s — Universal FPGA Board Recognition

                Escribe VHDL, conecta la tarjeta y programa la FPGA sin crear proyectos,
                elegir el part ni escribir archivos de restricciones.

                Uso: ufbr <comando> [opciones]

                Comandos:
                  boards [list]          Lista las tarjetas conocidas
                  boards show <id>       Muestra una tarjeta: FPGA, relojes, recursos y confianza de cada dato
                  boards check [<id>|<archivo.yaml>...] [--verbose]
                                         Valida esquema, reglas y citas de las fuentes
                  boards search <texto>  Busca en el catálogo de internet (LiteX-boards): nombre o chip
                  boards install <id>... Descarga e instala tarjetas del catálogo (se mantienen)
                  boards remove <id>...  Desinstala tarjetas descargadas
                  boards keep <id>...    Mantiene tarjetas instaladas (no se borran solas)
                  boards unkeep <id>...  Deja que UFBR las borre cuando no se usen
                  boards prune           Desinstala ya las tarjetas que no se mantienen
                  boards update          Vuelve a descargar el catálogo
                  import <archivo> --id <id> [--as <ruta-citada>] [--url <url>] [-o <salida.yaml>]
                                         Genera un borrador de tarjeta desde un XDC master o una
                                         plataforma de LiteX-boards (.py)
                  ports <top.vhd> [--no-ghdl]
                                         Muestra la entidad superior: genéricos y puertos con su ancho
                  map <top.vhd> --board <id> [--allow-unverified] [--no-ghdl]
                                         Asigna cada bit de la entidad superior a un pin de la tarjeta
                                         (por nombre o con anotaciones -- ufbr: port=... resource=...)
                  adapt <top.vhd> --board <id> [--write | -o <salida.vhd>] [--no-ghdl]
                                         Reescribe el VHDL para la tarjeta (como «Adaptar» en la GUI):
                                         anota los puertos que no se conectan solos, ajusta los que tienen
                                         más bits que pines libres, las constantes de frecuencia y los
                                         números de ciclos. Sin --write ni -o solo muestra los cambios
                  build <top.vhd> --board <id> [--backend <id>] [-o <dir>] [--dry-run] [--allow-unverified]
                        [--allow-timing-fail] [--program [--busdev <bus:dev>] [--cable <cable>]]
                                         Genera las restricciones y los scripts y compila hasta el
                                         bitstream (por defecto en <carpeta del VHDL>/build/<tarjeta>);
                                         después muestra tiempos y ocupación. Falla si un reloj no
                                         cumple tiempos, salvo con --allow-timing-fail. --dry-run solo
                                         muestra qué haría. Backends: openxc7 (libre, serie 7 de
                                         Xilinx) y vivado. --program carga el resultado en la tarjeta
                  synth <top.vhd> --part <chip> [-o <dir>] [--dry-run]
                                         Sintetiza para un chip sin tarjeta (cuando detect solo sabe el
                                         chip): comprueba el VHDL y muestra la ocupación; sin pines no
                                         hay bitstream
                  program <bitstream> --board <id> [--busdev <bus:dev>] [--cable <cable>] [--dry-run]
                                         Carga el bitstream en la SRAM de la FPGA (volátil) con
                                         openFPGALoader, tras comprobar que el bitstream y el chip de la
                                         cadena JTAG son los de la tarjeta. Usa el adaptador recordado
                                         para ella (detect / «Conexiones FPGA») o el único conectado
                  detect [--all] [--busdev <bus:dev> --cable <cable> [--remember <id>]] [--offline]
                                         Lista los USB y marca los adaptadores JTAG; con --busdev lee la
                                         cadena JTAG (chip) y desempata por el USB (tabla de apio y
                                         openFPGALoader): «es esta tarjeta», «es una de estas» o «solo sé
                                         el chip». Sin chip (iCE40) reconoce solo por USB. Busca en internet
                                         la tarjeta si no está instalada. --remember <id> recuerda que ese
                                         adaptador es esa tarjeta (solo si es una de las candidatas)
                  detect --busdev <bus:dev> --forget
                                         Olvida el adaptador
                  doctor                 Muestra qué herramientas (libres y de fabricante) hay instaladas
                  version                Muestra la versión
                  help                   Muestra esta ayuda

                Opción común: --boards-dir <dir> usa otra base de tarjetas (también UFBR_BOARDS).

                Tarjetas: UFBR no trae cientos de tarjetas. Las descarga del catálogo de
                LiteX-boards cuando reconoce una (detect) o cuando se nombra (map --board), y
                borra las descargadas que dejan de usarse, salvo las que se mantienen (keep).
                Se guardan en %s.

                """.formatted(VERSION, BoardService.dataDir()).stripTrailing());
    }

    private int doctor(List<String> args) {
        if (!args.isEmpty()) {
            err.println("ufbr doctor: no admite argumentos.");
            return EXIT_USAGE;
        }
        ExternalTool.Role current = null;
        for (ToolInventory.Status s : inventory.scan()) {
            if (s.tool().role() != current) {
                current = s.tool().role();
                out.println();
                out.println(current.label + ":");
            }
            String state = s.installed()
                    ? "✔ " + s.version().orElse("instalado") + "  (" + s.path().get() + ")"
                    : "✘ no encontrado";
            out.printf("  %-20s %s%n", s.tool().executable(), state);
        }
        out.println();
        out.println("Cada herramienta se puede indicar con -D<nombre>.path=... o con la variable");
        out.println("de entorno <NOMBRE> (p. ej. GHDL=/opt/ghdl/bin/ghdl) si no está en el PATH.");
        return EXIT_OK;
    }
}
