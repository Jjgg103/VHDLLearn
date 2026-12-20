package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.model.Board;
import java.util.List;
import java.util.Optional;

/**
 * Un flujo de compilación: de VHDL + pines a un bitstream.
 *
 * <p>Un backend solo <em>planifica</em>: decide qué archivos escribir (las
 * restricciones en el formato de su herramienta, scripts) y qué programas
 * ejecutar. Quien escribe y ejecuta es {@link BuildRunner}, igual para todos.
 * Así {@code --dry-run} enseña exactamente lo que se haría y los backends se
 * prueban sin lanzar procesos.
 *
 * <p>Ningún backend es especial: el libre y los de fabricante implementan la
 * misma interfaz y se eligen con {@link Backends}.
 */
public interface Backend {

    /** Identificador para {@code --backend} ({@code openxc7}, {@code vivado}). */
    String id();

    /** Descripción de una línea del flujo. */
    String description();

    /** Si el backend no sirve para esta tarjeta, el motivo; vacío si sirve. */
    Optional<String> unsupported(Board board);

    /** Programas que necesita, para elegir entre backends según lo instalado. */
    List<String> requiredTools();

    /** Planifica la compilación. Los problemas de entorno (falta un programa) van en el plan. */
    BuildPlan plan(BuildRequest request);

    /**
     * Lee los informes de una compilación que terminó bien. Por defecto, solo los
     * avisos de los logs: un backend que sabe leer sus informes de tiempos y
     * ocupación lo sobrescribe.
     */
    default BuildReport report(BuildPlan plan, BuildRequest request) {
        return BuildReport.unavailable(LogDiagnostics.ofPlan(plan, false));
    }

    /**
     * Fallos conocidos de las herramientas: si el paso {@code failed} falló por uno,
     * la explicación (que no es culpa del diseño, cómo evitarlo). Vacío si no se reconoce.
     */
    default List<com.vhdllearn.ufbr.board.Problem> knownIssues(BuildPlan plan, BuildPlan.Step failed) {
        return List.of();
    }
}
