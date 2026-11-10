package com.vhdllearn.ufbr.cli;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.hdl.TopLevel;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * {@code ufbr ports <top.vhd> [--no-ghdl]}: muestra la entidad superior tal
 * como la ve UFBR (genéricos y puertos con su ancho) y si se puede llevar a
 * una tarjeta.
 */
final class PortsCommand {

    private final PrintStream out;
    private final PrintStream err;
    /** Crea el analizador; el argumento es {@code true} si se pidió --no-ghdl. */
    private final Function<Boolean, HdlAnalyzer> analyzers;

    PortsCommand(PrintStream out, PrintStream err, Function<Boolean, HdlAnalyzer> analyzers) {
        this.out = out;
        this.err = err;
        this.analyzers = analyzers;
    }

    int run(List<String> argv) throws Args.UsageException {
        Args a = Args.parse(argv, Set.of(), Set.of("no-ghdl"));
        if (a.positional.size() != 1) {
            throw new Args.UsageException("uso: ufbr ports <top.vhd> [--no-ghdl]");
        }
        Path file = Path.of(a.positional.getFirst());
        String src;
        try {
            src = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            err.println("ufbr: no se pudo leer " + file + ": " + ex.getMessage());
            return UfbrCli.EXIT_FAILURE;
        }

        HdlAnalyzer.Analysis r = analyzers.apply(a.flag("no-ghdl")).analyze(src, file.toString());
        Optional<TopLevel> top = r.top();
        if (top.isPresent()) {
            print(top.get(), file);
        }
        for (Problem p : r.problems()) {
            err.println(p);
        }
        long errors = r.problems().stream().filter(Problem::isError).count();
        String check = r.ghdlVersion().map(v -> "validado con " + v).orElse("sin validar con GHDL");
        err.println(r.ok()
                ? "✔ la entidad se puede llevar a una tarjeta (" + check + ")"
                : "✘ " + errors + " error(es) (" + check + ")");
        return r.ok() ? UfbrCli.EXIT_OK : UfbrCli.EXIT_FAILURE;
    }

    private void print(TopLevel t, Path file) {
        out.println("Entidad superior: " + t.entity() + "  (" + file + ":" + t.line() + ")");
        if (!t.generics().isEmpty()) {
            out.println();
            out.println("Genéricos (se usa el valor por defecto):");
            int w = Math.max(6, t.generics().stream().mapToInt(g -> g.name().length()).max().orElse(0));
            for (TopLevel.Generic g : t.generics()) {
                String value = g.value() != null ? String.valueOf(g.value())
                        : g.defaultText() != null ? g.defaultText() : "(sin valor por defecto)";
                out.printf("  %-" + w + "s  %-10s = %s%n", g.name(), g.type(), value);
            }
        }
        out.println();
        out.println("Puertos:");
        int w = Math.max(6, t.ports().stream().mapToInt(p -> p.name().length()).max().orElse(0));
        out.printf("  %-" + w + "s  %-5s  %5s  %-18s %s%n", "NOMBRE", "DIR", "BITS", "TIPO", "RANGO");
        for (TopLevel.Port p : t.ports()) {
            out.printf("  %-" + w + "s  %-5s  %5d  %-18s %s%n", p.name(), p.direction(), p.width(), p.type(),
                    p.range() == null ? "" : p.range());
        }
        long bits = t.ports().stream().mapToLong(TopLevel.Port::width).sum();
        out.println();
        out.println(t.ports().size() + " puerto(s), " + bits + " bit(s) en total.");
    }
}
