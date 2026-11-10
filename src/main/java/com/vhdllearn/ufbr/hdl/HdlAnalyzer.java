package com.vhdllearn.ufbr.hdl;

import com.vhdllearn.ghdl.GhdlDiagnostic;
import com.vhdllearn.ghdl.GhdlRunner;
import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.vhdl.Design;
import com.vhdllearn.vhdl.VhdlParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Analiza el VHDL de la entidad superior para UFBR.
 *
 * <ol>
 *   <li>El analizador propio de VHDLLearn ({@link VhdlParser}) extrae la
 *       entidad, sus genéricos y sus puertos con el rango ya calculado.</li>
 *   <li>Si GHDL está instalado, {@code ghdl -s --std=08} valida el archivo
 *       entero; es la autoridad sobre si el código es VHDL correcto.</li>
 *   <li>Se comprueba que cada puerto se pueda llevar a pines: tipo de un bit
 *       o vector de ellos, con un ancho fijo y no nulo.</li>
 * </ol>
 *
 * <p>El analizador propio solo entiende un subconjunto de VHDL. Sus errores
 * dentro de la entidad se reportan siempre, porque sin la entidad no hay
 * puertos; los del resto del archivo solo se reportan, como avisos, cuando no
 * hay GHDL que valide.
 */
public final class HdlAnalyzer {

    /** Tipos de un bit que se pueden asignar a un pin. */
    public static final Set<String> SCALAR_TYPES = Set.of("std_logic", "std_ulogic", "bit");
    /** Vectores de esos tipos ({@code signed}/{@code unsigned} de numeric_std y numeric_bit). */
    public static final Set<String> VECTOR_TYPES = Set.of(
            "std_logic_vector", "std_ulogic_vector", "bit_vector", "unsigned", "signed");

    /**
     * @param top         la entidad superior, o vacío si no se pudo extraer
     * @param problems    errores, avisos y notas, en orden
     * @param ghdlVersion versión de GHDL con la que se validó, o vacío si no se usó
     */
    public record Analysis(Optional<TopLevel> top, List<Problem> problems, Optional<String> ghdlVersion) {

        public boolean ok() {
            return top.isPresent() && problems.stream().noneMatch(Problem::isError);
        }
    }

    private final Supplier<Optional<GhdlRunner>> ghdl;

    /** Valida con GHDL si está instalado. */
    public HdlAnalyzer() {
        this(GhdlRunner::locate);
    }

    /** Para pruebas o para {@code --no-ghdl}: {@code () -> Optional.empty()} no usa GHDL. */
    public HdlAnalyzer(Supplier<Optional<GhdlRunner>> ghdl) {
        this.ghdl = ghdl;
    }

    /**
     * @param source   código VHDL
     * @param location nombre del archivo para los mensajes ({@code top.vhd})
     */
    public Analysis analyze(String source, String location) {
        List<Problem> problems = new ArrayList<>();
        Design d = VhdlParser.parse(source);

        // 1. GHDL, si está
        Optional<String> version = Optional.empty();
        boolean ghdlOk = false;
        Optional<GhdlRunner> runner = ghdl.get();
        if (runner.isPresent()) {
            GhdlRunner g = runner.get();
            version = Optional.of(g.version());
            GhdlRunner.Result r = g.check(source, GhdlRunner.Options.defaults());
            ghdlOk = r.success();
            for (GhdlDiagnostic diag : r.diagnostics()) {
                problems.add(fromGhdl(diag, location));
            }
            if (!r.success() && r.diagnostics().isEmpty()) {
                problems.add(Problem.error(location, "GHDL rechazó el archivo:\n" + r.log().strip()));
            }
        } else {
            problems.add(Problem.note(location, "no se validó con GHDL (no está instalado o se pidió "
                    + "--no-ghdl): solo se analizó la entidad con el analizador interno, que no valida "
                    + "el resto del código"));
        }

        // 2. Mensajes del analizador interno
        for (Design.Message m : d.messages) {
            // si la entidad está rota no se llegó a su 'end': cuenta todo lo que sigue a 'entity'
            boolean inEntity = d.entityLine > 0 && m.line() >= d.entityLine
                    && (d.entityEndLine == 0 || m.line() <= d.entityEndLine);
            if (m.error() && (inEntity || d.entityName == null)) {
                problems.add(Problem.error(at(location, m.line()), m.text()));
            } else if (m.error() && runner.isEmpty()) {
                problems.add(Problem.warning(at(location, m.line()), "el analizador interno no entiende esto ("
                        + m.text() + "); instala GHDL para validarlo de verdad"));
            }
        }
        for (Design.Message m : d.notes) {
            problems.add(Problem.warning(at(location, m.line()), m.text()));
        }
        if (d.entityName == null) {
            return new Analysis(Optional.empty(), problems, version);
        }

        List<String> entities = GhdlRunner.entityNames(source);
        if (entities.size() > 1) {
            problems.add(Problem.note(at(location, d.entityLine), "el archivo declara " + entities.size()
                    + " entidades; se toma como superior la primera, '" + d.entityName + "'"));
        }

        // 3. Puertos que se puedan llevar a pines
        List<TopLevel.Port> ports = new ArrayList<>();
        for (Design.Decl p : d.ports) {
            String where = at(location, p.line());
            String type = p.type() == null ? "?" : p.type();
            if (SCALAR_TYPES.contains(type)) {
                if (p.rangeText() != null) {
                    problems.add(Problem.error(where, "el puerto '" + p.name() + "' es " + type
                            + " pero lleva una restricción (" + p.rangeText() + ")"));
                    continue;
                }
                ports.add(new TopLevel.Port(p.name(), TopLevel.Direction.of(p.mode()), type, null, p.line()));
            } else if (VECTOR_TYPES.contains(type)) {
                if (p.range() == null) {
                    problems.add(Problem.error(where, p.rangeText() == null
                            ? "el puerto '" + p.name() + "' (" + type + ") no tiene rango: un puerto de la "
                                    + "entidad superior necesita un ancho fijo, p. ej. " + type + "(7 downto 0)"
                            : "no se puede calcular el ancho del puerto '" + p.name() + "' ("
                                    + p.rangeText() + "): " + p.rangeProblem()));
                    continue;
                }
                if (p.range().width() == 0) {
                    problems.add(Problem.error(where, "el puerto '" + p.name() + "' tiene un rango nulo ("
                            + p.range() + "): no tiene ningún bit"));
                    continue;
                }
                ports.add(new TopLevel.Port(p.name(), TopLevel.Direction.of(p.mode()), type, p.range(), p.line()));
            } else {
                problems.add(Problem.error(where, "el puerto '" + p.name() + "' es de tipo '" + type
                        + "', que no se puede llevar a pines; usa std_logic o std_logic_vector "
                        + "(o signed/unsigned) en la entidad superior"));
            }
        }
        if (d.ports.isEmpty()) {
            problems.add(Problem.error(at(location, d.entityLine), "la entidad '" + d.entityName
                    + "' no tiene puertos: no hay nada que conectar a la tarjeta"));
        }
        if (runner.isPresent() && !ghdlOk && problems.stream().noneMatch(Problem::isError)) {
            problems.add(Problem.error(location, "GHDL no aceptó el archivo"));
        }

        List<TopLevel.Generic> generics = d.generics.values().stream()
                .map(g -> new TopLevel.Generic(g.name(), g.type(), g.value(), g.defaultText(), g.line()))
                .toList();
        TopLevel top = new TopLevel(d.entityName, d.entityLine, generics, List.copyOf(ports));
        return new Analysis(Optional.of(top), problems, version);
    }

    private static Problem fromGhdl(GhdlDiagnostic diag, String location) {
        String where = location + ":" + diag.line() + ":" + diag.column();
        String msg = diag.message() + " (GHDL)";
        return switch (diag.severity()) {
            case ERROR -> Problem.error(where, msg);
            case WARNING -> Problem.warning(where, msg);
            case NOTE -> Problem.note(where, msg);
        };
    }

    private static String at(String location, int line) {
        return line > 0 ? location + ":" + line : location;
    }
}
