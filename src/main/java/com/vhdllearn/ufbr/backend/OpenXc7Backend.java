package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.model.Board;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Flujo libre para la serie 7 de Xilinx (Artix-7, Spartan-7, Kintex-7, Zynq-7000):
 *
 * <ol>
 *   <li>{@code yosys -m ghdl}: el plugin de GHDL lee el VHDL y {@code synth_xilinx}
 *       sintetiza a una netlist JSON. Se usa el plugin, no {@code ghdl --synth
 *       --out=verilog}, porque este aplana {@code std_logic_vector(0 downto 0)} a un
 *       escalar y el XDC ya no encontraría {@code led[0]}.</li>
 *   <li>{@code nextpnr-xilinx}: coloca y enruta con el XDC y escribe FASM.</li>
 *   <li>{@code fasm2frames} (Project X-Ray): FASM → frames.</li>
 *   <li>{@code xc7frames2bit}: frames → {@code .bit}.</li>
 * </ol>
 *
 * Comprobado el 2026-11-12 con una PYNQ-Z1 (xc7z020clg400-1) y el paquete
 * openXC7 de apio 2026-09-24.
 */
public final class OpenXc7Backend implements Backend {

    public static final String ID = "openxc7";

    private static final List<String> TOOLS = List.of("yosys", "nextpnr-xilinx", "fasm2frames", "xc7frames2bit");

    private final Function<String, Optional<Path>> tools;
    private final Supplier<Optional<OpenXc7Package>> pkg;

    public OpenXc7Backend(Function<String, Optional<Path>> tools) {
        this(tools, () -> OpenXc7Package.locate(tools));
    }

    /** Para pruebas: paquete inyectado. */
    public OpenXc7Backend(Function<String, Optional<Path>> tools, Supplier<Optional<OpenXc7Package>> pkg) {
        this.tools = tools;
        this.pkg = pkg;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "flujo libre: GHDL + yosys, nextpnr-xilinx y Project X-Ray (openXC7)";
    }

    @Override
    public Optional<String> unsupported(Board board) {
        if (!XilinxPart.isXilinx(board.fpga())) {
            return Optional.of("solo FPGAs de Xilinx");
        }
        String dev = board.fpga().device().value();
        if (dev == null || !dev.toLowerCase(Locale.ROOT).matches("xc7[aszk].*")) {
            return Optional.of("solo la serie 7 (xc7a, xc7s, xc7k, xc7z); " + (dev == null ? "dispositivo desconocido"
                    : dev + " no lo es"));
        }
        return Optional.empty();
    }

    @Override
    public List<String> requiredTools() {
        return TOOLS;
    }

    @Override
    public BuildPlan plan(BuildRequest r) {
        List<Problem> problems = new ArrayList<>();
        unsupported(r.board()).ifPresent(why -> problems.add(Problem.error("fpga", "el backend " + ID
                + " no sirve para " + r.board().id() + ": " + why)));
        XilinxPart.Result xp = XilinxPart.of(r.board().fpga(), r.allowUnverified());
        problems.addAll(xp.problems());
        String part = xp.part().orElse("?");

        // Paquete openXC7: chipdb y base de Project X-Ray del part.
        String chipdb = "<chipdb>";
        String dbRoot = "<prjxray-db>";
        Optional<OpenXc7Package> p = pkg.get();
        if (p.isEmpty()) {
            problems.add(Problem.error(ID, "no se encuentra el paquete openXC7 (" + OpenXc7Package.INDEX
                    + "); instálalo con apio (apio packages install) o indica su directorio con OPENXC7_HOME"));
        } else if (xp.part().isPresent()) {
            Optional<OpenXc7Package.Part> info = p.get().part(part);
            if (info.isEmpty()) {
                problems.add(Problem.error(ID, "openXC7 " + p.get().release() + " no admite el part " + part));
            } else {
                Path db = p.get().chipdb(info.get());
                chipdb = db.toString();
                dbRoot = p.get().prjxrayDb(info.get()).toString();
                if (!Files.isRegularFile(db)) {
                    problems.add(Problem.error(ID, info.get().generated()
                            ? "falta la chipdb " + db + ". Descárgala de " + p.get().assetUrl(info.get())
                            + " (un .tar.gz con el archivo dentro) y déjala en " + db.getParent()
                            + "; también la baja «apio build» con una tarjeta de ese chip"
                            : "openXC7 " + p.get().release() + " admite " + part
                            + " pero no publica su chipdb; hay que generarla con nextpnr-xilinx (bbasm)"));
                }
                if (!Files.isDirectory(p.get().prjxrayDb(info.get()).resolve(part))) {
                    problems.add(Problem.error(ID, "falta la base de Project X-Ray de " + part + " en " + dbRoot));
                }
            }
        }

        // El plugin de GHDL nombra el módulo y los puertos como están declarados
        // (Top, CLK, LED[0]), sin pasarlos a minúsculas: comprobado con GHDL 7.0-dev.
        String top = r.top().entity();
        String src = "src/" + Sources.safeName(r.source());
        XdcWriter.Result xdc = XdcWriter.write(r.board(), r.mapping(), ID, bit -> bit);
        problems.addAll(xdc.problems());

        String ys = """
                # Síntesis generada por ufbr build (backend openxc7).
                ghdl --std=08 %s -e %s
                synth_xilinx -flatten -abc9 -arch xc7 -top %s
                write_json %s.json
                """.formatted(src, top, top, top);

        List<BuildPlan.GeneratedFile> files = List.of(
                new BuildPlan.GeneratedFile(src, r.sourceText(), "copia del diseño", false),
                new BuildPlan.GeneratedFile(top + ".xdc", xdc.text(),
                        "restricciones: " + xdc.pins() + " pin(es), " + xdc.clocks() + " reloj(es)", true),
                new BuildPlan.GeneratedFile("synth.ys", ys, "script de yosys", true));

        List<BuildPlan.Step> steps = List.of(
                new BuildPlan.Step("Síntesis (GHDL + yosys)",
                        List.of(tool("yosys", problems), "-m", "ghdl", "-s", "synth.ys"), "synth.log", 1800),
                new BuildPlan.Step("Colocación y rutado (nextpnr-xilinx)",
                        List.of(tool("nextpnr-xilinx", problems), "--chipdb", chipdb, "--xdc", top + ".xdc",
                                "--json", top + ".json", "--fasm", top + ".fasm", "--report", "report.json"),
                        "pnr.log", 3600),
                new BuildPlan.Step("Frames (fasm2frames)",
                        List.of(tool("fasm2frames", problems), "--part", part, "--db-root", dbRoot,
                                top + ".fasm", top + ".frames"), "fasm2frames.log", 900),
                new BuildPlan.Step("Bitstream (xc7frames2bit)",
                        List.of(tool("xc7frames2bit", problems), "--part_file", dbRoot + "/" + part + "/part.yaml",
                                "--part_name", part, "--frm_file", top + ".frames", "--output_file", top + ".bit"),
                        "frames2bit.log", 600));

        if (r.board().fpga().device().value() != null
                && r.board().fpga().device().value().toLowerCase(Locale.ROOT).startsWith("xc7z")) {
            problems.add(Problem.note(ID, "Zynq: el bitstream solo configura la lógica (PL); el procesador (PS)"
                    + " no se inicializa, así que el diseño no puede usar sus relojes ni sus periféricos"));
        }
        return new BuildPlan(ID, part, r.outDir(), files, steps, top + ".bit", problems);
    }

    private String tool(String name, List<Problem> problems) {
        Optional<Path> p = tools.apply(name);
        if (p.isEmpty()) {
            problems.add(Problem.error(ID, "falta " + name + " (ufbr doctor); instala oss-cad-suite y openXC7"
                    + " con apio"));
            return name;
        }
        return p.get().toString();
    }
}
