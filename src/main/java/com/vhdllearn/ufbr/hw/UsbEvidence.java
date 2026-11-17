package com.vhdllearn.ufbr.hw;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Segundo paso del reconocimiento: qué dice el USB del adaptador sobre cada
 * tarjeta candidata.
 *
 * <p>Fuentes, las dos citadas:
 * <ul>
 *   <li>la tabla de apio ({@link ApioBoards}): VID:PID y, en algunas tarjetas, una
 *       regex de la cadena de producto;</li>
 *   <li>{@code openFPGALoader --list-boards}: el cable de cada tarjeta, y con
 *       {@code --list-cables}, el VID:PID de ese cable.</li>
 * </ul>
 *
 * <p>Ninguna de las dos usa los id de UFBR (LiteX-boards), así que la relación
 * entre una tarjeta de UFBR y una de estas tablas se <em>deduce</em>: el mismo
 * nombre (sin el prefijo del fabricante, sin guiones) y el mismo chip. Es una
 * deducción conservadora: si el nombre no coincide, no se relacionan.
 */
public final class UsbEvidence {

    /** De más a menos fuerte. */
    public enum Support {
        /** El usuario ya dijo que este adaptador es esta tarjeta ({@link KnownProbes}). */
        REMEMBERED,
        /** VID:PID y cadena de producto coinciden con una fuente. */
        PRODUCT,
        /** Coincide el VID:PID, pero lo comparten muchas tarjetas: no desempata. */
        VIDPID,
        /** Ninguna fuente dice nada de esta tarjeta. */
        NONE,
        /** Una fuente dice otro VID:PID u otra cadena de producto: probablemente no es esta. */
        CONTRADICTS
    }

    /**
     * @param support la conclusión
     * @param reasons por qué, con la fuente citada
     */
    public record Evidence(Support support, List<String> reasons) {

        public static final Evidence NONE = new Evidence(Support.NONE, List.of());
    }

    private final UsbDevice dev;
    private final ApioBoards apio;
    private final List<OpenFpgaLoader.Board> ofl;
    private final List<OpenFpgaLoader.Cable> cables;
    private final String oflVersion;
    private final Optional<KnownProbes.Known> known;

    /**
     * @param dev        el adaptador
     * @param apio       tabla de apio, o {@code null} si no se pudo obtener
     * @param ofl        {@code openFPGALoader --list-boards} (vacía si no está)
     * @param cables     {@code openFPGALoader --list-cables}
     * @param oflVersion versión de openFPGALoader, para citarla
     * @param known      lo que el usuario recordó para este adaptador
     */
    public UsbEvidence(UsbDevice dev, ApioBoards apio, List<OpenFpgaLoader.Board> ofl,
                       List<OpenFpgaLoader.Cable> cables, String oflVersion, Optional<KnownProbes.Known> known) {
        this.dev = dev;
        this.apio = apio;
        this.ofl = ofl;
        this.cables = cables;
        this.oflVersion = oflVersion == null ? "openFPGALoader" : oflVersion;
        this.known = known;
    }

    public UsbDevice device() {
        return dev;
    }

    public ApioBoards apio() {
        return apio;
    }

    /** Qué dice el USB de la tarjeta {@code id} con part {@code part}. */
    public Evidence about(String id, String part) {
        if (known.isPresent() && id.equals(known.get().board())) {
            return new Evidence(Support.REMEMBERED, List.of("recordaste que este adaptador es " + id
                    + (known.get().date() == null ? "" : " (" + known.get().date() + ")")));
        }
        List<String> pro = new ArrayList<>();
        List<String> con = new ArrayList<>();
        boolean product = false;
        if (apio != null) {
            for (ApioBoards.Entry e : apio.boards()) {
                if (!e.hasUsb() || !linked(id, part, e.id(), e.fpgaId())) {
                    continue;
                }
                String cite = apio.cite(e);
                if (!e.vidPid().equals(dev.vidPid())) {
                    con.add("apio da a " + e.id() + " el USB " + e.vidPid() + " y este es " + dev.vidPid() + " ["
                            + cite + "]");
                } else if (e.productRegex() == null) {
                    pro.add("el USB " + e.vidPid() + " es el que apio da a " + e.id() + ", aunque lo comparten muchas"
                            + " tarjetas [" + cite + "]");
                } else if (dev.product() == null) {
                    pro.add("el USB " + e.vidPid() + " es el de " + e.id() + ", pero el adaptador no da cadena de"
                            + " producto para comprobar «" + e.productRegex() + "» [" + cite + "]");
                } else if (e.productMatches(dev.product())) {
                    product = true;
                    pro.add("el producto «" + dev.product() + "» cumple «" + e.productRegex() + "», el de " + e.id()
                            + " [" + cite + "]");
                } else {
                    con.add("el producto «" + dev.product() + "» no cumple «" + e.productRegex() + "», el de " + e.id()
                            + " [" + cite + "]");
                }
            }
        }
        for (OpenFpgaLoader.Board b : ofl) {
            if (b.cable() == null || !linked(id, part, b.name(), b.part())) {
                continue;
            }
            Optional<OpenFpgaLoader.Cable> c = cables.stream().filter(x -> x.name().equals(b.cable())).findFirst();
            if (c.isEmpty()) {
                continue;                               // dfu, esp32s3...: no es un cable con VID:PID fijo
            }
            String cite = oflVersion + " --list-boards y --list-cables";
            if (c.get().vidPid().equals(dev.vidPid())) {
                pro.add("openFPGALoader programa " + b.name() + " con el cable " + b.cable() + " (" + c.get().vidPid()
                        + "), el mismo USB [" + cite + "]");
            } else {
                con.add("openFPGALoader programa " + b.name() + " con el cable " + b.cable() + " (" + c.get().vidPid()
                        + ") y este USB es " + dev.vidPid() + " [" + cite + "]");
            }
        }
        if (product) {
            return new Evidence(Support.PRODUCT, pro);
        }
        if (!con.isEmpty()) {
            // si una fuente contradice y otra solo coincide en el VID:PID (que comparten muchas), pesa lo contrario
            List<String> all = new ArrayList<>(con);
            all.addAll(pro);
            return new Evidence(Support.CONTRADICTS, all);
        }
        return pro.isEmpty() ? Evidence.NONE : new Evidence(Support.VIDPID, pro);
    }

    // ------------------------------------------------------------------ relación entre tablas

    /**
     * Si la tarjeta {@code ufbrId} (part {@code ufbrPart}) es la {@code otherId} de otra tabla:
     * mismo nombre normalizado (con o sin el prefijo del fabricante) y, si las dos tablas
     * dan el chip, el mismo chip.
     */
    public static boolean linked(String ufbrId, String ufbrPart, String otherId, String otherPart) {
        String o = norm(otherId);
        if (o.isEmpty()) {
            return false;
        }
        String full = norm(ufbrId);
        int dash = ufbrId.indexOf('-');
        String bare = dash > 0 ? norm(ufbrId.substring(dash + 1)) : full;
        if (!o.equals(full) && !o.equals(bare)) {
            return false;
        }
        return samePart(ufbrPart, otherPart);
    }

    /**
     * Mismo chip, tolerando la forma de escribirlo ({@code xc7z020-clg400-1},
     * {@code xc7z020clg400}, {@code ice40-up5k-sg48}): uno empieza por el otro sin guiones.
     * Si falta alguno, no se descarta.
     */
    static boolean samePart(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return true;
        }
        String x = norm(a.replaceFirst(":.*$", ""));
        String y = norm(b.replaceFirst(":.*$", ""));
        return x.startsWith(y) || y.startsWith(x);
    }

    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
