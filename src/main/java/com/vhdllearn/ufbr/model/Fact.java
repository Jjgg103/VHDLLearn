package com.vhdllearn.ufbr.model;

/**
 * Un dato con su procedencia: el valor, cuánto se confía en él y de dónde sale.
 *
 * @param value      el valor, o {@code null} si es {@link Confidence#UNKNOWN}
 * @param confidence grado de confianza
 * @param source     cita: {@code archivo:línea} (relativo a {@code boards/}),
 *                   {@code documento p. N}, o la explicación de una deducción
 */
public record Fact<T>(T value, Confidence confidence, String source) {

    public static <T> Fact<T> unknown() {
        return new Fact<>(null, Confidence.UNKNOWN, null);
    }

    public static <T> Fact<T> unknown(String why) {
        return new Fact<>(null, Confidence.UNKNOWN, why);
    }

    public static <T> Fact<T> documented(T value, String source) {
        return new Fact<>(value, Confidence.DOCUMENTED, source);
    }

    public boolean known() {
        return value != null && confidence != Confidence.UNKNOWN;
    }

    public boolean trusted() {
        return known() && confidence.trusted();
    }
}
