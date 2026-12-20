package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Saca de los logs de las herramientas lo que le importa al usuario:
 *
 * <ul>
 *   <li>Mensajes de GHDL sobre su VHDL ({@code src/top.vhd:9:5:error: ...}), con la
 *       ruta traducida de la copia de {@code src/} al archivo original, para que la
 *       línea se pueda abrir en el editor.</li>
 *   <li>Líneas {@code ERROR: ...} de yosys y nextpnr.</li>
 * </ul>
 *
 * Comprobado con los logs de yosys 0.63 + GHDL 7.0-dev y nextpnr-xilinx de
 * openXC7 2026-09-24.
 */
public final class LogDiagnostics {

    /** GHDL: {@code archivo:línea:columna:severidad: mensaje} (a veces con espacio tras los dos puntos). */
    private static final Pattern GHDL = Pattern.compile(
            "^(\\S+?):(\\d+):(\\d+):\\s*(error|warning|note):\\s*(.*)$");
    private static final Pattern TOOL_ERROR = Pattern.compile("^ERROR:\\s*(.*)$");
    /** Mensaje final de yosys cuando GHDL falla: no añade nada a los errores de GHDL. */
    private static final String IMPORT_FAILED = "vhdl import failed.";
    static final int MAX = 30;

    private LogDiagnostics() {
    }

    /**
     * @param log     archivo de log
     * @param step    nombre del paso, como ubicación de los errores sin archivo
     * @param copies  copias de archivos del usuario ({@link BuildPlan#sourceCopies()})
     * @param errorsOnly si {@code true}, solo errores (para un paso que terminó bien,
     *                   los avisos de GHDL sí interesan: pásalo a {@code false})
     */
    public static List<Problem> read(Path log, String step, Map<String, Path> copies, boolean errorsOnly) {
        List<String> lines;
        try {
            lines = new String(Files.readAllBytes(log), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException ex) {
            return List.of();
        }
        return parse(lines, step, copies, errorsOnly);
    }

    /** Diagnósticos de los logs de todos los pasos del plan. */
    public static List<Problem> ofPlan(BuildPlan plan, boolean errorsOnly) {
        List<Problem> out = new ArrayList<>();
        for (BuildPlan.Step s : plan.steps()) {
            for (Problem p : read(plan.outDir().resolve(s.log()), s.name(), plan.sourceCopies(), errorsOnly)) {
                add(out, p);
            }
        }
        return out;
    }

    static List<Problem> parse(List<String> lines, String step, Map<String, Path> copies, boolean errorsOnly) {
        List<Problem> out = new ArrayList<>();
        boolean ghdlErrors = false;
        for (String line : lines) {
            Matcher g = GHDL.matcher(line.strip());
            if (g.matches() && copies.containsKey(g.group(1))) {
                String loc = copies.get(g.group(1)) + ":" + g.group(2) + ":" + g.group(3);
                Problem.Severity sev = switch (g.group(4)) {
                    case "error" -> Problem.Severity.ERROR;
                    case "warning" -> Problem.Severity.WARNING;
                    default -> Problem.Severity.NOTE;
                };
                ghdlErrors |= sev == Problem.Severity.ERROR;
                if (!errorsOnly || sev == Problem.Severity.ERROR) {
                    add(out, new Problem(sev, loc, g.group(5).strip()));
                }
                continue;
            }
            Matcher e = TOOL_ERROR.matcher(line.strip());
            if (e.matches()) {
                String msg = e.group(1).strip();
                if (!(ghdlErrors && msg.equals(IMPORT_FAILED))) {
                    add(out, Problem.error(step, msg));
                }
            }
        }
        return out;
    }

    private static void add(List<Problem> out, Problem p) {
        if (out.size() < MAX && !out.contains(p)) {
            out.add(p);
        }
    }
}
