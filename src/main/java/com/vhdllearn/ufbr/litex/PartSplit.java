package com.vhdllearn.ufbr.litex;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Separa un part ({@code xc7a35ticsg324-1L}, {@code LFE5U-45F-6BG381C},
 * {@code ice40-up5k-sg48}) en dispositivo, encapsulado y grado de velocidad.
 *
 * <p>Lo que no sigue un formato conocido conserva el part entero como
 * dispositivo: el reconocimiento compara por prefijo con el modelo que da
 * openFPGALoader ({@code xc7a35}, {@code LFE5U-45}), así que sigue funcionando.
 *
 * @param family familia deducida del prefijo, o {@code null}
 */
public record PartSplit(String device, String pkg, String speed, String family) {

    /** Encapsulados de Xilinx: 2 a 4 letras y 3 o 4 cifras ({@code csg324}, {@code sbva484}). */
    private static final Pattern XILINX_PKG = Pattern.compile("[a-z]{2,4}\\d{3,4}");
    private static final Pattern ECP5 = Pattern.compile("(?i)^(LFE5U[A-Z0-9]*-\\d+F)-(\\d)([A-Z]+\\d+)([CI])?$");
    private static final Pattern NEXUS = Pattern.compile("(?i)^(LIFCL-\\d+|LFCPNX-\\d+|LFD2NX-\\d+)-(\\d)([A-Z]+\\d+)([CIA])?$");
    private static final Pattern ICE40 = Pattern.compile("(?i)^ice40-?([a-z]{2}\\d+k?)-([a-z]+\\d+)(?::.*)?$");

    public static PartSplit of(String vendor, String part, String gowinDeviceName) {
        String p = part.strip();
        String low = p.toLowerCase(Locale.ROOT);
        if ("xilinx".equals(vendor) || low.startsWith("xc")) {
            return xilinx(low);
        }
        Matcher m;
        if ((m = ECP5.matcher(p)).matches()) {
            return new PartSplit(m.group(1).toUpperCase(Locale.ROOT), m.group(3).toUpperCase(Locale.ROOT),
                    m.group(2), "ecp5");
        }
        if ((m = NEXUS.matcher(p)).matches()) {
            return new PartSplit(m.group(1).toUpperCase(Locale.ROOT), m.group(3).toUpperCase(Locale.ROOT),
                    m.group(2), "nexus");
        }
        if ((m = ICE40.matcher(p)).matches()) {
            return new PartSplit("iCE40" + m.group(1).toUpperCase(Locale.ROOT), m.group(2).toUpperCase(Locale.ROOT),
                    null, "ice40");
        }
        if ("gowin".equals(vendor) || low.startsWith("gw")) {
            String dev = gowinDeviceName != null ? gowinDeviceName : p;
            String fam = dev.toUpperCase(Locale.ROOT).replaceFirst("^(GW\\dA?).*", "$1").toLowerCase(Locale.ROOT);
            return new PartSplit(dev, null, null, fam.startsWith("gw") ? fam : null);
        }
        return new PartSplit(p, null, null, null);
    }

    private static PartSplit xilinx(String low) {
        String[] dash = low.split("-", 2);
        String head = dash[0];
        String rest = dash.length > 1 ? dash[1] : null;
        String device;
        String pkg;
        String speed;
        String[] restParts = rest == null ? new String[0] : rest.split("-", 2);
        if (restParts.length > 0 && XILINX_PKG.matcher(restParts[0]).matches()) {
            // xc7a35t-cpg236-1
            device = head;
            pkg = restParts[0];
            speed = restParts.length > 1 ? "-" + restParts[1] : null;
        } else {
            // xc7z020clg400-1: se prefieren encapsulados de 3 letras (csg, clg, ffg...), luego 4 y 2
            device = head;
            pkg = null;
            outer:
            for (int letters : new int[]{3, 4, 2}) {
                for (int cut = 3; cut < head.length(); cut++) {
                    String tail = head.substring(cut);
                    if (tail.matches("[a-z]{" + letters + "}\\d{3,4}")) {
                        device = head.substring(0, cut);
                        pkg = tail;
                        break outer;
                    }
                }
            }
            speed = rest != null ? "-" + rest : null;
        }
        return new PartSplit(device, pkg, speed, xilinxFamily(device));
    }

    private static String xilinxFamily(String device) {
        if (device.startsWith("xc7z")) {
            return "zynq-7000";
        }
        if (device.startsWith("xc7a")) {
            return "artix-7";
        }
        if (device.startsWith("xc7k")) {
            return "kintex-7";
        }
        if (device.startsWith("xc7s")) {
            return "spartan-7";
        }
        if (device.startsWith("xc7v")) {
            return "virtex-7";
        }
        if (device.startsWith("xc6s")) {
            return "spartan-6";
        }
        if (device.startsWith("xczu") || device.startsWith("xck26") || device.startsWith("xck24")) {
            return "zynq-ultrascale+";
        }
        if (device.startsWith("xcku") || device.startsWith("xcvu") || device.startsWith("xcau")) {
            return device.endsWith("p") ? "ultrascale+" : "ultrascale";
        }
        return null;
    }
}
