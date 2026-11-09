package com.vhdllearn.ufbr.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Un pin físico de la FPGA conectado a un recurso de la tarjeta.
 *
 * <p>El nombre del pin y el estándar de E/S van juntos porque siempre salen
 * de la misma fuente; {@code confidence} y {@code source} cubren a ambos.
 *
 * @param index      posición dentro de un recurso vectorial ({@code led[2]} → 2), o {@code null}
 * @param signal     nombre de la subseñal en recursos compuestos ({@code r}, {@code tx}...), o {@code null}
 * @param pin        nombre del pin en el encapsulado ({@code H16}), o {@code null} si se desconoce
 * @param ioStandard estándar eléctrico ({@code LVCMOS33}), o {@code null} si se desconoce
 */
public record PinSpec(
        Integer index,
        String signal,
        String pin,
        @JsonProperty("iostandard") String ioStandard,
        Confidence confidence,
        String source) {

    public boolean trusted() {
        return pin != null && ioStandard != null && confidence != null && confidence.trusted();
    }

    /** Nombre legible dentro del recurso: {@code led[2]}, {@code led4.r} o {@code sysclk}. */
    public String label(String resourceId) {
        if (index != null) {
            return resourceId + "[" + index + "]";
        }
        if (signal != null) {
            return resourceId + "." + signal;
        }
        return resourceId;
    }
}
