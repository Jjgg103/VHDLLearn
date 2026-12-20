package com.vhdllearn.ufbr.cli;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Argumentos de un subcomando: posicionales, opciones con valor
 * ({@code --board pynq-z2} o {@code --board=pynq-z2}) y banderas ({@code --dry-run}).
 */
final class Args {

    /** Error de uso, con un mensaje para el usuario. */
    static final class UsageException extends Exception {
        UsageException(String message) {
            super(message);
        }
    }

    final List<String> positional = new ArrayList<>();
    private final Map<String, String> options = new HashMap<>();
    private final Set<String> flags = new HashSet<>();

    private Args() {
    }

    /**
     * @param valued nombres (sin "--") de las opciones que llevan valor; alias cortos como "o"
     * @param known  nombres de las banderas
     */
    static Args parse(List<String> args, Set<String> valued, Set<String> known) throws UsageException {
        Args a = new Args();
        for (int i = 0; i < args.size(); i++) {
            String s = args.get(i);
            if (s.equals("--")) {
                a.positional.addAll(args.subList(i + 1, args.size()));
                break;
            }
            if (s.startsWith("-") && s.length() > 1) {
                String name = s.replaceFirst("^--?", "");
                String value = null;
                int eq = name.indexOf('=');
                if (eq >= 0) {
                    value = name.substring(eq + 1);
                    name = name.substring(0, eq);
                }
                if (valued.contains(name)) {
                    if (value == null) {
                        if (i + 1 >= args.size()) {
                            throw new UsageException("falta el valor de --" + name);
                        }
                        value = args.get(++i);
                    }
                    if (a.options.put(name, value) != null) {
                        throw new UsageException("--" + name + " aparece dos veces");
                    }
                } else if (known.contains(name) && value == null) {
                    a.flags.add(name);
                } else {
                    throw new UsageException("opción desconocida: " + s);
                }
            } else {
                a.positional.add(s);
            }
        }
        return a;
    }

    Optional<String> option(String name) {
        return Optional.ofNullable(options.get(name));
    }

    boolean flag(String name) {
        return flags.contains(name);
    }
}
