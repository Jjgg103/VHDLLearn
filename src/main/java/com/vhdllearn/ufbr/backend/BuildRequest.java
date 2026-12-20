package com.vhdllearn.ufbr.backend;

import com.vhdllearn.ufbr.hdl.TopLevel;
import com.vhdllearn.ufbr.mapping.Mapping;
import com.vhdllearn.ufbr.model.Board;
import java.nio.file.Path;

/**
 * Lo que un backend necesita para planificar una compilación.
 *
 * @param board           tarjeta destino, ya validada
 * @param top             entidad superior del diseño
 * @param mapping         pines de cada bit, sin errores
 * @param source          archivo VHDL con la entidad superior
 * @param sourceText      su contenido, tal como se analizó
 * @param outDir          directorio de compilación (puede no existir todavía)
 * @param allowUnverified si se aceptan datos de la tarjeta no confiables
 */
public record BuildRequest(Board board, TopLevel top, Mapping mapping, Path source, String sourceText,
                           Path outDir, boolean allowUnverified) {
}
