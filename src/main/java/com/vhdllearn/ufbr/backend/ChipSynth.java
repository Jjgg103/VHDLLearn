package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Síntesis para un chip sin tarjeta: la respuesta «solo sé el chip» del
 * reconocimiento. Sin tarjeta no hay pines, así que no hay colocación, rutado
 * ni bitstream; pero sí se puede comprobar que el VHDL es sintetizable y ver
 * cuántos recursos ocupa en esa familia.
 *
 * <p>Usa {@code yosys -m ghdl} con la orden de síntesis de la familia
 * ({@code synth_xilinx}, {@code synth_ice40}, {@code synth_ecp5},
 * {@code synth_gowin}) o, si no se conoce, la genérica {@code synth}.
 */
public final class ChipSynth {

    /** Archivo con la salida de {@code stat}. */
    public static final String STAT = "stat.txt";

    private ChipSynth() {
    }

    /**
     * Familia de un chip, por el principio de su nombre.
     *
     * @param id      identificador corto
     * @param command orden de yosys, con {@code %s} para la entidad superior
     */
    public record Family(String id, String label, String command) {
    }

    public static Family family(String part) {
        String p = part.toLowerCase(Locale.ROOT).replace("-", "");
        if (p.matches("xc7[aszk].*|xc7z.*")) {
            return new Family("xc7", "Xilinx serie 7", "synth_xilinx -flatten -abc9 -arch xc7 -top %s");
        }
        if (p.startsWith("xc6s")) {
            return new Family("xc6s", "Xilinx Spartan-6", "synth_xilinx -flatten -family xc6s -top %s");
        }
        if (p.startsWith("ice40")) {
            return new Family("ice40", "Lattice iCE40", "synth_ice40 -top %s");
        }
        if (p.startsWith("lfe5") || p.startsWith("ecp5")) {
            return new Family("ecp5", "Lattice ECP5", "synth_ecp5 -top %s");
        }
        if (p.startsWith("gw")) {
            return new Family("gowin", "Gowin", "synth_gowin -top %s");
        }
        return new Family("generic", "desconocida (síntesis genérica, sin celdas del fabricante)", "synth -top %s");
    }

    /**
     * @param part       chip, tal como lo dio JTAG o el usuario ({@code xc7z020}, {@code ice40up5k})
     * @param entity     entidad superior
     * @param source     el VHDL
     * @param sourceText su contenido
     * @param outDir     directorio de trabajo
     * @param tools      localizador de herramientas
     */
    public static BuildPlan plan(String part, String entity, Path source, String sourceText, Path outDir,
                                 Function<String, Optional<Path>> tools) {
        List<Problem> problems = new ArrayList<>();
        Family f = family(part);
        if (f.id().equals("generic")) {
            problems.add(Problem.warning("part", "no se reconoce la familia de '" + part + "': se hace una síntesis"
                    + " genérica, que da una idea del tamaño pero no las celdas del chip"));
        }
        Optional<Path> yosys = tools.apply("yosys");
        if (yosys.isEmpty()) {
            problems.add(Problem.error("synth", "falta yosys (ufbr doctor); instala oss-cad-suite con apio"));
        }
        String src = "src/" + Sources.safeName(source);
        String ys = """
                # Síntesis para el chip %s, sin tarjeta (ufbr synth). Sin pines no hay bitstream.
                ghdl --std=08 %s -e %s
                %s
                tee -q -o %s stat
                """.formatted(part, src, entity, f.command().formatted(entity), STAT);
        List<BuildPlan.GeneratedFile> files = List.of(
                new BuildPlan.GeneratedFile(src, sourceText, "copia del diseño", source),
                new BuildPlan.GeneratedFile("synth.ys", ys, "script de yosys", null));
        List<BuildPlan.Step> steps = List.of(new BuildPlan.Step("Síntesis (GHDL + yosys, " + f.label() + ")",
                List.of(yosys.map(Path::toString).orElse("yosys"), "-m", "ghdl", "-s", "synth.ys"), "synth.log",
                1800));
        problems.add(Problem.note("pines", "sin tarjeta no se sabe qué pin va a cada puerto: no se coloca, no se"
                + " enruta y no hay bitstream"));
        return new BuildPlan("synth", part, outDir, files, steps, STAT, problems);
    }

    /** Una línea de la ocupación: tipo de celda y cuántas. */
    public record Cells(int total, List<String[]> byType) {
    }

    private static final Pattern TOTAL_NEW = Pattern.compile("^\\s*(\\d+)\\s+cells\\s*$");
    private static final Pattern TOTAL_OLD = Pattern.compile("^\\s*Number of cells:\\s+(\\d+)\\s*$");
    private static final Pattern TYPE_NEW = Pattern.compile("^\\s*(\\d+)\\s+(\\S+)\\s*$");
    private static final Pattern TYPE_OLD = Pattern.compile("^\\s+(\\S+)\\s+(\\d+)\\s*$");

    /**
     * Lee la salida de {@code stat} de yosys: el total de celdas y cuántas hay de
     * cada tipo. Entiende el formato de yosys 0.5x ({@code 70 cells} y, debajo,
     * {@code 22   SB_CARRY}) y el anterior ({@code Number of cells: 70}).
     */
    public static Optional<Cells> readStat(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return Optional.empty();
        }
        Integer total = null;
        List<String[]> types = new ArrayList<>();
        for (String l : lines) {
            if (total == null) {
                Matcher m = TOTAL_NEW.matcher(l);
                Matcher o = TOTAL_OLD.matcher(l);
                if (m.matches() || o.matches()) {
                    total = Integer.parseInt(m.matches() ? m.group(1) : o.group(1));
                }
                continue;
            }
            if (l.isBlank()) {
                if (!types.isEmpty()) {
                    break;
                }
                continue;
            }
            Matcher n = TYPE_NEW.matcher(l);
            Matcher o = TYPE_OLD.matcher(l);
            if (n.matches()) {
                types.add(new String[]{n.group(2), n.group(1)});
            } else if (o.matches()) {
                types.add(new String[]{o.group(1), o.group(2)});
            } else {
                break;
            }
        }
        return total == null ? Optional.empty() : Optional.of(new Cells(total, List.copyOf(types)));
    }
}
