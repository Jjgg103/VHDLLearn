package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.model.Board;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Vivado en modo no proyecto: un script Tcl con {@code read_vhdl -vhdl2008}
 * (igual que {@code ghdl --std=08}), {@code synth_design}, {@code opt_design},
 * {@code place_design}, {@code route_design}, los informes de tiempos y
 * ocupación y {@code write_bitstream}.
 *
 * <p>Es un backend opcional más, no el de referencia: en la máquina donde se
 * desarrolla UFBR no hay Vivado, así que el script <b>no se ha ejecutado
 * nunca</b>. El plan lo dice con una nota.
 */
public final class VivadoBackend implements Backend {

    public static final String ID = "vivado";

    private final Function<String, Optional<Path>> tools;

    public VivadoBackend(Function<String, Optional<Path>> tools) {
        this.tools = tools;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "AMD/Xilinx Vivado (modo no proyecto)";
    }

    @Override
    public Optional<String> unsupported(Board board) {
        return XilinxPart.isXilinx(board.fpga()) ? Optional.empty() : Optional.of("solo FPGAs de Xilinx");
    }

    @Override
    public List<String> requiredTools() {
        return List.of("vivado");
    }

    @Override
    public BuildPlan plan(BuildRequest r) {
        List<Problem> problems = new ArrayList<>();
        unsupported(r.board()).ifPresent(why -> problems.add(Problem.error("fpga", "el backend " + ID
                + " no sirve para " + r.board().id() + ": " + why)));
        XilinxPart.Result xp = XilinxPart.of(r.board().fpga(), r.allowUnverified());
        problems.addAll(xp.problems());
        String part = xp.part().orElse("?");

        String top = r.top().entity();
        String src = "src/" + Sources.safeName(r.source());
        XdcWriter.Result xdc = XdcWriter.write(r.board(), r.mapping(), ID, bit -> bit);
        problems.addAll(xdc.problems());

        String tcl = """
                # Compilación generada por ufbr build (backend vivado, modo no proyecto).
                read_vhdl -vhdl2008 {%s}
                read_xdc {%s.xdc}
                synth_design -top %s -part %s
                opt_design
                place_design
                route_design
                report_timing_summary -file timing.rpt
                report_utilization -file utilization.rpt
                write_bitstream -force {%s.bit}
                """.formatted(src, top, top, part, top);

        List<BuildPlan.GeneratedFile> files = List.of(
                new BuildPlan.GeneratedFile(src, r.sourceText(), "copia del diseño", r.source()),
                new BuildPlan.GeneratedFile(top + ".xdc", xdc.text(),
                        "restricciones: " + xdc.pins() + " pin(es), " + xdc.clocks() + " reloj(es)", null),
                new BuildPlan.GeneratedFile("build.tcl", tcl, "script de Vivado", null));

        Optional<Path> vivado = tools.apply("vivado");
        if (vivado.isEmpty()) {
            problems.add(Problem.error(ID, "falta vivado (ufbr doctor)"));
        }
        List<BuildPlan.Step> steps = List.of(new BuildPlan.Step("Síntesis, implementación y bitstream (Vivado)",
                List.of(vivado.map(Path::toString).orElse("vivado"), "-mode", "batch", "-nojournal",
                        "-log", "vivado.log", "-source", "build.tcl"), "vivado.out", 7200));
        problems.add(Problem.note(ID, "el backend vivado no se ha probado nunca con Vivado real; si falla,"
                + " el script está en build.tcl"));
        return new BuildPlan(ID, part, r.outDir(), files, steps, top + ".bit", problems);
    }
}
