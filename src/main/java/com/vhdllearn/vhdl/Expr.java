package com.vhdllearn.vhdl;

import java.util.List;

/** Árbol de expresiones VHDL (subconjunto necesario para dibujar el circuito). */
public sealed interface Expr {

    /** Referencia a una señal/puerto, opcionalmente con índice: {@code a} o {@code a(0)}. */
    record Ref(String key, String name, String index) implements Expr {
    }

    /** Literal: {@code '1'}, {@code "0101"}, {@code x"FF"}, {@code 10}, {@code (others => '0')}. */
    record Lit(String text) implements Expr {
    }

    /**
     * Operador o llamada a función: {@code and}, {@code or}, {@code not}, {@code +},
     * {@code =}, {@code rising_edge}... {@code op} va en minúsculas.
     */
    record Op(String op, List<Expr> args) implements Expr {
    }

    /** {@code v0 when c0 else v1 when c1 else vElse}. {@code elseValue} puede ser null. */
    record Cond(List<Expr> values, List<Expr> conds, Expr elseValue) implements Expr {
    }

    /** {@code with sel select ... v0 when choice0, v1 when choice1, ...}. */
    record Select(Expr selector, List<Expr> values, List<String> choices) implements Expr {
    }
}
