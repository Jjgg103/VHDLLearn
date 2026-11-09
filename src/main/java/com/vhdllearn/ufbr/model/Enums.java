package com.vhdllearn.ufbr.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Locale;

/** Enumeraciones del modelo de tarjeta. En YAML se escriben en minúsculas. */
public final class Enums {

    private Enums() {
    }

    /** Dirección desde el punto de vista de la FPGA. */
    public enum Direction {
        INPUT, OUTPUT, INOUT;

        @JsonValue
        public String yaml() {
            return name().toLowerCase(Locale.ROOT);
        }

        @JsonCreator
        public static Direction of(String s) {
            return valueOf(s.toUpperCase(Locale.ROOT));
        }
    }

    /** Nivel lógico que activa el recurso (LED encendido, botón pulsado). */
    public enum ActiveLevel {
        HIGH, LOW;

        @JsonValue
        public String yaml() {
            return name().toLowerCase(Locale.ROOT);
        }

        @JsonCreator
        public static ActiveLevel of(String s) {
            return valueOf(s.toUpperCase(Locale.ROOT));
        }
    }

    /** Resistencia de polarización que la tarjeta (no la FPGA) pone en el pin. */
    public enum Pull {
        NONE, UP, DOWN;

        @JsonValue
        public String yaml() {
            return name().toLowerCase(Locale.ROOT);
        }

        @JsonCreator
        public static Pull of(String s) {
            return valueOf(s.toUpperCase(Locale.ROOT));
        }
    }

    /** Clase de recurso físico. Sirve para el mapeo por convención de nombres. */
    public enum ResourceKind {
        LED, RGB_LED, BUTTON, SWITCH, SEVEN_SEGMENT, UART, PMOD, GPIO, I2C, SPI, AUDIO, VIDEO, OTHER;

        @JsonValue
        public String yaml() {
            return name().toLowerCase(Locale.ROOT);
        }

        @JsonCreator
        public static ResourceKind of(String s) {
            return valueOf(s.toUpperCase(Locale.ROOT));
        }
    }
}
