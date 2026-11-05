package com.vhdllearn.circuit;

import com.vhdllearn.vhdl.Design;
import java.util.ArrayList;
import java.util.List;

/** Circuito lógico obtenido del código VHDL. */
public final class Netlist {

    public final String entityName;
    public final List<Node> nodes = new ArrayList<>();
    public final List<Design.Message> messages = new ArrayList<>();

    Netlist(String entityName) {
        this.entityName = entityName;
    }

    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    public boolean hasErrors() {
        return messages.stream().anyMatch(Design.Message::error);
    }

    public long gateCount() {
        return nodes.stream().filter(n -> !n.kind.isPort()).count();
    }
}
