package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import java.nio.file.Path;
import java.util.List;

/**
 * Qué hará una compilación, sin haber hecho nada todavía: los archivos que se
 * escriben en el directorio de compilación y los programas que se ejecutan
 * en él, en orden. {@code ufbr build --dry-run} lo muestra tal cual.
 *
 * @param backend   id del backend que lo generó
 * @param part      part en la forma que pide la herramienta ({@code xc7z020clg400-1})
 * @param outDir    directorio de compilación
 * @param files     archivos que se generan, con rutas relativas a {@code outDir}
 * @param steps     programas que se ejecutan, en orden, con {@code outDir} como directorio de trabajo
 * @param bitstream ruta relativa a {@code outDir} del bitstream que queda al final
 * @param problems  errores (impiden compilar), avisos y notas
 */
public record BuildPlan(String backend, String part, Path outDir, List<GeneratedFile> files, List<Step> steps,
                        String bitstream, List<Problem> problems) {

    /**
     * Archivo que escribe el backend.
     *
     * @param path        ruta relativa al directorio de compilación
     * @param content     contenido (UTF-8)
     * @param description para qué sirve
     * @param generated   {@code false} si es una copia de un archivo del usuario
     *                    (no se muestra en {@code --dry-run})
     */
    public record GeneratedFile(String path, String content, String description, boolean generated) {
    }

    /**
     * Un programa externo.
     *
     * @param name        nombre corto del paso ({@code Síntesis})
     * @param command     programa y argumentos; el programa es una ruta absoluta si se
     *                    encontró, o solo su nombre si no está instalado
     * @param log         archivo, relativo al directorio de compilación, donde queda su salida
     * @param timeoutSec  tiempo máximo
     */
    public record Step(String name, List<String> command, String log, long timeoutSec) {
    }

    public boolean ok() {
        return problems.stream().noneMatch(Problem::isError);
    }

    public Path bitstreamPath() {
        return outDir.resolve(bitstream);
    }
}
