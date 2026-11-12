package com.vhdllearn.ui;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * {@link OutputStream} que entrega el texto escrito en trozos de líneas completas
 * (o en lo que haya al hacer {@code flush}), decodificado como UTF-8. Sirve para
 * mostrar en una ventana la salida del CLI de UFBR mientras se ejecuta: el
 * consumidor recibe {@code "[1/4] Síntesis... "} al hacer {@code flush} y
 * {@code "✔ 2,3 s\n"} al acabar la línea.
 */
final class LineSink extends OutputStream {

    private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
    private final Consumer<String> sink;

    LineSink(Consumer<String> sink) {
        this.sink = sink;
    }

    @Override
    public synchronized void write(int b) {
        buf.write(b);
        if (b == '\n') {
            emit();
        }
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) {
        for (int i = 0; i < len; i++) {
            write(b[off + i]);
        }
    }

    @Override
    public synchronized void flush() {
        emit();
    }

    @Override
    public void close() {
        flush();
    }

    private void emit() {
        if (buf.size() == 0) {
            return;
        }
        // Una secuencia UTF-8 a medias se queda en el búfer hasta el siguiente trozo.
        byte[] all = buf.toByteArray();
        int end = completeUtf8(all);
        sink.accept(new String(all, 0, end, StandardCharsets.UTF_8));
        buf.reset();
        buf.write(all, end, all.length - end);
    }

    /** Longitud del prefijo que no corta ningún carácter UTF-8 por la mitad. */
    static int completeUtf8(byte[] b) {
        int n = b.length;
        for (int back = 1; back <= 3 && back <= n; back++) {
            int c = b[n - back] & 0xff;
            if ((c & 0xC0) == 0x80) {
                continue;                       // byte de continuación: seguir mirando atrás
            }
            int need = c >= 0xF0 ? 4 : c >= 0xE0 ? 3 : c >= 0xC0 ? 2 : 1;
            return need > back ? n - back : n;
        }
        return n;
    }
}
