package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Escribe las restricciones de un {@link Mapping} en formato XDC, el que
 * entienden Vivado y nextpnr-xilinx: un {@code PACKAGE_PIN} + {@code IOSTANDARD}
 * por bit y un {@code create_clock} por reloj usado. Cada línea lleva como
 * comentario el recurso de la tarjeta y la cita de donde sale el pin.
 */
public final class XdcWriter {

    /**
     * @param text     contenido del XDC
     * @param pins     número de bits con pin
     * @param clocks   número de {@code create_clock}
     * @param problems avisos (estándar o frecuencia desconocidos)
     */
    public record Result(String text, int pins, int clocks, List<Problem> problems) {
    }

    private XdcWriter() {
    }

    /**
     * @param portName cómo se llama cada puerto en la netlist que lee la herramienta; el
     *                 plugin de GHDL para yosys los deja como están declarados
     */
    public static Result write(Board board, Mapping mapping, String backend, UnaryOperator<String> portName) {
        List<Problem> problems = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        sb.append("# Restricciones generadas por ufbr build (backend ").append(backend).append(").\n");
        sb.append("# Tarjeta: ").append(board.id()).append(". No editar: se regeneran en cada compilación;\n");
        sb.append("# para cambiar una conexión, usa una anotación -- ufbr: en el VHDL.\n\n");

        int pins = 0;
        for (Mapping.Assignment a : mapping.assignments()) {
            String port = portName.apply(a.bit());
            if (a.pin().pin() == null) {
                problems.add(Problem.error(a.resource(), "el pin de '" + a.bit() + "' es desconocido"));
                continue;
            }
            sb.append("# ").append(a.bit()).append(" → ").append(a.resource()).append(" (")
                    .append(a.pin().confidence().yaml())
                    .append(a.pin().source() == null ? "" : ", " + a.pin().source()).append(")\n");
            if (a.pin().ioStandard() == null) {
                sb.append("set_property PACKAGE_PIN ").append(a.pin().pin()).append(" [get_ports {").append(port)
                        .append("}]\n");
                problems.add(Problem.warning(a.resource(), "estándar de E/S desconocido para '" + a.bit()
                        + "'; se deja el de la herramienta"));
            } else {
                sb.append("set_property -dict {PACKAGE_PIN ").append(a.pin().pin()).append(" IOSTANDARD ")
                        .append(a.pin().ioStandard()).append("} [get_ports {").append(port).append("}]\n");
            }
            pins++;
        }

        int clocks = 0;
        Set<String> names = new HashSet<>();
        for (Mapping.Assignment a : mapping.assignments()) {
            Clock c = a.clock();
            if (c == null) {
                continue;
            }
            Long hz = c.frequencyHz().value();
            if (hz == null || hz <= 0) {
                problems.add(Problem.warning(c.id(), "frecuencia del reloj desconocida: sin create_clock, el rutado"
                        + " no comprobará los tiempos de '" + a.bit() + "'"));
                continue;
            }
            String name = c.id();
            for (int i = 2; !names.add(name); i++) {
                name = c.id() + "_" + i;
            }
            if (clocks == 0) {
                sb.append('\n');
            }
            sb.append("# ").append(c.id()).append(": ").append(hz).append(" Hz (")
                    .append(c.frequencyHz().confidence().yaml())
                    .append(c.frequencyHz().source() == null ? "" : ", " + c.frequencyHz().source()).append(")\n");
            sb.append("create_clock -period ").append(periodNs(hz)).append(" -name ").append(name)
                    .append(" [get_ports {").append(portName.apply(a.bit())).append("}]\n");
            clocks++;
        }
        return new Result(sb.toString(), pins, clocks, problems);
    }

    /** Periodo en ns con tres decimales como máximo: 125 MHz → {@code 8}, 12 MHz → {@code 83.333}. */
    static String periodNs(long hz) {
        String s = String.format(Locale.ROOT, "%.3f", 1e9 / hz);
        return s.replaceAll("0+$", "").replaceAll("\\.$", "");
    }
}
