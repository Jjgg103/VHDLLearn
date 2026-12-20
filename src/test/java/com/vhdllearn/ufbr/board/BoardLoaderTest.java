package com.vhdllearn.ufbr.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vhdllearn.ufbr.model.Board;
import com.vhdllearn.ufbr.model.Confidence;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Esquema formal y reglas semánticas, sobre tarjetas mínimas escritas a mano. */
class BoardLoaderTest {

    /** Tarjeta mínima válida; los tests la estropean con {@code replace}. */
    static final String MINIMA = """
            schema_version: 1
            id: mini
            board:
              name: {value: Mini, confidence: documented, source: "s/a.xdc:1"}
              manufacturer: {confidence: unknown}
              revision: {confidence: unknown}
            fpga:
              vendor: {value: lattice, confidence: documented, source: "s/a.xdc:1"}
              family: {value: ice40, confidence: inferred, source: "por el part"}
              device: {confidence: unknown}
              package: {confidence: unknown}
              speed_grade: {confidence: unknown}
              part: {value: ice40up5k-sg48, confidence: documented, source: "s/a.xdc:1"}
            clocks:
              - id: clk
                frequency_hz: {value: 12000000, confidence: documented, source: "s/a.xdc:2"}
                pin: {pin: "35", iostandard: LVCMOS33, confidence: documented, source: "s/a.xdc:2"}
            resources:
              - id: led
                kind: led
                direction: {value: output, confidence: documented, source: "s/a.xdc:3"}
                active_level: {value: low, confidence: documented, source: "s/a.xdc:3"}
                pull: {confidence: unknown}
                pins:
                  - {index: 0, pin: "11", iostandard: LVCMOS33, confidence: documented, source: "s/a.xdc:3"}
                  - {index: 1, pin: "37", iostandard: LVCMOS33, confidence: documented, source: "s/a.xdc:4"}
            sources:
              - {file: s/a.xdc, url: "https://example.org/a.xdc", sha256: "%s"}
            """.formatted("0".repeat(64));

    private static BoardLoader.Result load(String yaml) {
        return BoardLoader.parse(yaml, "t.yaml", null);
    }

    private static String messages(BoardLoader.Result r) {
        return String.join("\n", r.problems().stream().map(Problem::toString).toList());
    }

    @Test
    void tarjetaMinimaValida() {
        BoardLoader.Result r = load(MINIMA);
        assertTrue(r.ok(), messages(r));
        Board b = r.board().orElseThrow();
        assertEquals("mini", b.id());
        assertEquals(12_000_000L, b.clock("clk").orElseThrow().frequencyHz().value());
        assertEquals(Confidence.INFERRED, b.fpga().family().confidence());
        assertTrue(b.resource("led").orElseThrow().isVector());
    }

    @Test
    void yamlMalFormadoDaLinea() {
        BoardLoader.Result r = load("schema_version: 1\nid: [sin cerrar\n");
        assertFalse(r.ok());
        assertTrue(r.problems().getFirst().location().startsWith("t.yaml:"), messages(r));
        assertTrue(r.problems().getFirst().message().startsWith("YAML no válido"));
    }

    @Test
    void datoDocumentadoSinFuenteEsError() {
        BoardLoader.Result r = load(MINIMA.replace(
                "part: {value: ice40up5k-sg48, confidence: documented, source: \"s/a.xdc:1\"}",
                "part: {value: ice40up5k-sg48, confidence: documented}"));
        assertFalse(r.ok());
        assertTrue(messages(r).contains("source"), messages(r));
        assertTrue(messages(r).contains("t.yaml:13"), "señala la línea del part: " + messages(r));
    }

    @Test
    void datoDesconocidoNoPuedeTenerValor() {
        BoardLoader.Result r = load(MINIMA.replace("device: {confidence: unknown}",
                "device: {value: up5k, confidence: unknown}"));
        assertFalse(r.ok(), "unknown con valor es contradictorio");
    }

    @Test
    void pinDocumentadoSinEstandarEsError() {
        BoardLoader.Result r = load(MINIMA.replace(
                "{index: 1, pin: \"37\", iostandard: LVCMOS33, confidence: documented",
                "{index: 1, pin: \"37\", confidence: documented"));
        assertFalse(r.ok());
        assertTrue(messages(r).contains("iostandard"), messages(r));
    }

    @Test
    void pinDesconocidoSinDatosEsValido() {
        BoardLoader.Result r = load(MINIMA.replace(
                "{index: 1, pin: \"37\", iostandard: LVCMOS33, confidence: documented, source: \"s/a.xdc:4\"}",
                "{index: 1, confidence: unknown, source: \"s/a.xdc:4\"}"));
        assertTrue(r.ok(), messages(r));
    }

    @Test
    void confianzaInventadaYCamposExtraSonErrores() {
        assertFalse(load(MINIMA.replace("confidence: inferred", "confidence: seguro")).ok());
        assertFalse(load(MINIMA.replace("kind: led", "kind: led\n    vivado_loc: X")).ok());
        assertFalse(load(MINIMA.replace("kind: led", "kind: lamp")).ok());
        assertFalse(load(MINIMA.replace("id: mini", "id: Mini")).ok(), "ids en minúsculas");
    }

    @Test
    void frecuenciaNoPositivaEsError() {
        assertFalse(load(MINIMA.replace("value: 12000000", "value: 0")).ok());
    }

    // ------------------------------------------------------------- reglas semánticas

    @Test
    void indicesDeVectorIncompletos() {
        BoardLoader.Result r = load(MINIMA.replace("{index: 1, pin: \"37\"", "{index: 2, pin: \"37\""));
        assertFalse(r.ok());
        assertTrue(messages(r).contains("falta el 1"), messages(r));
    }

    @Test
    void indicesQueEmpiezanEnUnoSonValidos() {
        // así numera Digilent los Pmod de la Arty Z7 (ja_p[1..4])
        BoardLoader.Result r = load(MINIMA.replace("{index: 1, pin: \"37\"", "{index: 2, pin: \"37\"")
                .replace("{index: 0, ", "{index: 1, "));
        assertTrue(r.ok(), messages(r));
    }

    @Test
    void idRepetidoEntreRelojYRecurso() {
        BoardLoader.Result r = load(MINIMA.replace("  - id: led\n", "  - id: clk\n"));
        assertFalse(r.ok());
        assertTrue(messages(r).contains("identificador repetido: 'clk'"), messages(r));
    }

    @Test
    void mismoPinConEstandaresDistintosEsContradiccion() {
        BoardLoader.Result r = load(MINIMA.replace(
                "{index: 1, pin: \"37\", iostandard: LVCMOS33",
                "{index: 1, pin: \"35\", iostandard: LVCMOS18"));
        assertFalse(r.ok());
        assertTrue(messages(r).contains("estándares distintos"), messages(r));
    }

    @Test
    void pinCompartidoSinContradiccionEsSoloUnaNota() {
        BoardLoader.Result r = load(MINIMA.replace("{index: 1, pin: \"37\"", "{index: 1, pin: \"35\""));
        assertTrue(r.ok(), messages(r));
        assertTrue(r.problems().stream().anyMatch(p -> p.severity() == Problem.Severity.NOTE
                && p.message().contains("compartido")));
    }

    @Test
    void variosPinesSinIndiceNiSenal() {
        BoardLoader.Result r = load(MINIMA.replace("{index: 0, ", "{").replace("{index: 1, ", "{"));
        assertFalse(r.ok());
        assertTrue(messages(r).contains("necesita 'index' o 'signal'"), messages(r));
    }

    @Test
    void indiceYSenalALaVezEsError() {
        assertFalse(load(MINIMA.replace("{index: 0, ", "{index: 0, signal: r, ")).ok());
    }

    @Test
    void sinComprobarCitasNoHaceFaltaElArchivo() {
        // con files = null no se leen las fuentes (el sha256 falso de MINIMA no importa)
        assertEquals(List.of(), load(MINIMA).errors());
        BoardLoader.Result r = BoardLoader.parse(MINIMA, "t.yaml", f -> Optional.empty());
        assertTrue(messages(r).contains("fuente declarada pero no encontrada"), messages(r));
    }
}
