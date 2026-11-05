package com.vhdllearn.circuit;

/** Entrada de un nodo: conectada a la salida de otro nodo, a una constante, o a nada. */
public final class Pin {

    /** Etiqueta dentro del símbolo (p. ej. "0", "1", "s" en un multiplexor). */
    public final String label;
    /** Índice de bit/rango leído, p. ej. "(0)" si el código usa a(0). */
    public final String tag;
    Node source;
    String constant;
    NetRef ref;

    Pin(String label, String tag, NetRef ref) {
        this.label = label;
        this.tag = tag;
        this.ref = ref;
    }

    public Node source() {
        return source;
    }

    public String constant() {
        return constant;
    }
}
