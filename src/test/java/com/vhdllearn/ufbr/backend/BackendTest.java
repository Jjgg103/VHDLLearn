package com.vhdllearn.ufbr.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Annotation;
import com.vhdllearn.ufbr.mapping.Mapper;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Confidence;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.Fpga;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BackendTest {

    private static Board pynq;

    private static final String BLINKY = """
            library ieee; use ieee.std_logic_1164.all;
            entity Blinky is
              port (CLK : in std_logic;
                    led : out std_logic_vector(1 downto 0));
            end;
            architecture a of Blinky is begin led <= (others => CLK); end;
            """;

    /** Todas las herramientas "instaladas" en /fake/bin. */
    private static final Function<String, Optional<Path>> ALL_TOOLS = n -> Optional.of(Path.of("/fake/bin", n));
    private static final Function<String, Optional<Path>> NO_TOOLS = n -> Optional.empty();

    @BeforeAll
    static void load() {
        BoardRepository.Entry e = BoardRepository.fromDirectory(Path.of("boards")).find("pynq-z2").orElseThrow();
        assertTrue(e.result().ok(), e.result().problems().toString());
        pynq = e.result().board().orElseThrow();
    }

    private static BuildRequest request(Board b, String vhdl, Path source, Path out, boolean allowUnverified) {
        HdlAnalyzer.Analysis a = new HdlAnalyzer(Optional::empty).analyze(vhdl, "top.vhd");
        assertTrue(a.ok(), a.problems().toString());
        TopLevel top = a.top().orElseThrow();
        Annotation.Parsed ann = Annotation.parse(vhdl, "top.vhd");
        Mapping m = Mapper.map(top, b, ann.annotations(), "top.vhd", new Mapper.Options(allowUnverified));
        assertTrue(m.ok(), m.problems().toString());
        return new BuildRequest(b, top, m, source, vhdl, out, allowUnverified);
    }

    private static BuildRequest request(Path out) {
        return request(pynq, BLINKY, Path.of("/proyecto/blinky.vhd"), out, false);
    }

    /** Paquete openXC7 mínimo: índice con el xc7z020clg400-1 y, si se pide, su chipdb y su base. */
    private static Path fakePackage(Path dir, boolean withChipdb) throws IOException {
        Files.writeString(dir.resolve(OpenXc7Package.INDEX), """
                {"release-tag": "2026-09-24", "parts": {
                  "xc7z020clg400-1": {"family": "zynq7", "chipdb": "xc7z020clg400.bin", "generated": true,
                                      "asset": "apio-xilinx-chipdb-xc7z020clg400-20260924.bin.tgz"},
                  "xc7z020clg484-1": {"family": "zynq7", "chipdb": "xc7z020clg484.bin", "generated": false}}}
                """);
        Files.writeString(dir.resolve("BUILD-INFO.json"), "{\"build-repo\": \"fpgawars/tools-openxc7\"}");
        Files.createDirectories(dir.resolve(OpenXc7Package.PRJXRAY_DB).resolve("zynq7/xc7z020clg400-1"));
        if (withChipdb) {
            Files.createDirectories(dir.resolve("chipdb"));
            Files.writeString(dir.resolve("chipdb/xc7z020clg400.bin"), "");
        }
        return dir;
    }

    private static OpenXc7Backend openxc7(Path pkg, Function<String, Optional<Path>> tools) {
        return new OpenXc7Backend(tools, () -> OpenXc7Package.at(pkg));
    }

    private static boolean has(List<Problem> ps, Problem.Severity s, String text) {
        return ps.stream().anyMatch(p -> p.severity() == s && p.message().contains(text));
    }

    // ------------------------------------------------------------------- XDC

    @Test
    void periodoDelReloj() {
        assertEquals("8", XdcWriter.periodNs(125_000_000));
        assertEquals("10", XdcWriter.periodNs(100_000_000));
        assertEquals("83.333", XdcWriter.periodNs(12_000_000));
        assertEquals("37.037", XdcWriter.periodNs(27_000_000));
    }

    @Test
    void xdcConPinesRelojYCitas() {
        BuildRequest r = request(Path.of("/tmp/x"));
        XdcWriter.Result x = XdcWriter.write(pynq, r.mapping(), "openxc7", b -> b);
        assertEquals(3, x.pins());
        assertEquals(1, x.clocks());
        assertTrue(x.problems().isEmpty(), x.problems().toString());
        String clk = pynq.clock("sysclk").orElseThrow().pin().pin();
        assertTrue(x.text().contains("set_property -dict {PACKAGE_PIN " + clk + " IOSTANDARD LVCMOS33}"
                + " [get_ports {CLK}]"), x.text());
        assertTrue(x.text().contains("create_clock -period 8 -name sysclk [get_ports {CLK}]"), x.text());
        String led0 = pynq.resource("led").orElseThrow().pins().stream().filter(p -> p.index() == 0)
                .findFirst().orElseThrow().pin();
        assertTrue(x.text().contains("PACKAGE_PIN " + led0 + " IOSTANDARD LVCMOS33} [get_ports {led[0]}]"), x.text());
        // Cada pin, con el recurso y la cita de la que sale.
        assertTrue(x.text().matches("(?s).*# led\\[0\\] → led\\[0\\] \\(documented, sources/pynq-z2/.*:\\d+\\).*"),
                x.text());
    }

    // ------------------------------------------------------------------- part

    @Test
    void partDeXilinxDesdeLasPiezasDelModelo() {
        Fact<String> x = Fact.documented("xilinx", "s");
        Fpga litex = new Fpga(x, Fact.unknown(), Fact.documented("xc7z020", "s"), Fact.documented("clg400", "s"),
                Fact.documented("-1", "s"), Fact.documented("xc7z020-clg400-1", "s"));
        assertEquals(Optional.of("xc7z020clg400-1"), XilinxPart.of(litex, false).part());

        Fpga inferred = new Fpga(x, Fact.unknown(), Fact.documented("XC7A35T", "s"), Fact.documented("csg324", "s"),
                new Fact<>("1", Confidence.INFERRED, "deducido"), Fact.unknown());
        XilinxPart.Result strict = XilinxPart.of(inferred, false);
        assertTrue(strict.part().isEmpty());
        assertTrue(has(strict.problems(), Problem.Severity.ERROR, "--allow-unverified"));
        XilinxPart.Result loose = XilinxPart.of(inferred, true);
        assertEquals(Optional.of("xc7a35tcsg324-1"), loose.part());
        assertTrue(has(loose.problems(), Problem.Severity.WARNING, "no verificado"));

        Fpga noSpeed = new Fpga(x, Fact.unknown(), Fact.documented("xc7a35t", "s"), Fact.documented("csg324", "s"),
                Fact.unknown(), Fact.unknown());
        assertTrue(has(XilinxPart.of(noSpeed, true).problems(), Problem.Severity.ERROR, "grado de velocidad"));
    }

    // ------------------------------------------------------------------- openxc7

    @Test
    void openxc7PlanCompleto(@TempDir Path tmp) throws IOException {
        Path pkg = fakePackage(Files.createDirectory(tmp.resolve("openxc7")), true);
        BuildPlan p = openxc7(pkg, ALL_TOOLS).plan(request(tmp.resolve("build")));
        assertTrue(p.ok(), p.problems().toString());
        assertEquals("xc7z020clg400-1", p.part());
        assertEquals(List.of("src/blinky.vhd", "Blinky.xdc", "synth.ys"),
                p.files().stream().map(BuildPlan.GeneratedFile::path).toList());
        assertTrue(p.files().get(2).content().contains("ghdl --std=08 src/blinky.vhd -e Blinky"));
        assertTrue(p.files().get(2).content().contains("synth_xilinx -flatten -abc9 -arch xc7 -top Blinky"));
        assertEquals("Blinky.bit", p.bitstream());

        List<List<String>> cmds = p.steps().stream().map(BuildPlan.Step::command).toList();
        assertEquals(List.of("/fake/bin/yosys", "-m", "ghdl", "-s", "synth.ys"), cmds.get(0));
        assertEquals(List.of("/fake/bin/nextpnr-xilinx", "--chipdb", pkg.resolve("chipdb/xc7z020clg400.bin").toString(),
                "--xdc", "Blinky.xdc", "--json", "Blinky.json", "--fasm", "Blinky.fasm", "--report", "report.json"),
                cmds.get(1));
        String db = pkg.resolve(OpenXc7Package.PRJXRAY_DB).resolve("zynq7").toString();
        assertEquals(List.of("/fake/bin/fasm2frames", "--part", "xc7z020clg400-1", "--db-root", db,
                "Blinky.fasm", "Blinky.frames"), cmds.get(2));
        assertEquals(java.util.Map.of("PYTHONHASHSEED", "0"), p.steps().get(2).env());
        assertEquals(List.of("/fake/bin/xc7frames2bit", "--part_file", db + "/xc7z020clg400-1/part.yaml",
                "--part_name", "xc7z020clg400-1", "--frm_file", "Blinky.frames", "--output_file", "Blinky.bit"),
                cmds.get(3));
        assertTrue(has(p.problems(), Problem.Severity.NOTE, "Zynq"));
    }

    @Test
    void openxc7ExplicaLoQueFalta(@TempDir Path tmp) throws IOException {
        Path pkg = fakePackage(Files.createDirectory(tmp.resolve("openxc7")), false);
        BuildPlan p = openxc7(pkg, NO_TOOLS).plan(request(tmp.resolve("build")));
        assertFalse(p.ok());
        assertTrue(has(p.problems(), Problem.Severity.ERROR, "falta la chipdb"), p.problems().toString());
        assertTrue(has(p.problems(), Problem.Severity.ERROR, "https://github.com/fpgawars/tools-openxc7/releases/"
                + "download/2026-09-24/apio-xilinx-chipdb-xc7z020clg400-20260924.bin.tgz"), p.problems().toString());
        for (String t : List.of("yosys", "nextpnr-xilinx", "fasm2frames", "xc7frames2bit")) {
            assertTrue(has(p.problems(), Problem.Severity.ERROR, "falta " + t), t);
        }
        // Sin herramientas, el plan se puede enseñar igual (con los nombres a secas).
        assertEquals("yosys", p.steps().getFirst().command().getFirst());

        BuildPlan none = new OpenXc7Backend(ALL_TOOLS, Optional::empty).plan(request(tmp.resolve("b2")));
        assertTrue(has(none.problems(), Problem.Severity.ERROR, "no se encuentra el paquete openXC7"));
    }

    @Test
    void openxc7PartNoPublicadoONoAdmitido(@TempDir Path tmp) throws IOException {
        Path pkg = fakePackage(Files.createDirectory(tmp.resolve("openxc7")), true);
        Fact<String> x = Fact.documented("xilinx", "s");
        Board clg484 = withFpga(new Fpga(x, Fact.unknown(), Fact.documented("xc7z020", "s"),
                Fact.documented("clg484", "s"), Fact.documented("-1", "s"), Fact.unknown()));
        BuildPlan p = openxc7(pkg, ALL_TOOLS).plan(request(clg484, BLINKY, Path.of("a.vhd"), tmp, false));
        assertTrue(has(p.problems(), Problem.Severity.ERROR, "no publica su chipdb"), p.problems().toString());

        Board artix = withFpga(new Fpga(x, Fact.unknown(), Fact.documented("xc7a35t", "s"),
                Fact.documented("csg324", "s"), Fact.documented("-1", "s"), Fact.unknown()));
        BuildPlan q = openxc7(pkg, ALL_TOOLS).plan(request(artix, BLINKY, Path.of("a.vhd"), tmp, false));
        assertTrue(has(q.problems(), Problem.Severity.ERROR, "no admite el part xc7a35tcsg324-1"), q.problems().toString());
        assertFalse(has(q.problems(), Problem.Severity.NOTE, "Zynq"));
    }

    @Test
    void openxc7SoloSerie7DeXilinx() {
        OpenXc7Backend b = new OpenXc7Backend(ALL_TOOLS, Optional::empty);
        assertTrue(b.unsupported(pynq).isEmpty());
        Fact<String> u = Fact.unknown();
        Board ice40 = withFpga(new Fpga(Fact.documented("lattice", "s"), u, Fact.documented("ice40up5k", "s"), u, u, u));
        assertEquals(Optional.of("solo FPGAs de Xilinx"), b.unsupported(ice40));
        Board us = withFpga(new Fpga(Fact.documented("xilinx", "s"), u, Fact.documented("xcku040", "s"), u, u, u));
        assertTrue(b.unsupported(us).orElseThrow().contains("solo la serie 7"));
        assertTrue(new VivadoBackend(ALL_TOOLS).unsupported(us).isEmpty());
    }

    @Test
    void nombreDelArchivoSinEspacios(@TempDir Path tmp) throws IOException {
        Path pkg = fakePackage(Files.createDirectory(tmp.resolve("openxc7")), true);
        BuildPlan p = openxc7(pkg, ALL_TOOLS).plan(request(pynq, BLINKY, Path.of("/mis cosas/diseño 1.vhd"), tmp,
                false));
        assertEquals("src/dise_o_1.vhd", p.files().getFirst().path());
        assertTrue(p.files().get(2).content().contains("ghdl --std=08 src/dise_o_1.vhd -e Blinky"));
        assertEquals("_-x.vhd", Sources.safeName(Path.of("-x.vhd")));   // que no parezca una opción
    }

    // ------------------------------------------------------------------- vivado

    @Test
    void vivadoTclNoProyecto(@TempDir Path tmp) {
        BuildPlan p = new VivadoBackend(ALL_TOOLS).plan(request(tmp));
        assertTrue(p.ok(), p.problems().toString());
        String tcl = p.files().stream().filter(f -> f.path().equals("build.tcl")).findFirst().orElseThrow().content();
        assertTrue(tcl.contains("read_vhdl -vhdl2008 {src/blinky.vhd}"), tcl);
        assertTrue(tcl.contains("read_xdc {Blinky.xdc}"), tcl);
        assertTrue(tcl.contains("synth_design -top Blinky -part xc7z020clg400-1"), tcl);
        assertTrue(tcl.contains("write_bitstream -force {Blinky.bit}"), tcl);
        assertEquals(List.of("/fake/bin/vivado", "-mode", "batch", "-nojournal", "-log", "vivado.log",
                "-source", "build.tcl"), p.steps().getFirst().command());
        assertTrue(has(p.problems(), Problem.Severity.NOTE, "no se ha probado"));
        assertTrue(has(new VivadoBackend(NO_TOOLS).plan(request(tmp)).problems(), Problem.Severity.ERROR,
                "falta vivado"));
    }

    // ------------------------------------------------------------------- elección

    @Test
    void eligeElPrimeroInstalado() {
        Function<String, Optional<Path>> onlyVivado = n -> n.equals("vivado") ? Optional.of(Path.of("/v")) : Optional.empty();
        assertEquals("vivado", Backends.standard(onlyVivado).choose(pynq).orElseThrow().id());
        assertEquals("openxc7", Backends.standard(ALL_TOOLS).choose(pynq).orElseThrow().id());
        // Si no hay nada instalado, el libre: su plan dirá qué falta.
        assertEquals("openxc7", Backends.standard(NO_TOOLS).choose(pynq).orElseThrow().id());
        Fact<String> u = Fact.unknown();
        Board ice40 = withFpga(new Fpga(Fact.documented("lattice", "s"), u, u, u, u, u));
        assertTrue(Backends.standard(ALL_TOOLS).choose(ice40).isEmpty());
    }

    // ------------------------------------------------------------------- ejecución

    /** Plan con pasos de /bin/sh, para probar BuildRunner sin herramientas de FPGA. */
    private static BuildPlan shellPlan(Path out, String... scripts) {
        List<BuildPlan.Step> steps = new java.util.ArrayList<>();
        for (int i = 0; i < scripts.length; i++) {
            steps.add(new BuildPlan.Step("paso " + (i + 1), List.of("/bin/sh", "-c", scripts[i]),
                    "logs/paso" + (i + 1) + ".log", 30));
        }
        return new BuildPlan("prueba", "x", out,
                List.of(new BuildPlan.GeneratedFile("in.txt", "hola\n", "entrada", null)), steps, "top.bit", List.of());
    }

    private static final BuildRunner.Listener QUIET = new BuildRunner.Listener() {
        @Override
        public void stepStarted(int index, int total, BuildPlan.Step step) {
        }

        @Override
        public void stepFinished(int index, int total, BuildPlan.Step step, BuildRunner.StepResult result) {
        }
    };

    @Test
    void ejecutaLosPasosEnElDirectorioDeCompilacion(@TempDir Path tmp) throws IOException {
        Path out = tmp.resolve("build/a b");
        BuildRunner.Result r = BuildRunner.run(shellPlan(out, "cat in.txt > mid.txt; echo uno", "cp mid.txt top.bit"),
                QUIET);
        assertTrue(r.ok(), r.message());
        assertEquals("hola\n", Files.readString(out.resolve("top.bit")));
        assertEquals(List.of("uno"), BuildRunner.tail(out.resolve("logs/paso1.log"), 5));
    }

    @Test
    void seDetieneEnElPasoQueFallaYBorraElBitstreamViejo(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("top.bit"), "viejo");
        BuildRunner.Result r = BuildRunner.run(shellPlan(tmp, "echo a; echo 'ERROR: algo' >&2; exit 3",
                "touch top.bit"), QUIET);
        assertFalse(r.ok());
        assertEquals("paso 1", r.failed().name());
        assertEquals("terminó con código 3", r.message());
        assertEquals(1, r.results().size());
        assertEquals(List.of("a", "ERROR: algo"), BuildRunner.tail(tmp.resolve("logs/paso1.log"), 5));
        assertFalse(Files.exists(tmp.resolve("top.bit")));
    }

    @Test
    void sinBitstreamNoHayExito(@TempDir Path tmp) throws IOException {
        BuildRunner.Result r = BuildRunner.run(shellPlan(tmp, "true"), QUIET);
        assertFalse(r.ok());
        assertTrue(r.message().contains("no está"), r.message());
        BuildRunner.Result missing = BuildRunner.run(new BuildPlan("p", "x", tmp, List.of(),
                List.of(new BuildPlan.Step("x", List.of(tmp.resolve("no-existe").toString()), "x.log", 5)),
                "top.bit", List.of()), QUIET);
        assertTrue(missing.message().startsWith("no se pudo lanzar"), missing.message());
    }

    @Test
    void losPasosRecibenSusVariablesDeEntorno(@TempDir Path tmp) throws IOException {
        BuildPlan p = new BuildPlan("p", "x", tmp, List.of(), List.of(new BuildPlan.Step("x",
                List.of("/bin/sh", "-c", "echo \"$UFBR_PRUEBA\" > top.bit"), "x.log", 5,
                java.util.Map.of("UFBR_PRUEBA", "hola"))), "top.bit", List.of());
        assertTrue(BuildRunner.run(p, QUIET).ok());
        assertEquals("hola\n", Files.readString(tmp.resolve("top.bit")));
    }

    // ------------------------------------------------------------------- informes

    private static final java.util.Map<String, Path> COPIES = java.util.Map.of("src/top.vhd",
            Path.of("/proyecto/mi top.vhd"));

    @Test
    void erroresDeGhdlConLaRutaOriginal() {
        List<String> log = List.of(
                "1. Executing GHDL.",
                "src/top.vhd:9:5:error: signal assignment not allowed here",
                "    led(0) <= '1';",
                "    ^",
                "src/top.vhd:3:29:warning: no assignment for port \"led\" [-Wnowrite]",
                "otro.vhd:1:1:error: esto no es una copia del usuario",
                "ERROR: vhdl import failed.");
        List<Problem> all = LogDiagnostics.parse(log, "Síntesis", COPIES, false);
        assertEquals(List.of(
                Problem.error("/proyecto/mi top.vhd:9:5", "signal assignment not allowed here"),
                Problem.warning("/proyecto/mi top.vhd:3:29", "no assignment for port \"led\" [-Wnowrite]")), all);
        assertEquals(1, LogDiagnostics.parse(log, "Síntesis", COPIES, true).size());
        // Sin errores de GHDL, el ERROR de la herramienta sí se enseña.
        assertEquals(List.of(Problem.error("Rutado", "Unable to place cell 'x'")), LogDiagnostics.parse(
                List.of("Info: ...", "ERROR: Unable to place cell 'x'", "ERROR: Unable to place cell 'x'"),
                "Rutado", COPIES, true));
    }

    private static final String REPORT_JSON = """
            {"critical_paths": [],
             "fmax": {"(internal) CLK": {"achieved": 256.94, "constraint": 125.0},
                      "c[3]": {"achieved": 746.83, "constraint": 12.0}},
             "utilization": {"SLICE_LUTX": {"available": 106400, "used": 72},
                             "SLICE_FFX": {"available": 106400, "used": 0},
                             "CARRY4": {"available": 13300, "used": 0},
                             "DSP48E1_DSP48E1": {"available": 220, "used": 2},
                             "PAD": {"available": 392, "used": 8}}}
            """;

    @Test
    void informeDeNextpnr(@TempDir Path tmp) throws IOException {
        Path f = Files.writeString(tmp.resolve("report.json"), REPORT_JSON);
        BuildReport r = NextpnrReport.read(f, request(tmp).mapping(), OpenXc7Backend.CELLS, List.of());
        assertTrue(r.available());
        assertEquals(List.of(new BuildReport.ClockTiming("CLK", "CLK", 256.94, 125.0),
                new BuildReport.ClockTiming("c[3]", null, 746.83, null)), r.clocks());
        assertTrue(r.meetsTiming());
        // LUT, biestables y pines siempre; CARRY4 sin usar, no; DSP usado, sí. Los pines, sin total.
        assertEquals(List.of("SLICE_LUTX", "SLICE_FFX", "DSP48E1_DSP48E1", "PAD"),
                r.usage().stream().map(BuildReport.Usage::cell).toList());
        assertEquals(0, r.usage().get(3).available());
        assertEquals(72 * 100.0 / 106400, r.usage().getFirst().percent(), 1e-9);
    }

    @Test
    void informeQueNoCumpleONoExiste(@TempDir Path tmp) throws IOException {
        Path f = Files.writeString(tmp.resolve("report.json"),
                "{\"fmax\": {\"(internal) CLK\": {\"achieved\": 23.1, \"constraint\": 125.0}}}");
        BuildReport r = NextpnrReport.read(f, request(tmp).mapping(), OpenXc7Backend.CELLS, List.of());
        assertFalse(r.meetsTiming());
        BuildReport none = NextpnrReport.read(tmp.resolve("no.json"), request(tmp).mapping(), OpenXc7Backend.CELLS,
                List.of());
        assertFalse(none.available());
        assertTrue(has(none.problems(), Problem.Severity.WARNING, "no se comprueban los tiempos"));
    }

    @Test
    void falloConocidoDeFasm2frames(@TempDir Path tmp) throws IOException {
        Path pkg = fakePackage(Files.createDirectory(tmp.resolve("openxc7")), true);
        OpenXc7Backend b = openxc7(pkg, ALL_TOOLS);
        BuildPlan p = b.plan(request(tmp.resolve("build")));
        BuildPlan.Step frames = p.steps().get(2);
        Files.createDirectories(p.outDir());
        Files.writeString(p.outDir().resolve(frames.log()), """
                  File ".../prjxray/grid.py", line 116, in gridinfo_at_tilename
                    return self.tileinfo[tilename]
                KeyError: 'INT_L_X62Y156'
                """);
        List<Problem> k = b.knownIssues(p, frames);
        assertTrue(has(k, Problem.Severity.NOTE, "fallo conocido de fasm2frames"), k.toString());
        assertTrue(has(k, Problem.Severity.NOTE, "INT_L_X62Y156"), k.toString());
        assertTrue(b.knownIssues(p, p.steps().getFirst()).isEmpty());
    }

    private static Board withFpga(Fpga f) {
        return new Board(pynq.schemaVersion(), "prueba", pynq.board(), f, pynq.clocks(), pynq.resources(),
                pynq.sources());
    }
}
