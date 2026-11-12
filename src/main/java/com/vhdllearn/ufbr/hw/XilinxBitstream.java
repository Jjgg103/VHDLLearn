package com.vhdllearn.ufbr.hw;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Cabecera de un {@code .bit} de Xilinx: nombre del diseño, part, fecha y hora.
 * Sirve para no cargar un bitstream en un chip para el que no se generó.
 *
 * <p>Formato (el mismo que escriben Vivado y xc7frames2bit): un preámbulo fijo de
 * 13 bytes ({@code 00 09}, 9 bytes, {@code 00 01}) y campos {@code a}..{@code d},
 * cada uno con una letra, una longitud de 2 bytes (big endian) y una cadena
 * terminada en {@code \0}; luego {@code e} y los datos de configuración.
 *
 * @param design nombre del diseño ({@code prueba.frames;Generator=xc7frames2bit})
 * @param part   part ({@code xc7z020clg400-1}; Vivado a veces escribe {@code 7z020clg400})
 */
public record XilinxBitstream(String design, String part, String date, String time) {

    /** Lee la cabecera; vacío si el archivo no es un {@code .bit} de Xilinx. */
    public static Optional<XilinxBitstream> read(Path file) {
        byte[] head = new byte[512];
        int n;
        try (InputStream in = Files.newInputStream(file)) {
            n = in.readNBytes(head, 0, head.length);
        } catch (IOException ex) {
            return Optional.empty();
        }
        return parse(head, n);
    }

    static Optional<XilinxBitstream> parse(byte[] b, int n) {
        if (n < 13 || b[0] != 0x00 || b[1] != 0x09 || b[11] != 0x00 || b[12] != 0x01) {
            return Optional.empty();
        }
        String[] fields = new String[4];
        int pos = 13;
        for (int i = 0; i < 4; i++) {
            if (pos + 3 > n || b[pos] != 'a' + i) {
                return Optional.empty();
            }
            int len = ((b[pos + 1] & 0xff) << 8) | (b[pos + 2] & 0xff);
            pos += 3;
            if (len < 1 || pos + len > n) {
                return Optional.empty();
            }
            fields[i] = new String(b, pos, len - 1, StandardCharsets.US_ASCII);   // sin el \0 final
            pos += len;
        }
        return Optional.of(new XilinxBitstream(fields[0], fields[1], fields[2], fields[3]));
    }
}
