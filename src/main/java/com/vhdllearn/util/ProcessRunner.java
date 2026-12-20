package com.vhdllearn.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Ejecuta un programa externo con tiempo límite, mezclando stdout y stderr y
 * limitando la cantidad de salida que se guarda en memoria.
 */
public final class ProcessRunner {

    public static final int DEFAULT_MAX_OUTPUT_CHARS = 200_000;
    /** Valor de {@link Result#launchError()} cuando el hilo que esperaba fue interrumpido. */
    public static final String INTERRUPTED = "ejecución interrumpida";

    /**
     * Resultado de una ejecución.
     *
     * @param exitCode  código de salida; {@code -1} si no se pudo lanzar o se agotó el tiempo
     * @param output    salida combinada (posiblemente truncada)
     * @param timedOut  si se detuvo por agotar el tiempo
     * @param launchError mensaje si el programa no se pudo lanzar, o {@code null}
     */
    public record Result(int exitCode, String output, boolean timedOut, String launchError) {

        public boolean ok() {
            return exitCode == 0 && !timedOut && launchError == null;
        }
    }

    private ProcessRunner() {
    }

    public static Result run(List<String> command, Path workDir, long timeoutSeconds) {
        return run(command, workDir, timeoutSeconds, DEFAULT_MAX_OUTPUT_CHARS);
    }

    public static Result run(List<String> command, Path workDir, long timeoutSeconds, int maxOutputChars) {
        try {
            ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
            if (workDir != null) {
                pb.directory(workDir.toFile());
            }
            Process p = pb.start();
            p.getOutputStream().close();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> readCapped(p.getInputStream(), out, maxOutputChars), "salida-proceso");
            reader.setDaemon(true);
            reader.start();
            boolean finished = p.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                p.waitFor(5, TimeUnit.SECONDS);
            }
            reader.join(2000);
            synchronized (out) {
                return new Result(finished ? p.exitValue() : -1, out.toString(), !finished, null);
            }
        } catch (IOException ex) {
            return new Result(-1, "", false, ex.getMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Result(-1, "", false, INTERRUPTED);
        }
    }

    private static void readCapped(InputStream in, StringBuilder out, int maxChars) {
        byte[] buf = new byte[8192];
        boolean truncated = false;
        try (in) {
            int n;
            while ((n = in.read(buf)) > 0) {
                synchronized (out) {
                    if (out.length() < maxChars) {
                        out.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    } else if (!truncated) {
                        out.append("\n… (salida truncada)\n");
                        truncated = true;
                    }
                }
            }
        } catch (IOException ignored) {
            // el proceso terminó o fue destruido
        }
    }
}
