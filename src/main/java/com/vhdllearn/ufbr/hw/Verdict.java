package com.vhdllearn.ufbr.hw;

import com.vhdllearn.ufbr.hw.UsbEvidence.Evidence;
import com.vhdllearn.ufbr.hw.UsbEvidence.Support;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Respuesta graduada del reconocimiento en dos pasos (chip por JTAG, tarjeta
 * por USB): «es esta tarjeta», «es una de estas» o «solo sé el chip».
 *
 * <p>Nunca se descarta una tarjeta solo porque el USB no diga nada de ella:
 * las tablas USB cubren pocas tarjetas. Se descarta cuando una fuente citada
 * dice otro VID:PID u otra cadena de producto, y aun así se sigue mostrando
 * aparte por si la tabla estuviera mal.
 *
 * @param level     el grado de la respuesta
 * @param options   tarjetas posibles, de más a menos probable; con {@link Level#BOARD},
 *                  la primera es la respuesta
 * @param discarded tarjetas con el chip leído que el USB contradice
 * @param chips     modelos de FPGA leídos por JTAG (vacío si no se pudo leer)
 * @param basis     por qué se da esa respuesta, en una frase
 * @param byUsbOnly si la respuesta sale solo del USB (sin chip leído: iCE40, por ejemplo)
 */
public record Verdict(Level level, List<Option> options, List<Option> discarded, List<String> chips, String basis,
                      boolean byUsbOnly) {

    public enum Level {
        /** «Es esta tarjeta»: la única que queda, o la que el usuario recordó. */
        BOARD("Es esta tarjeta"),
        /** «Es una de estas». */
        SHORTLIST("Es una de estas tarjetas"),
        /** «Solo sé el chip»: se leyó la FPGA pero ninguna tarjeta conocida la lleva. */
        CHIP_ONLY("Solo sé el chip"),
        /** Ni chip ni tarjeta. */
        UNKNOWN("No se reconoce");

        public final String label;

        Level(String label) {
            this.label = label;
        }
    }

    /**
     * Una tarjeta posible.
     *
     * @param id        id en UFBR
     * @param name      nombre legible
     * @param part      part de la FPGA
     * @param installed si ya está en la base (incluida o descargada); si no, está en el catálogo
     * @param usb       lo que dice el USB de ella
     */
    public record Option(String id, String name, String part, boolean installed, Evidence usb) {
    }

    /** La respuesta, si es {@link Level#BOARD}. */
    public java.util.Optional<Option> answer() {
        return level == Level.BOARD ? java.util.Optional.of(options.getFirst()) : java.util.Optional.empty();
    }

    /**
     * Gradúa la respuesta.
     *
     * @param chips      modelos de FPGA leídos por JTAG
     * @param candidates tarjetas con alguno de esos chips (instaladas y del catálogo), o
     *                   las que dio el USB si no hay chip
     * @param byUsbOnly  si las candidatas salen del USB y no del chip
     */
    public static Verdict grade(List<String> chips, List<Option> candidates, boolean byUsbOnly) {
        return grade(chips, candidates, byUsbOnly, true);
    }

    /**
     * @param complete si se buscó también en el catálogo de internet. Si no (sin red,
     *                 {@code --offline}, {@code --boards-dir}), «es la única» solo vale para
     *                 las instaladas y no se afirma «es esta tarjeta» por eso.
     */
    public static Verdict grade(List<String> chips, List<Option> candidates, boolean byUsbOnly, boolean complete) {
        String notSearched = complete ? "" : " (no se buscó en el catálogo de internet: puede haber otras)";
        if (candidates.isEmpty()) {
            return chips.isEmpty()
                    ? new Verdict(Level.UNKNOWN, List.of(), List.of(), chips, "no se leyó ningún chip y el USB no"
                    + " identifica la tarjeta" + notSearched, byUsbOnly)
                    : new Verdict(Level.CHIP_ONLY, List.of(), List.of(), chips, "ninguna tarjeta "
                    + (complete ? "conocida" : "instalada") + " lleva " + String.join(", ", chips) + notSearched
                    + ": se puede sintetizar para el chip (ufbr synth), pero sin pines no hay bitstream", byUsbOnly);
        }
        List<Option> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparingInt(o -> o.usb().support().ordinal()));     // estable
        List<Option> kept = sorted.stream().filter(o -> o.usb().support() != Support.CONTRADICTS).toList();
        List<Option> discarded = sorted.stream().filter(o -> o.usb().support() == Support.CONTRADICTS).toList();
        String allContradict = "";
        if (kept.isEmpty()) {
            kept = sorted;
            discarded = List.of();
            allContradict = " (el USB contradice a todas: quizá las tablas USB están incompletas)";
        }
        Option first = kept.getFirst();
        Support best = first.usb().support();
        long atBest = kept.stream().filter(o -> o.usb().support() == best).count();
        String what = byUsbOnly ? "el USB" : "el chip";
        if (best == Support.REMEMBERED) {
            return new Verdict(Level.BOARD, kept, discarded, chips, "recordaste que este adaptador es " + first.id(),
                    byUsbOnly);
        }
        if (kept.size() == 1 && !complete && discarded.isEmpty() && best != Support.PRODUCT) {
            return new Verdict(Level.SHORTLIST, kept, discarded, chips, "es la única instalada con "
                    + (byUsbOnly ? "ese USB" : String.join(", ", chips)) + notSearched, byUsbOnly);
        }
        if (kept.size() == 1) {
            String why = discarded.isEmpty()
                    ? (byUsbOnly ? "el USB solo encaja con " + first.id()
                    : "es la única tarjeta conocida con " + String.join(", ", chips))
                    : "de las " + sorted.size() + " tarjetas con " + String.join(", ", chips) + ", el USB descarta las"
                    + " demás";
            return new Verdict(Level.BOARD, kept, discarded, chips, why + allContradict, byUsbOnly);
        }
        // Una cadena de producto que casa con una tarjeta la pone primera, pero no basta para
        // decir «es esta»: las tablas solo traen la cadena de unas pocas, y las demás (sin dato)
        // podrían presentarse igual (varias tarjetas de Digilent dicen «Digilent USB Device»).
        String why = kept.size() + " tarjetas encajan con " + what
                + (best == Support.PRODUCT && atBest == 1 ? "; la más probable es " + first.id() + ", porque la"
                + " cadena de producto del USB es la suya, pero de las demás las tablas USB no la dan"
                : best == Support.PRODUCT ? " y la cadena de producto del USB no desempata"
                : best == Support.VIDPID ? "; su USB (" + "VID:PID compartido) no desempata"
                : "; el USB no dice nada que las distinga")
                + (discarded.isEmpty() ? "" : " (" + discarded.size() + " descartada(s) por el USB)") + notSearched;
        return new Verdict(Level.SHORTLIST, kept, discarded, chips, why + allContradict, byUsbOnly);
    }
}
