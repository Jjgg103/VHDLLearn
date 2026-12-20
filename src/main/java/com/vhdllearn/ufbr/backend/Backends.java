package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.model.Board;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Los backends disponibles y la elección del que se usa.
 *
 * <p>Orden de preferencia: primero los libres. Sin {@code --backend}, se usa el
 * primero que sirve para la tarjeta y tiene sus programas instalados; si
 * ninguno los tiene, el primero que sirve (su plan dirá qué falta).
 */
public final class Backends {

    private final List<Backend> all;
    private final Function<String, Optional<Path>> tools;

    public Backends(List<Backend> all, Function<String, Optional<Path>> tools) {
        this.all = List.copyOf(all);
        this.tools = tools;
    }

    public static Backends standard(Function<String, Optional<Path>> tools) {
        return new Backends(List.of(new OpenXc7Backend(tools), new VivadoBackend(tools)), tools);
    }

    /** El localizador de herramientas. */
    public Function<String, Optional<Path>> tools() {
        return tools;
    }

    public List<Backend> all() {
        return all;
    }

    public Optional<Backend> byId(String id) {
        return all.stream().filter(b -> b.id().equalsIgnoreCase(id)).findFirst();
    }

    /** Backends que sirven para la tarjeta, en orden de preferencia. */
    public List<Backend> supporting(Board board) {
        return all.stream().filter(b -> b.unsupported(board).isEmpty()).toList();
    }

    /** El backend por defecto para la tarjeta, o vacío si ninguno sirve. */
    public Optional<Backend> choose(Board board) {
        List<Backend> ok = supporting(board);
        return ok.stream().filter(this::installed).findFirst().or(() -> ok.stream().findFirst());
    }

    public boolean installed(Backend b) {
        return b.requiredTools().stream().allMatch(t -> tools.apply(t).isPresent());
    }
}
