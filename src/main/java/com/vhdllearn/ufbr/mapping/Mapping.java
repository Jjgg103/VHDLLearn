package com.vhdllearn.ufbr.mapping;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.model.Clock;
import com.vhdllearn.ufbr.model.PinSpec;
import java.util.List;

/**
 * Resultado del mapeo: a qué pin de la tarjeta va cada bit de cada puerto.
 *
 * @param assignments una por bit, en el orden de los puertos y de MSB a LSB
 * @param problems    errores, avisos y notas
 * @param unverified  si se usó algún dato no confiable gracias a {@code --allow-unverified}
 */
public record Mapping(List<Assignment> assignments, List<Problem> problems, boolean unverified) {

    /** Cómo se decidió la conexión. */
    public enum Origin {
        ANNOTATION("anotación"), CONVENTION("convención");

        public final String label;

        Origin(String label) {
            this.label = label;
        }
    }

    /**
     * Un bit de un puerto conectado a un pin.
     *
     * @param port     el puerto
     * @param bit      nombre del bit en las restricciones: {@code led[3]} o {@code clk}
     * @param resource nombre legible del destino: {@code led[3]}, {@code led4.r}, {@code sysclk}
     * @param pin      el pin, con su estándar, confianza y cita
     * @param clock    el reloj, si el destino es un reloj (para su {@code create_clock}); si no, {@code null}
     * @param origin   anotación o convención
     * @param why      explicación breve ({@code nombre igual al recurso}, {@code top.vhd:12})
     */
    public record Assignment(TopLevel.Port port, String bit, String resource, PinSpec pin, Clock clock,
                             Origin origin, String why) {
    }

    public boolean ok() {
        return problems.stream().noneMatch(Problem::isError);
    }

    /** Relojes usados, sin repetir. */
    public List<Clock> clocks() {
        return assignments.stream().map(Assignment::clock).filter(c -> c != null).distinct().toList();
    }
}
