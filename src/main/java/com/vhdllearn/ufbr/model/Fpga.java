package com.vhdllearn.ufbr.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * El chip FPGA de la tarjeta.
 *
 * <p>Los campos son genéricos; {@code part} es el identificador completo tal
 * como lo escribe el fabricante (p. ej. {@code xc7z020clg400-1},
 * {@code iCE40UP5K-SG48}). Cada backend lo traduce a lo que su herramienta pida.
 *
 * @param vendor     fabricante del chip ({@code xilinx}, {@code lattice}, {@code intel}, {@code gowin}...)
 * @param family     familia ({@code zynq-7000}, {@code artix-7}, {@code ice40}...)
 * @param device     dispositivo sin encapsulado ni velocidad ({@code xc7z020})
 * @param pkg        encapsulado ({@code clg400})
 * @param speedGrade grado de velocidad ({@code -1})
 * @param part       identificador completo
 */
public record Fpga(
        Fact<String> vendor,
        Fact<String> family,
        Fact<String> device,
        @JsonProperty("package") Fact<String> pkg,
        Fact<String> speedGrade,
        Fact<String> part) {
}
