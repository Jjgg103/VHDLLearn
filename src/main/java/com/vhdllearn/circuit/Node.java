package com.vhdllearn.circuit;

import java.util.ArrayList;
import java.util.List;

/** Elemento del circuito: puerto de entrada/salida, compuerta, multiplexor o bloque. */
public final class Node {

    public enum Kind {
        INPUT, OUTPUT, AND, OR, NAND, NOR, XOR, XNOR, NOT, MUX, BLOCK;

        /** Las entradas se pueden permutar sin cambiar la función. */
        public boolean commutative() {
            return switch (this) {
                case AND, OR, NAND, NOR, XOR, XNOR -> true;
                default -> false;
            };
        }

        /** Lleva burbuja de negación a la salida. */
        public boolean inverted() {
            return this == NAND || this == NOR || this == XNOR || this == NOT;
        }

        public boolean isPort() {
            return this == INPUT || this == OUTPUT;
        }
    }

    public final Kind kind;
    /** Nombre del puerto o texto del bloque. */
    public final String label;
    public final List<Pin> pins = new ArrayList<>();
    /** Nombre de la señal interna que sale de este nodo (se dibuja sobre el cable). */
    public String netLabel;
    /** Vector (std_logic_vector, unsigned, ...): se dibuja con trazo grueso. */
    public boolean bus;
    /** Entrada no declarada como puerto (señal sin asignar o sin declarar). */
    public boolean implicit;

    public Node(Kind kind, String label) {
        this.kind = kind;
        this.label = label;
    }

    public boolean hasOutput() {
        return kind != Kind.OUTPUT;
    }

    @Override
    public String toString() {
        return kind + (label != null ? "(" + label + ")" : "");
    }
}
