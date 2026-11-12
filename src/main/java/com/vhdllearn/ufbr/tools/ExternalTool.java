package com.vhdllearn.ufbr.tools;

import java.util.List;

/**
 * Programa externo que UFBR sabe usar. El catálogo es neutral: las
 * herramientas libres y las de los fabricantes conviven en la misma lista,
 * clasificadas solo por la función que cumplen en el flujo.
 *
 * @param executable  nombre del ejecutable (sin extensión)
 * @param role        función en el flujo
 * @param versionArgs argumentos que imprimen la versión, o vacío si el programa no tiene
 * @param description para qué lo usa UFBR
 */
public record ExternalTool(String executable, Role role, List<String> versionArgs, String description) {

    public enum Role {
        HDL_FRONTEND("Análisis y síntesis de VHDL"),
        SYNTHESIS("Síntesis lógica"),
        PLACE_AND_ROUTE("Colocación y enrutado"),
        BITSTREAM("Generación de bitstream"),
        PROGRAMMER("Detección y programación por JTAG"),
        VENDOR_SUITE("Suite del fabricante (opcional)");

        public final String label;

        Role(String label) {
            this.label = label;
        }
    }

    /** Catálogo conocido, en el orden en que se muestra. */
    public static final List<ExternalTool> CATALOG = List.of(
            new ExternalTool("ghdl", Role.HDL_FRONTEND, List.of("--version"),
                    "valida la sintaxis; ghdl --synth convierte VHDL en netlist para el flujo abierto"),
            new ExternalTool("yosys", Role.SYNTHESIS, List.of("-V"), "síntesis abierta"),
            new ExternalTool("nextpnr-ice40", Role.PLACE_AND_ROUTE, List.of("--version"), "Lattice iCE40"),
            new ExternalTool("nextpnr-ecp5", Role.PLACE_AND_ROUTE, List.of("--version"), "Lattice ECP5"),
            new ExternalTool("nextpnr-himbaechel", Role.PLACE_AND_ROUTE, List.of("--version"),
                    "arquitecturas nuevas (Gowin, Xilinx 7-series...)"),
            new ExternalTool("nextpnr-xilinx", Role.PLACE_AND_ROUTE, List.of("--version"), "Xilinx 7-series (openXC7)"),
            new ExternalTool("icepack", Role.BITSTREAM, List.of(), "Lattice iCE40 (IceStorm)"),
            new ExternalTool("ecppack", Role.BITSTREAM, List.of(), "Lattice ECP5 (Trellis)"),
            new ExternalTool("fasm2frames", Role.BITSTREAM, List.of(), "Xilinx 7-series (Project X-Ray, openXC7)"),
            new ExternalTool("xc7frames2bit", Role.BITSTREAM, List.of(), "Xilinx 7-series (Project X-Ray, openXC7)"),
            new ExternalTool("openFPGALoader", Role.PROGRAMMER, List.of("--Version"), "programador universal"),
            new ExternalTool("vivado", Role.VENDOR_SUITE, List.of("-version"), "AMD/Xilinx"),
            new ExternalTool("quartus_sh", Role.VENDOR_SUITE, List.of("--version"), "Intel/Altera"),
            new ExternalTool("gw_sh", Role.VENDOR_SUITE, List.of(), "Gowin"));
}
