package com.vhdllearn.ufbr.backend;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Ejecuta un {@link BuildPlan}: escribe sus archivos en el directorio de
 * compilación y lanza sus pasos en orden, con ese directorio como directorio de
 * trabajo. La salida completa de cada paso va a su log; se para en el primero
 * que falla.
 *
 * <p>No interpreta los informes de las herramientas (tiempos, ocupación): eso
 * es del hito 5. Solo mira el código de salida y que quede el bitstream.
 */
public final class BuildRunner {

    /** Avisos de progreso, para el CLI y la GUI. */
    public interface Listener {
        void stepStarted(int index, int total, BuildPlan.Step step);

        void stepFinished(int index, int total, BuildPlan.Step step, StepResult result);
    }

    /**
     * @param exitCode   código de salida; {@code -1} si no se pudo lanzar o se agotó el tiempo
     * @param seconds    duración
     * @param timedOut   si se detuvo por agotar el tiempo
     * @param launchError mensaje si no se pudo lanzar, o {@code null}
     */
    public record StepResult(int exitCode, double seconds, boolean timedOut, String launchError) {
        public boolean ok() {
            return exitCode == 0 && !timedOut && launchError == null;
        }
    }

    /**
     * @param ok        si todos los pasos terminaron bien y existe el bitstream
     * @param results   uno por paso ejecutado
     * @param failed    el paso que falló, o {@code null}
     * @param message   explicación del fallo, o {@code null}
     */
    public record Result(boolean ok, List<StepResult> results, BuildPlan.Step failed, String message) {
    }

    private BuildRunner() {
    }

    /** Escribe los archivos del plan. */
    public static void writeFiles(BuildPlan plan) throws IOException {
        for (BuildPlan.GeneratedFile f : plan.files()) {
            Path p = plan.outDir().resolve(f.path());
            Files.createDirectories(p.getParent());
            Files.writeString(p, f.content(), StandardCharsets.UTF_8);
        }
    }

    /** Escribe los archivos y ejecuta los pasos. El plan tiene que estar {@link BuildPlan#ok() sin errores}. */
    public static Result run(BuildPlan plan, Listener listener) throws IOException {
        if (!plan.ok()) {
            throw new IllegalArgumentException("el plan tiene errores");
        }
        Files.createDirectories(plan.outDir());
        // Un bitstream viejo no debe pasar por nuevo si falla algún paso.
        Files.deleteIfExists(plan.bitstreamPath());
        writeFiles(plan);
        List<StepResult> results = new ArrayList<>();
        int n = plan.steps().size();
        for (int i = 0; i < n; i++) {
            BuildPlan.Step s = plan.steps().get(i);
            listener.stepStarted(i + 1, n, s);
            StepResult r = exec(s, plan.outDir());
            results.add(r);
            listener.stepFinished(i + 1, n, s, r);
            if (!r.ok()) {
                String why = r.launchError() != null ? "no se pudo lanzar: " + r.launchError()
                        : r.timedOut() ? "se agotó el tiempo (" + s.timeoutSec() + " s)"
                        : "terminó con código " + r.exitCode();
                return new Result(false, results, s, why);
            }
        }
        if (!Files.isRegularFile(plan.bitstreamPath())) {
            return new Result(false, results, null, "los pasos terminaron bien pero no está " + plan.bitstreamPath());
        }
        return new Result(true, results, null, null);
    }

    static StepResult exec(BuildPlan.Step s, Path dir) {
        long t0 = System.nanoTime();
        Path log = dir.resolve(s.log());
        try {
            Files.createDirectories(log.getParent());
            ProcessBuilder pb = new ProcessBuilder(s.command()).directory(dir.toFile()).redirectErrorStream(true)
                    .redirectOutput(log.toFile());
            pb.environment().putAll(s.env());
            Process p = pb.start();
            p.getOutputStream().close();
            boolean finished = p.waitFor(s.timeoutSec(), TimeUnit.SECONDS);
            if (!finished) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                p.waitFor(5, TimeUnit.SECONDS);
            }
            return new StepResult(finished ? p.exitValue() : -1, seconds(t0), !finished, null);
        } catch (IOException ex) {
            return new StepResult(-1, seconds(t0), false, ex.getMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new StepResult(-1, seconds(t0), false, "ejecución interrumpida");
        }
    }

    /** Últimas {@code n} líneas no vacías de un log, para enseñar por qué falló un paso. */
    public static List<String> tail(Path log, int n) {
        try {
            // Decodificación tolerante: un byte que no es UTF-8 no debe esconder el error.
            List<String> lines = new String(Files.readAllBytes(log), StandardCharsets.UTF_8).lines()
                    .filter(l -> !l.isBlank()).toList();
            return lines.subList(Math.max(0, lines.size() - n), lines.size());
        } catch (IOException ex) {
            return List.of();
        }
    }

    private static double seconds(long t0) {
        return (System.nanoTime() - t0) / 1e9;
    }
}
