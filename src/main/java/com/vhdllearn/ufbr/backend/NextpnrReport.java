package com.vhdllearn.ufbr.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.mapping.Mapping;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Lee el informe JSON de nextpnr ({@code --report}): {@code fmax} (por red de
 * reloj: {@code achieved} y {@code constraint} en MHz) y {@code utilization}
 * (por tipo de celda: {@code used} y {@code available}). El formato es el mismo
 * en todas las arquitecturas de nextpnr; cada backend dice qué celdas mostrar.
 *
 * <p>Detalles comprobados con nextpnr-xilinx (openXC7 2026-09-24):
 * <ul>
 *   <li>Un reloj con {@code create_clock} aparece como {@code "(internal) clk"}.</li>
 *   <li>Un reloj sin restricción (p. ej. un bit de un contador usado como reloj)
 *       aparece con el nombre de su señal y {@code constraint} 12, el valor por
 *       defecto de nextpnr: no es una restricción del usuario y no se juzga.</li>
 *   <li>No cumplir tiempos no hace fallar a nextpnr: termina con código 0.</li>
 * </ul>
 */
final class NextpnrReport {

    /**
     * Celda del informe que se muestra.
     *
     * @param always    mostrarla aunque no se use
     * @param withTotal mostrar el total disponible (no tiene sentido si el informe
     *                  cuenta también recursos que el diseño no puede usar)
     */
    record Cell(String cell, String label, boolean always, boolean withTotal) {
    }

    private NextpnrReport() {
    }

    static BuildReport read(Path report, Mapping mapping, List<Cell> cells, List<Problem> logProblems) {
        JsonNode root;
        try {
            root = new ObjectMapper().readTree(report.toFile());
        } catch (IOException ex) {
            List<Problem> p = new ArrayList<>(logProblems);
            p.add(Problem.warning(report.getFileName().toString(), "no se pudo leer el informe de nextpnr ("
                    + (Files.exists(report) ? ex.getMessage() : "no existe") + "): no se comprueban los tiempos"));
            return BuildReport.unavailable(p);
        }

        // Puertos con create_clock y su frecuencia, según el mapeo.
        Map<String, Double> constrained = new java.util.LinkedHashMap<>();
        for (Mapping.Assignment a : mapping.assignments()) {
            if (a.clock() != null && a.clock().frequencyHz().value() != null && a.clock().frequencyHz().value() > 0) {
                constrained.put(a.bit(), a.clock().frequencyHz().value() / 1e6);
            }
        }

        List<BuildReport.ClockTiming> clocks = new ArrayList<>();
        for (Iterator<Map.Entry<String, JsonNode>> it = root.path("fmax").fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            String net = e.getKey().replaceFirst("^\\([^)]*\\)\\s*", "");
            double achieved = e.getValue().path("achieved").asDouble(0);
            double constraint = e.getValue().path("constraint").asDouble(0);
            String port = constrained.containsKey(net) ? net : null;
            if (port == null) {
                // Por si la red no se llama como el puerto: misma frecuencia que un reloj de UFBR.
                port = constrained.entrySet().stream().filter(c -> Math.abs(c.getValue() - constraint) < 1e-3)
                        .filter(c -> clocks.stream().noneMatch(t -> c.getKey().equals(t.port())))
                        .map(Map.Entry::getKey).findFirst().orElse(null);
            }
            clocks.add(new BuildReport.ClockTiming(net, port, achieved, port == null ? null : constrained.get(port)));
        }

        List<BuildReport.Usage> usage = new ArrayList<>();
        JsonNode util = root.path("utilization");
        for (Cell c : cells) {
            JsonNode u = util.path(c.cell());
            if (u.isMissingNode()) {
                continue;
            }
            long used = u.path("used").asLong(0);
            if (used > 0 || c.always()) {
                usage.add(new BuildReport.Usage(c.label(), c.cell(), used,
                        c.withTotal() ? u.path("available").asLong(0) : 0));
            }
        }
        return new BuildReport(true, clocks, usage, logProblems);
    }
}
