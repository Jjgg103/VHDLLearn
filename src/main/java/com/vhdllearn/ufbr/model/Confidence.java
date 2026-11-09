package com.vhdllearn.ufbr.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/**
 * Grado de confianza de un dato de la tarjeta.
 *
 * <p>Solo {@link #VERIFIED} y {@link #DOCUMENTED} permiten construir o
 * programar: un pin o un estándar de E/S equivocado puede dañar la tarjeta.
 */
public enum Confidence {
    /** Comprobado sobre la tarjeta real (medido o probado). */
    VERIFIED,
    /** Tomado literalmente de un documento del fabricante, citado en {@code source}. */
    DOCUMENTED,
    /** Deducido (por nombre, por convención, por semejanza); {@code source} explica de dónde. */
    INFERRED,
    /** No se conoce. El valor va vacío. */
    UNKNOWN;

    /** Si el dato basta para generar algo que llegue al hardware. */
    public boolean trusted() {
        return this == VERIFIED || this == DOCUMENTED;
    }

    @JsonValue
    public String yaml() {
        return name().toLowerCase(Locale.ROOT);
    }

    @JsonCreator
    public static Confidence of(String s) {
        return valueOf(s.toUpperCase(Locale.ROOT));
    }
}
