package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.board.Problem;
import com.vhdllearn.ufbr.model.Fact;
import com.vhdllearn.ufbr.model.Fpga;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * El part de una FPGA de Xilinx tal como lo piden sus herramientas:
 * dispositivo + encapsulado + grado de velocidad, {@code xc7z020clg400-1}.
 *
 * <p>Las tarjetas lo escriben de varias formas ({@code xc7z020clg400-1} en los
 * board files, {@code xc7z020-clg400-1} en LiteX), así que se compone a partir
 * de {@code device}, {@code package} y {@code speed_grade}, que el modelo ya
 * tiene separados.
 */
final class XilinxPart {

    private XilinxPart() {
    }

    /**
     * @param part     {@code xc7z020clg400-1}, o vacío si no se pudo formar
     * @param device   {@code xc7z020}
     * @param problems por qué no se pudo formar, o el aviso de datos no verificados
     */
    record Result(Optional<String> part, String device, List<Problem> problems) {
    }

    static boolean isXilinx(Fpga f) {
        return f.vendor().value() != null && f.vendor().value().equalsIgnoreCase("xilinx");
    }

    static Result of(Fpga f, boolean allowUnverified) {
        String device = lower(f.device());
        String pkg = lower(f.pkg());
        String speed = lower(f.speedGrade());
        if (device == null || pkg == null || speed == null) {
            return new Result(Optional.empty(), device, List.of(Problem.error("fpga",
                    "la tarjeta no indica el dispositivo, el encapsulado o el grado de velocidad del chip;"
                            + " sin ellos no se puede elegir el part")));
        }
        if (!speed.startsWith("-")) {
            speed = "-" + speed;
        }
        String part = device + pkg + speed;
        boolean trusted = f.device().trusted() && f.pkg().trusted() && f.speedGrade().trusted();
        if (!trusted && !allowUnverified) {
            return new Result(Optional.empty(), device, List.of(Problem.error("fpga",
                    "el part " + part + " sale de datos no verificados de la tarjeta; compruébalo y usa"
                            + " --allow-unverified")));
        }
        List<Problem> p = trusted ? List.of()
                : List.of(Problem.warning("fpga", "part " + part + " no verificado (--allow-unverified)"));
        return new Result(Optional.of(part), device, p);
    }

    private static String lower(Fact<String> f) {
        return f.known() ? f.value().strip().toLowerCase(Locale.ROOT) : null;
    }
}
