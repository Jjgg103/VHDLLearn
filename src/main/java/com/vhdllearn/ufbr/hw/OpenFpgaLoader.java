package com.vhdllearn.ufbr.hw;

import com.vhdllearn.ufbr.tools.ToolLocator;
import com.vhdllearn.util.ProcessRunner;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Acceso a openFPGALoader, el programador libre que UFBR usa por defecto.
 *
 * <p>Los catálogos (cables con su VID:PID, FPGAs con su IDCODE) se leen de la
 * propia herramienta ({@code --list-cables}, {@code --list-fpga}), nunca de una
 * tabla escrita a mano: así cada dato tiene una fuente comprobable, la versión
 * de openFPGALoader instalada.
 *
 * <p>Los formatos de salida corresponden a openFPGALoader v1.1.1
 * ({@code src/main.cpp}, líneas 406-427, para {@code --detect}).
 */
public final class OpenFpgaLoader {

    /** Cable JTAG que openFPGALoader sabe manejar. */
    public record Cable(String name, String vendorId, String productId) {
        public String vidPid() {
            return vendorId + ":" + productId;
        }
    }

    /** Entrada de {@code --list-fpga}. */
    /**
     * Una tarjeta de {@code --list-boards}.
     *
     * @param name  nombre en openFPGALoader ({@code pynq_z1})
     * @param cable cable por defecto, o {@code null} si es {@code Undefined}
     * @param part  part de la FPGA ({@code xc7z020clg400}), o {@code null} si es {@code Undefined}
     */
    public record Board(String name, String cable, String part) {
    }

    public record FpgaModel(long idcode, String manufacturer, String family, String model) {
    }

    /**
     * Un dispositivo de la cadena JTAG.
     *
     * @param model modelo si es una FPGA conocida ({@code xc7z020}), o {@code null}
     * @param type  tipo si es otro dispositivo conocido ({@code ARM cortex A9}), o {@code null}
     */
    public record ChainDevice(int index, Long idcode, String manufacturer, String family, String model,
                              String type) {

        public boolean isFpga() {
            return model != null;
        }

        public String describe() {
            String id = idcode == null ? "IDCODE desconocido" : String.format("0x%08x", idcode);
            if (model != null) {
                return model + " (" + manufacturer + " " + family + ", " + id + ")";
            }
            if (type != null) {
                return type + " (" + id + ")";
            }
            return "dispositivo que openFPGALoader no conoce (" + id + ")";
        }
    }

    /**
     * Resultado de {@code --detect}.
     *
     * @param ok        si openFPGALoader terminó bien
     * @param chain     dispositivos de la cadena, en orden
     * @param command   la orden ejecutada, para mostrarla
     * @param output    la salida completa
     */
    public record DetectResult(boolean ok, List<ChainDevice> chain, String command, String output) {
    }

    /**
     * Resultado de una carga.
     *
     * @param ok      si openFPGALoader terminó bien
     * @param done    estado del pin DONE leído tras la carga ({@code ir: ... done 1}), o
     *                {@code null} si openFPGALoader no lo dice para esta familia
     * @param command la orden ejecutada, para mostrarla
     * @param output  la salida completa
     */
    public record ProgramResult(boolean ok, Boolean done, String command, String output) {

        /** Cargado: terminó bien y DONE no está bajo. */
        public boolean loaded() {
            return ok && !Boolean.FALSE.equals(done);
        }
    }

    private static final long LIST_TIMEOUT_S = 15;
    private static final long PROGRAM_TIMEOUT_S = 300;
    private static final long DETECT_TIMEOUT_S = 30;

    private final Path executable;

    public OpenFpgaLoader(Path executable) {
        this.executable = executable;
    }

    /**
     * Busca openFPGALoader: {@code -DopenFPGALoader.path}, la variable
     * {@code OPENFPGALOADER}, el {@code PATH} y, por último, las instalaciones
     * habituales de oss-cad-suite ({@link ToolLocator}), porque la GUI
     * lanzada desde el escritorio o el IDE no hereda el {@code PATH} de la terminal.
     */
    public static Optional<OpenFpgaLoader> locate() {
        return ToolLocator.standard().apply("openFPGALoader").map(OpenFpgaLoader::new);
    }

    public Path executable() {
        return executable;
    }

    /** Primera línea de {@code --Version}, p. ej. {@code openFPGALoader v1.1.1}. */
    public String version() {
        ProcessRunner.Result r = ProcessRunner.run(List.of(executable.toString(), "--Version"), null, LIST_TIMEOUT_S);
        return r.output().lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("openFPGALoader");
    }

    public List<Cable> listCables() {
        return parseCables(run("--list-cables"));
    }

    /** {@code --list-boards}: tarjetas que openFPGALoader conoce, con su cable y su part. */
    public List<Board> listBoards() {
        return parseBoards(run("--list-boards"));
    }

    public Map<Long, FpgaModel> listFpgas() {
        return parseFpgas(run("--list-fpga"));
    }

    /**
     * Lee la cadena JTAG del adaptador {@code dev} usando el cable {@code cable}.
     * Solo lee los IDCODE: no carga nada en la FPGA.
     */
    public DetectResult detect(UsbDevice dev, String cable) {
        List<String> cmd = List.of(executable.toString(), "-c", cable, "--busdev-num", dev.busDev(), "--detect");
        ProcessRunner.Result r = ProcessRunner.run(cmd, null, DETECT_TIMEOUT_S);
        String shown = "openFPGALoader -c " + cable + " --busdev-num " + dev.busDev() + " --detect";
        String out = r.launchError() != null ? r.launchError() : r.output();
        if (r.timedOut()) {
            out += "\n(openFPGALoader no respondió en " + DETECT_TIMEOUT_S + " s)";
        }
        return new DetectResult(r.ok(), parseDetect(out), shown, out);
    }

    /**
     * Carga {@code bitstream} en la SRAM de la FPGA en la posición {@code index} de la
     * cadena JTAG. Es volátil: se pierde al apagar la tarjeta, y no toca la flash.
     */
    public ProgramResult program(UsbDevice dev, String cable, int index, Path bitstream) {
        List<String> cmd = programCommand(executable.toString(), dev, cable, index, bitstream);
        ProcessRunner.Result r = ProcessRunner.run(cmd, null, PROGRAM_TIMEOUT_S);
        String out = r.launchError() != null ? r.launchError() : r.output();
        if (r.timedOut()) {
            out += "\n(openFPGALoader no terminó en " + PROGRAM_TIMEOUT_S + " s)";
        }
        return new ProgramResult(r.ok(), parseDone(out),
                String.join(" ", programCommand("openFPGALoader", dev, cable, index, bitstream)), out);
    }

    /** La orden de {@link #program}, con {@code exe} como programa (para mostrarla o ejecutarla). */
    public static List<String> programCommand(String exe, UsbDevice dev, String cable, int index, Path bitstream) {
        return List.of(exe, "-c", cable, "--busdev-num", dev.busDev(), "--index-chain", String.valueOf(index),
                bitstream.toString());
    }

    private static final Pattern DONE = Pattern.compile("\\bdone\\s+([01])\\b");

    /**
     * Tras cargar una serie 7, openFPGALoader v1.1.1 lee el registro de estado e imprime
     * {@code ir: 1 isc_done 1 isc_ena 0 init 1 done 1}. Se toma la última aparición.
     */
    static Boolean parseDone(String output) {
        Matcher m = DONE.matcher(output);
        Boolean done = null;
        while (m.find()) {
            done = m.group(1).equals("1");
        }
        return done;
    }

    private String run(String arg) {
        ProcessRunner.Result r = ProcessRunner.run(List.of(executable.toString(), arg), null, LIST_TIMEOUT_S);
        return r.output();
    }

    // ------------------------------------------------------------------ análisis

    private static final Pattern CABLE = Pattern.compile("^(\\S+)\\s+0x([0-9a-fA-F]{4}):([0-9a-fA-F]{4})\\s*$");

    /** {@code nombre   0x0403:6010} por línea; ignora la cabecera y lo que no tenga esa forma. */
    static List<Board> parseBoards(String text) {
        List<Board> out = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String[] f = line.strip().split("\\s+");
            if (f.length != 3 || (f[0].equals("board") && f[1].equals("name"))) {
                continue;
            }
            out.add(new Board(f[0], undefined(f[1]), undefined(f[2])));
        }
        return out;
    }

    private static String undefined(String s) {
        return s.equalsIgnoreCase("Undefined") ? null : s;
    }

    static List<Cable> parseCables(String text) {
        List<Cable> out = new ArrayList<>();
        for (String line : text.split("\\R")) {
            Matcher m = CABLE.matcher(line.strip());
            if (m.matches()) {
                out.add(new Cable(m.group(1), m.group(2).toLowerCase(Locale.ROOT), m.group(3).toLowerCase(Locale.ROOT)));
            }
        }
        return out;
    }

    /**
     * Tabla de columnas fijas: {@code IDCode  manufacturer  family  model}. La
     * familia puede llevar espacios ({@code artix a7 35t}), así que se corta por
     * la posición de cada título en la cabecera.
     */
    static Map<Long, FpgaModel> parseFpgas(String text) {
        Map<Long, FpgaModel> out = new LinkedHashMap<>();
        int[] cols = null;
        for (String line : text.split("\\R")) {
            if (cols == null) {
                int a = line.indexOf("IDCode");
                int b = line.indexOf("manufacturer");
                int c = line.indexOf("family");
                int d = line.indexOf("model");
                if (a >= 0 && b > a && c > b && d > c) {
                    cols = new int[]{a, b, c, d};
                }
                continue;
            }
            if (!line.strip().startsWith("0x") || line.length() <= cols[3]) {
                continue;
            }
            try {
                long id = Long.parseLong(cut(line, cols[0], cols[1]).substring(2), 16);
                out.putIfAbsent(id, new FpgaModel(id, cut(line, cols[1], cols[2]), cut(line, cols[2], cols[3]),
                        cut(line, cols[3], line.length())));
            } catch (NumberFormatException ex) {
                // línea que no es de la tabla
            }
        }
        return out;
    }

    private static String cut(String line, int from, int to) {
        return line.substring(Math.min(from, line.length()), Math.min(to, line.length())).strip();
    }

    private static final Pattern INDEX = Pattern.compile("^index\\s+(\\d+):\\s*$");
    private static final Pattern FIELD = Pattern.compile("^\\s+(idcode|manufacturer|family|model|type|irlength)\\s+(.*?)\\s*$");

    /**
     * Bloques {@code index N:} seguidos de líneas con tabulador
     * ({@code idcode 0x...}, {@code manufacturer}, {@code family}, {@code model}
     * para FPGAs; {@code type} para otros dispositivos). Un dispositivo que
     * openFPGALoader no conoce aparece solo con su {@code index}.
     */
    static List<ChainDevice> parseDetect(String text) {
        List<ChainDevice> out = new ArrayList<>();
        Integer index = null;
        Map<String, String> f = new LinkedHashMap<>();
        for (String line : (text + "\nindex -1:").split("\\R")) {
            Matcher m = INDEX.matcher(line);
            boolean end = line.equals("index -1:");
            if (m.matches() || end) {
                if (index != null) {
                    out.add(device(index, f));
                }
                index = end ? null : Integer.parseInt(m.group(1));
                f.clear();
                continue;
            }
            Matcher fm = FIELD.matcher(line);
            if (index != null && fm.matches()) {
                f.put(fm.group(1), fm.group(2));
            }
        }
        return out;
    }

    private static ChainDevice device(int index, Map<String, String> f) {
        Long id = null;
        String raw = f.get("idcode");
        if (raw != null && raw.startsWith("0x")) {
            try {
                id = Long.parseLong(raw.substring(2), 16);
            } catch (NumberFormatException ex) {
                id = null;
            }
        }
        return new ChainDevice(index, id, f.get("manufacturer"), f.get("family"), f.get("model"), f.get("type"));
    }
}
