package com.vhdllearn.ufbr.model;

/**
 * Reloj externo que llega a un pin de la FPGA.
 *
 * @param frequencyHz frecuencia nominal en hercios
 */
public record Clock(String id, String description, Fact<Long> frequencyHz, PinSpec pin) {
}
