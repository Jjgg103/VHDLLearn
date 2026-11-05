package com.vhdllearn.ghdl;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Invoca el compilador/simulador GHDL como proceso externo.
 *
 * <p>El código del editor se escribe en un directorio temporal propio de la
 * sesión, se analiza ({@code ghdl -a}), se elabora y se ejecuta
 * ({@code ghdl --elab-run}). Los mensajes se devuelven ya interpretados como
 * {@link GhdlDiagnostic}.
 *
 * <p>El ejecutable se busca en la propiedad {@code -Dghdl.path=...}, en la
 * variable de entorno {@code GHDL} y, si no, en el {@code PATH}.
 */
public final class GhdlRunner {

    public static final String SOURCE_NAME = "diseno.vhd";
    private static final int MAX_OUTPUT_CHARS = 200_000;
    private static final long ANALYZE_TIMEOUT_S = 20;
    private static final long RUN_TIMEOUT_S = 60;

    /** Opciones de compilación/simulación elegidas por el usuario. */
    public record Options(String std, boolean synopsys, String stopTime, String topEntity) {

        public static Options defaults() {
            return new Options("08", true, "1us", null);
        }

        List<String> flags(Path workDir) {
            List<String> f = new ArrayList<>(List.of("--std=" + std, "--workdir=" + workDir));
            if (synopsys) {
                f.add("-fsynopsys");
            }
            return f;
        }
    }

    /** Resultado de una invocación completa. */
    public record Result(boolean success, String log, List<GhdlDiagnostic> diagnostics,
                         String topEntity, Path waveFile) {

        public long errorCount() {
            return diagnostics.stream().filter(GhdlDiagnostic::isError).count();
        }
    }

    private record Exec(int exitCode, String output, boolean timedOut) { }

    private final Path executable;
    private final Path baseDir;

    private GhdlRunner(Path executable) throws IOException {
        this.executable = executable;
        this.baseDir = Files.createTempDirectory("vhdllearn-ghdl-");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> deleteTree(baseDir)));
    }

    /** Crea un ejecutor si GHDL está instalado. */
    public static Optional<GhdlRunner> locate() {
        return findExecutable().flatMap(p -> {
            try {
                return Optional.of(new GhdlRunner(p));
            } catch (IOException ex) {
                return Optional.empty();
            }
        });
    }

    private static Optional<Path> findExecutable() {
        for (String explicit : new String[]{System.getProperty("ghdl.path"), System.getenv("GHDL")}) {
            if (explicit != null && !explicit.isBlank() && Files.isExecutable(Path.of(explicit))) {
                return Optional.of(Path.of(explicit));
            }
        }
        String path = System.getenv("PATH");
        if (path == null) {
            return Optional.empty();
        }
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        for (String dir : path.split(File.pathSeparator)) {
            for (String name : windows ? new String[]{"ghdl.exe", "ghdl"} : new String[]{"ghdl"}) {
                Path p = Path.of(dir, name);
                if (Files.isRegularFile(p) && Files.isExecutable(p)) {
                    return Optional.of(p);
                }
            }
        }
        return Optional.empty();
    }

    public Path executable() {
        return executable;
    }

    /** Primera línea de {@code ghdl --version}, p. ej. "GHDL 6.0.0 ...". */
    public String version() {
        Exec e = exec(baseDir, List.of("--version"), 10);
        return e.output().lines().findFirst().orElse("GHDL").trim();
    }

    // ------------------------------------------------------------- acciones

    /** Comprobación rápida de sintaxis y semántica ({@code ghdl -s}), sin generar nada. */
    public Result check(String code, Options opt) {
        Path dir = prepare("check", code);
        List<String> args = new ArrayList<>(List.of("-s"));
        args.addAll(opt.flags(dir));
        args.add(SOURCE_NAME);
        Exec e = exec(dir, args, ANALYZE_TIMEOUT_S);
        return result(e.exitCode() == 0 && !e.timedOut(), header("ghdl", args) + e.output()
                + timeoutNote(e), null, null);
    }

    /** Analiza ({@code ghdl -a}) sin elaborar ni simular. */
    public Result analyze(String code, Options opt) {
        Path dir = prepare("build", code);
        StringBuilder log = new StringBuilder();
        boolean ok = analyzeInto(dir, opt, log);
        return result(ok, log.toString(), null, null);
    }

    /** Analiza, elabora y simula hasta {@code opt.stopTime()} guardando las ondas en GHW. */
    public Result simulate(String code, Options opt) {
        Path dir = prepare("build", code);
        StringBuilder log = new StringBuilder();
        if (!analyzeInto(dir, opt, log)) {
            return result(false, log.toString(), null, null);
        }

        String top = opt.topEntity();
        if (top == null || top.isBlank()) {
            List<String> args = new ArrayList<>(List.of("--find-top"));
            args.addAll(opt.flags(dir));
            Exec e = exec(dir, args, ANALYZE_TIMEOUT_S);
            log.append(header("ghdl", args)).append(e.output());
            top = e.exitCode() == 0 ? e.output().strip() : null;
            if (top == null || top.isEmpty() || top.contains(" ") || top.contains("\n")) {
                log.append("\nNo se pudo determinar la entidad superior automáticamente.\n"
                        + "Elige una en GHDL → Entidad superior...  Entidades encontradas: "
                        + String.join(", ", entityNames(code)) + "\n");
                return result(false, log.toString(), null, null);
            }
        }

        Path wave = dir.resolve("ondas.ghw");
        List<String> args = new ArrayList<>(List.of("--elab-run"));
        args.addAll(opt.flags(dir));
        args.add(top);
        if (opt.stopTime() != null && !opt.stopTime().isBlank()) {
            args.add("--stop-time=" + opt.stopTime().replace(" ", ""));
        }
        args.add("--wave=" + wave);
        Exec e = exec(dir, args, RUN_TIMEOUT_S);
        log.append(header("ghdl", args)).append(e.output()).append(timeoutNote(e));
        boolean ok = e.exitCode() == 0 && !e.timedOut();
        log.append(ok ? "\nSimulación terminada correctamente.\n"
                : "\nLa simulación terminó con errores (código " + e.exitCode() + ").\n");
        return result(ok, log.toString(), top, Files.exists(wave) ? wave : null);
    }

    private boolean analyzeInto(Path dir, Options opt, StringBuilder log) {
        List<String> args = new ArrayList<>(List.of("-a"));
        args.addAll(opt.flags(dir));
        args.add(SOURCE_NAME);
        Exec e = exec(dir, args, ANALYZE_TIMEOUT_S);
        log.append(header("ghdl", args)).append(e.output()).append(timeoutNote(e));
        return e.exitCode() == 0 && !e.timedOut();
    }

    // ------------------------------------------------------------- utilidades

    /** Nombres de entidades declaradas en el código (para elegir la superior). */
    public static List<String> entityNames(String code) {
        Set<String> names = new LinkedHashSet<>();
        Matcher m = Pattern.compile("(?im)^\\s*entity\\s+(\\w+)\\s+is\\b").matcher(stripComments(code));
        while (m.find()) {
            names.add(m.group(1).toLowerCase());
        }
        return List.copyOf(names);
    }

    private static String stripComments(String code) {
        return code.replaceAll("--[^\\n]*", "");
    }

    private Result result(boolean ok, String log, String top, Path wave) {
        List<GhdlDiagnostic> diags = log.lines()
                .map(l -> GhdlDiagnostic.parse(l, SOURCE_NAME))
                .flatMap(Optional::stream)
                .toList();
        return new Result(ok, log, diags, top, wave);
    }

    /**
     * Prepara un subdirectorio limpio (sin bibliotecas de compilaciones
     * anteriores, para que no queden unidades obsoletas) con el código actual.
     */
    private Path prepare(String sub, String code) {
        try {
            Path dir = baseDir.resolve(sub);
            deleteTree(dir);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(SOURCE_NAME), code, StandardCharsets.UTF_8);
            return dir;
        } catch (IOException ex) {
            throw new UncheckedIOException("No se pudo preparar el directorio de GHDL", ex);
        }
    }

    private Exec exec(Path dir, List<String> args, long timeoutS) {
        List<String> cmd = new ArrayList<>();
        cmd.add(executable.toString());
        cmd.addAll(args);
        try {
            Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
            p.getOutputStream().close();
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> readCapped(p.getInputStream(), out), "ghdl-salida");
            reader.setDaemon(true);
            reader.start();
            boolean finished = p.waitFor(timeoutS, TimeUnit.SECONDS);
            if (!finished) {
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
                p.waitFor(5, TimeUnit.SECONDS);
            }
            reader.join(2000);
            synchronized (out) {
                return new Exec(finished ? p.exitValue() : -1, out.toString(), !finished);
            }
        } catch (IOException ex) {
            return new Exec(-1, "No se pudo ejecutar GHDL: " + ex.getMessage() + "\n", false);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Exec(-1, "Ejecución de GHDL interrumpida.\n", false);
        }
    }

    private static void readCapped(InputStream in, StringBuilder out) {
        byte[] buf = new byte[8192];
        boolean truncated = false;
        try (in) {
            int n;
            while ((n = in.read(buf)) > 0) {
                synchronized (out) {
                    if (out.length() < MAX_OUTPUT_CHARS) {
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

    private static String header(String prog, List<String> args) {
        return "$ " + prog + " " + String.join(" ", args) + "\n";
    }

    private static String timeoutNote(Exec e) {
        return e.timedOut() ? "\nGHDL tardó demasiado y se detuvo. "
                + "¿Falta un 'wait' o un tiempo de parada?\n" : "";
    }

    private static void deleteTree(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // temporal: si no se puede borrar no es grave
        }
    }
}
