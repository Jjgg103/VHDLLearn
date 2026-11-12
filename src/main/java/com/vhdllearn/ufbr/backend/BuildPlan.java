package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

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
     * @param origin      archivo del usuario del que es copia, o {@code null} si lo genera el
     *                    backend. Las copias no se muestran en {@code --dry-run} y sirven para
     *                    traducir los errores de las herramientas a la ruta original.
     */
    public record GeneratedFile(String path, String content, String description, Path origin) {

        public boolean generated() {
            return origin == null;
        }
    }

    /**
     * Un programa externo.
     *
     * @param name        nombre corto del paso ({@code Síntesis})
     * @param command     programa y argumentos; el programa es una ruta absoluta si se
     *                    encontró, o solo su nombre si no está instalado
     * @param log         archivo, relativo al directorio de compilación, donde queda su salida
     * @param timeoutSec  tiempo máximo
     * @param env         variables de entorno que se añaden a las heredadas
     */
    public record Step(String name, List<String> command, String log, long timeoutSec, Map<String, String> env) {

        public Step(String name, List<String> command, String log, long timeoutSec) {
            this(name, command, log, timeoutSec, Map.of());
        }
    }

    public boolean ok() {
        return problems.stream().noneMatch(Problem::isError);
    }

    /** Copias de archivos del usuario: ruta en el directorio de compilación → original. */
    public Map<String, Path> sourceCopies() {
        Map<String, Path> m = new java.util.LinkedHashMap<>();
        files.stream().filter(f -> !f.generated()).forEach(f -> m.put(f.path(), f.origin()));
        return m;
    }

    public Path bitstreamPath() {
        return outDir.resolve(bitstream);
    }
}
