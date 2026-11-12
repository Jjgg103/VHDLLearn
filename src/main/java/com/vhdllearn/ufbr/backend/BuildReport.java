package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import java.util.List;

/**
 * Lo que dicen las herramientas después de compilar: frecuencia de cada reloj,
 * ocupación del chip y los avisos sobre el diseño.
 *
 * <p>Los datos son neutrales; qué hacer con ellos (un reloj que no cumple
 * tiempos ¿es un error?) lo decide quien lo muestra.
 *
 * @param available si el backend sabe leer sus informes; si no, {@code clocks} y
 *                  {@code usage} vienen vacíos y no significa que todo esté bien
 * @param clocks    un elemento por reloj que la herramienta analizó
 * @param usage     recursos principales del chip
 * @param problems  errores y avisos de los logs, con la ruta del VHDL original
 */
public record BuildReport(boolean available, List<ClockTiming> clocks, List<Usage> usage, List<Problem> problems) {

    /**
     * Tiempos de un reloj.
     *
     * @param net           nombre de la red de reloj en la herramienta ({@code clk}, {@code c[3]})
     * @param port          puerto de la entidad al que UFBR le puso {@code create_clock}, o
     *                      {@code null} si el reloj sale de la lógica (o UFBR no lo restringió)
     * @param achievedMhz   frecuencia máxima que alcanza el diseño ya enrutado
     * @param requiredMhz   la que pide la restricción de UFBR, o {@code null} si no tiene
     */
    public record ClockTiming(String net, String port, double achievedMhz, Double requiredMhz) {

        public boolean constrained() {
            return requiredMhz != null;
        }

        /** Cumple tiempos. Un reloj sin restricción no se puede juzgar: cuenta como que cumple. */
        public boolean meets() {
            return requiredMhz == null || achievedMhz >= requiredMhz;
        }
    }

    /**
     * Uso de un tipo de recurso.
     *
     * @param label     nombre legible ({@code LUT}, {@code Biestables})
     * @param cell      nombre en la herramienta ({@code SLICE_LUTX})
     * @param used      usados
     * @param available disponibles en el chip, o 0 si no se sabe
     */
    public record Usage(String label, String cell, long used, long available) {

        public double percent() {
            return available <= 0 ? 0 : 100.0 * used / available;
        }
    }

    /** Informe de un backend que no lee los suyos: solo los avisos de los logs. */
    public static BuildReport unavailable(List<Problem> problems) {
        return new BuildReport(false, List.of(), List.of(), problems);
    }

    public boolean meetsTiming() {
        return clocks.stream().allMatch(ClockTiming::meets);
    }
}
