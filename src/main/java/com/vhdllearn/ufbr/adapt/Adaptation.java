package com.vhdllearn.ufbr.adapt;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.hdl.HdlAnalyzer;
import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Annotation;
import com.vhdllearn.ufbr.mapping.Mapper;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import java.util.ArrayList;
import java.util.List;

/**
 * «Adaptar» de principio a fin: analiza el VHDL, lo {@link Adapter adapta} a la
 * tarjeta y comprueba el resultado como lo haría {@code ufbr build} (GHDL, si
 * está, y el mapeo de todos los puertos a pines verificados).
 *
 * @param result   el texto original, el adaptado y los cambios
 * @param notDone   lo que no se pudo adaptar y por qué (líneas del texto original)
 * @param remaining lo que queda mal en el texto adaptado (líneas del texto adaptado)
 * @param mapping   el mapeo del texto adaptado, o {@code null} si no tiene entidad
 */
public record Adaptation(Adapter.Result result, List<Problem> notDone, List<Problem> remaining, Mapping mapping) {

    /** El texto adaptado se puede compilar y cargar en la tarjeta tal cual. */
    public boolean ready() {
        return mapping != null && remaining.stream().noneMatch(Problem::isError);
    }

    /** {@link #notDone} y {@link #remaining}, en ese orden. */
    public List<Problem> problems() {
        List<Problem> all = new ArrayList<>(notDone);
        all.addAll(remaining);
        return all;
    }

    public static Adaptation run(String source, Board board, String location, HdlAnalyzer analyzer) {
        // Primero se deshacen los puertos _placa de una adaptación anterior (a otra tarjeta):
        // se adapta el diseño original, no uno recortado para otra tarjeta.
        boolean crlf = source.contains("\r\n");
        Reverter.Reverted rv = Reverter.revert(crlf ? source.replace("\r\n", "\n") : source);
        String base = rv.text();
        HdlAnalyzer.Analysis a = analyzer.analyze(base, location);
        Annotation.Parsed ann = Annotation.parse(base, location);
        if (a.top().isEmpty()) {
            List<Problem> ps = new ArrayList<>(a.problems());
            ps.add(Problem.error(location, "no se encontró la entidad superior: no hay nada que adaptar"));
            return new Adaptation(new Adapter.Result(source, source, List.of(), List.of()), List.of(), ps, null);
        }
        Adapter.Result inner = Adapter.adapt(base, a.top().get(), board, ann.annotations(), location);
        List<Adapter.Change> changes = new ArrayList<>();
        for (String name : rv.undone()) {
            TopLevel.Port p = a.top().get().port(name);
            changes.add(new Adapter.Change(Adapter.Kind.CONNECTION, p == null ? 0 : rv.origLine()[p.line()],
                    "'" + name + "': se deshace el puerto '" + name + Adapter.BOARD_SUFFIX + "' de una adaptación"
                            + " anterior, para partir del puerto original"));
        }
        for (Adapter.Change c : inner.changes()) {
            changes.add(new Adapter.Change(c.kind(), origLine(rv, c.line()), c.text()));
        }
        String adapted = crlf ? inner.adapted().replace("\n", "\r\n") : inner.adapted();
        List<Problem> notDone = inner.problems().stream().map(p -> remap(p, rv, location)).toList();
        Adapter.Result r = new Adapter.Result(source, adapted, List.copyOf(changes), notDone);

        List<Problem> ps = new ArrayList<>();
        String text = r.adapted();
        HdlAnalyzer.Analysis after = r.changed() ? analyzer.analyze(text, location) : a;
        Annotation.Parsed annAfter = r.changed() ? Annotation.parse(text, location) : ann;
        for (Problem p : after.problems()) {
            if (p.severity() != Problem.Severity.NOTE) {
                ps.add(p);
            }
        }
        ps.addAll(annAfter.problems());
        Mapping m = null;
        if (after.top().isPresent()) {
            TopLevel top = after.top().get();
            m = Mapper.map(top, board, annAfter.annotations(), location, new Mapper.Options(false));
            for (Problem p : m.problems()) {
                if (!ps.contains(p)) {
                    ps.add(p);
                }
            }
        }
        return new Adaptation(r, r.problems(), List.copyOf(ps), m);
    }

    private static int origLine(Reverter.Reverted rv, int line) {
        return line > 0 && line < rv.origLine().length ? rv.origLine()[line] : line;
    }

    /** Un problema con la línea del texto sin {@code _placa} pasado a la del original. */
    private static Problem remap(Problem p, Reverter.Reverted rv, String location) {
        String prefix = location + ":";
        if (!rv.changed() || !p.location().startsWith(prefix)) {
            return p;
        }
        try {
            int line = Integer.parseInt(p.location().substring(prefix.length()));
            return new Problem(p.severity(), prefix + origLine(rv, line), p.message());
        } catch (NumberFormatException ex) {
            return p;
        }
    }
}
