package com.vhdllearn.ufbr.hw;

import com.vhdllearn.ufbr.board.BoardRepository;
import com.vhdllearn.ufbr.hw.OpenFpgaLoader.ChainDevice;
import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Fact;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Relaciona la cadena JTAG leída con las tarjetas de la base.
 *
 * <p>JTAG identifica el <em>chip</em> («xc7z020»), no la tarjeta: varias
 * tarjetas pueden llevar el mismo chip con cableados distintos. Por eso el
 * resultado es una lista de <em>candidatas</em>; si hay más de una, decide el
 * usuario. Nunca se elige sola una tarjeta.
 */
public final class BoardRecognizer {

    /**
     * Tarjeta de la base cuyo chip coincide con una FPGA de la cadena.
     *
     * @param exact   {@code true} si el dispositivo de la tarjeta es igual al modelo; {@code false}
     *                si solo empieza por él (openFPGALoader dice {@code xc7a35} y la tarjeta
     *                {@code xc7a35t})
     * @param trusted si el dato {@code fpga.device} de la tarjeta es confiable
     */
    public record Candidate(Board board, ChainDevice fpga, boolean exact, boolean trusted) {

        public String name() {
            String n = board.board().name().value();
            return n == null ? board.id() : n;
        }
    }

    /**
     * @param chain      dispositivos leídos
     * @param candidates tarjetas posibles, en el orden de la base
     * @param notes      explicaciones para el usuario
     */
    public record Recognition(List<ChainDevice> chain, List<Candidate> candidates, List<String> notes) {
    }

    private BoardRecognizer() {
    }

    public static Recognition recognize(List<ChainDevice> chain, BoardRepository repo) {
        List<Board> boards = new ArrayList<>();
        for (BoardRepository.Entry e : repo.all()) {
            if (e.result().ok()) {
                e.result().board().ifPresent(boards::add);
            }
        }
        return recognize(chain, boards);
    }

    public static Recognition recognize(List<ChainDevice> chain, List<Board> boards) {
        List<Candidate> out = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (chain.isEmpty()) {
            notes.add("No se leyó ningún dispositivo en la cadena JTAG. ¿La tarjeta está encendida y es "
                    + "el cable correcto?");
            return new Recognition(chain, out, notes);
        }
        for (ChainDevice d : chain) {
            if (!d.isFpga()) {
                if (d.type() != null && d.type().toLowerCase(Locale.ROOT).contains("arm")) {
                    notes.add("En la posición " + d.index() + " está " + d.type() + ": es el procesador ARM "
                            + "de un SoC (Zynq), no una FPGA aparte. Es normal.");
                } else {
                    notes.add("En la posición " + d.index() + ": " + d.describe() + ".");
                }
                continue;
            }
            String model = d.model().toLowerCase(Locale.ROOT);
            boolean any = false;
            for (Board b : boards) {
                Fact<String> dev = b.fpga().device();
                if (dev == null || dev.value() == null) {
                    continue;
                }
                String bd = dev.value().toLowerCase(Locale.ROOT);
                boolean exact = bd.equals(model);
                if (exact || bd.startsWith(model)) {
                    out.add(new Candidate(b, d, exact, dev.trusted()));
                    any = true;
                }
            }
            if (!any) {
                notes.add("Ninguna tarjeta instalada lleva la FPGA " + d.model() + " (se busca en el catálogo;"
                        + " una tarjeta propia se puede añadir con 'ufbr import').");
            }
        }
        if (out.size() > 1) {
            notes.add("Hay " + out.size() + " tarjetas instaladas con ese chip: JTAG identifica el chip, no la"
                    + " tarjeta; el USB puede desempatar.");
        }
        return new Recognition(chain, out, notes);
    }
}
