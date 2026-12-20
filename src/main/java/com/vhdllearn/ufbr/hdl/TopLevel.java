package com.vhdllearn.ufbr.hdl;

import com.vhdllearn.vhdl.Design;
import java.util.ArrayList;
import java.util.List;

/**
 * Entidad superior de un diseño, vista como la necesita UFBR para asignar
 * pines: cada puerto con su dirección y su ancho ya calculados.
 *
 * @param entity   nombre de la entidad tal como está escrito
 * @param line     línea de {@code entity}
 * @param generics genéricos, en orden de declaración
 * @param ports    puertos, en orden de declaración
 */
public record TopLevel(String entity, int line, List<Generic> generics, List<Port> ports) {

    public enum Direction {
        IN, OUT, INOUT;

        /** {@code buffer} es una salida que además se puede leer dentro. */
        static Direction of(Design.Mode m) {
            return switch (m) {
                case IN -> IN;
                case OUT, BUFFER -> OUT;
                case INOUT -> INOUT;
            };
        }

        @Override
        public String toString() {
            return name().toLowerCase();
        }
    }

    /**
     * @param value valor por defecto si es un entero calculable, o {@code null}
     */
    public record Generic(String name, String type, Long value, String defaultText, int line) {
    }

    /**
     * Puerto de la entidad superior.
     *
     * @param type  tipo base en minúsculas ({@code std_logic}, {@code unsigned}...)
     * @param range rango de índices si es un vector; {@code null} si es escalar
     */
    public record Port(String name, Direction direction, String type, Design.Range range, int line) {

        public boolean isVector() {
            return range != null;
        }

        public long width() {
            return range == null ? 1 : range.width();
        }

        /**
         * Nombre de cada bit en el orden en que se escribe el vector (de MSB a LSB):
         * {@code led[3]}, {@code led[2]}... o solo {@code clk} si es escalar. Es la
         * forma que usan XDC, PCF y LPF.
         */
        public List<String> bits() {
            if (range == null) {
                return List.of(name);
            }
            List<String> out = new ArrayList<>();
            for (long i : range.indices()) {
                out.add(name + "[" + i + "]");
            }
            return out;
        }
    }

    public Port port(String name) {
        return ports.stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }
}
