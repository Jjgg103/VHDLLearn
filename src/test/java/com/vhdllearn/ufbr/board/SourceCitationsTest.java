package com.vhdllearn.ufbr.board;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** Las citas {@code source} se comprueban contra el contenido real del archivo citado. */
class SourceCitationsTest {

    private static final String XDC = """
            ## Clock 12 MHz
            set_property -dict { PACKAGE_PIN 35 IOSTANDARD LVCMOS33 } [get_ports clk]; create_clock -period 83.333 [get_ports clk]
            ## LEDs
            set_property -dict { PACKAGE_PIN 11 IOSTANDARD LVCMOS33 } [get_ports {led[0]}]
            set_property -dict { PACKAGE_PIN 37 IOSTANDARD LVCMOS33 } [get_ports {led[1]}]
            """;
    private static final String SHA = SourceCitations.sha256(XDC.getBytes(StandardCharsets.UTF_8));
    private static final Function<String, Optional<byte[]>> FILES =
            f -> Optional.ofNullable(Map.of("s/a.xdc", XDC.getBytes(StandardCharsets.UTF_8)).get(f));

    private static BoardLoader.Result check(String yaml) {
        return BoardLoader.parse(yaml, "t.yaml", FILES);
    }

    private static String messages(BoardLoader.Result r) {
        return String.join("\n", r.problems().stream().map(Problem::toString).toList());
    }

    /** {@code MINIMA} cita líneas que no coinciden con este XDC; aquí se ajustan. */
    private static String valida() {
        return BoardLoaderTest.MINIMA.replace("0".repeat(64), SHA)
                .replace("name: {value: Mini, confidence: documented, source: \"s/a.xdc:1\"}",
                        "name: {confidence: unknown}")
                .replace("vendor: {value: lattice, confidence: documented, source: \"s/a.xdc:1\"}",
                        "vendor: {confidence: unknown}")
                .replace("part: {value: ice40up5k-sg48, confidence: documented, source: \"s/a.xdc:1\"}",
                        "part: {confidence: unknown}")
                .replace("{index: 0, pin: \"11\", iostandard: LVCMOS33, confidence: documented, source: \"s/a.xdc:3\"}",
                        "{index: 0, pin: \"11\", iostandard: LVCMOS33, confidence: documented, source: \"s/a.xdc:4\"}")
                .replace("{index: 1, pin: \"37\", iostandard: LVCMOS33, confidence: documented, source: \"s/a.xdc:4\"}",
                        "{index: 1, pin: \"37\", iostandard: LVCMOS33, confidence: documented, source: \"s/a.xdc:5\"}");
    }

    @Test
    void citasCorrectas() {
        BoardLoader.Result r = check(valida());
        assertTrue(r.ok(), messages(r));
    }

    @Test
    void pinQueNoEstaEnLaLineaCitada() {
        BoardLoader.Result r = check(valida().replace("pin: \"37\"", "pin: \"38\""));
        assertFalse(r.ok());
        assertTrue(messages(r).contains("no contiene el pin 38"), messages(r));
    }

    @Test
    void elPinNoSeConfundeConUnaSubcadena() {
        // "3" está dentro de "35" y de "LVCMOS33", pero no es el token del pin
        BoardLoader.Result r = check(valida().replace("pin: \"35\"", "pin: \"3\""));
        assertTrue(messages(r).contains("no contiene el pin 3"), messages(r));
    }

    @Test
    void estandarQueNoEstaEnLaLineaCitada() {
        BoardLoader.Result r = check(valida().replace(
                "pin: \"11\", iostandard: LVCMOS33", "pin: \"11\", iostandard: LVCMOS18"));
        assertTrue(messages(r).contains("no contiene el estándar LVCMOS18"), messages(r));
    }

    @Test
    void frecuenciaQueNoCorrespondeAlPeriodo() {
        assertTrue(check(valida()).ok(), "83.333 ns ≈ 12 MHz");
        BoardLoader.Result r = check(valida().replace("value: 12000000", "value: 100000000"));
        assertTrue(messages(r).contains("no respalda 100000000 Hz"), messages(r));
    }

    @Test
    void archivoModificadoDesdeQueSeCito() {
        BoardLoader.Result r = check(valida().replace(SHA, "f".repeat(64)));
        assertTrue(messages(r).contains("SHA-256"), messages(r));
    }

    @Test
    void citaAUnArchivoNoDeclarado() {
        BoardLoader.Result r = check(valida().replace("source: \"s/a.xdc:5\"", "source: \"s/b.xdc:5\""));
        assertTrue(messages(r).contains("que no está en 'sources'"), messages(r));
    }

    @Test
    void lineaInexistente() {
        BoardLoader.Result r = check(valida().replace("source: \"s/a.xdc:5\"", "source: \"s/a.xdc:99\""));
        assertTrue(messages(r).contains("no tiene línea 99"), messages(r));
    }

    @Test
    void citaNoComprobableEsAviso() {
        BoardLoader.Result r = check(valida().replace("source: \"s/a.xdc:5\"", "source: \"Manual p. 12\""));
        assertTrue(r.ok(), "no es error, pero...");
        assertTrue(r.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.WARNING
                && p.message().contains("no se puede comprobar")), messages(r));
    }
}
