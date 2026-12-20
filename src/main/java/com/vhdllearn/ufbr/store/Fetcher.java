package com.vhdllearn.ufbr.store;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

/**
 * Descarga de recursos por HTTPS. Es la única puerta de UFBR a internet, y
 * usa el cliente HTTP de Java (sin bibliotecas añadidas).
 *
 * <p>No envía datos del usuario: solo pide archivos públicos, con un
 * {@code User-Agent} genérico.
 */
@FunctionalInterface
public interface Fetcher {

    /**
     * @param accept valor de la cabecera {@code Accept}, o {@code null}
     * @throws IOException con un mensaje en castellano si no hay conexión o el servidor falla
     */
    byte[] get(URI uri, String accept) throws IOException;

    /** El cliente real. */
    static Fetcher http() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        Fetcher once = (uri, accept) -> {
            HttpRequest.Builder b = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(120))
                    .header("User-Agent", "ufbr");
            if (accept != null) {
                b.header("Accept", accept);
            }
            try {
                HttpResponse<byte[]> r = client.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() != 200) {
                    throw new IOException(uri.getHost() + " respondió " + r.statusCode() + " a " + uri);
                }
                return r.body();
            } catch (UnknownHostException | ConnectException | HttpConnectTimeoutException ex) {
                throw new IOException("sin conexión a internet (no se pudo contactar con " + uri.getHost() + ")", ex);
            } catch (HttpTimeoutException ex) {
                throw new IOException(uri.getHost() + " tardó demasiado en responder", ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException("descarga interrumpida", ex);
            } catch (IOException ex) {
                if (ex.getMessage() != null && ex.getMessage().contains("respondió")) {
                    throw ex;
                }
                throw new IOException("no se pudo descargar " + uri + ": " + ex.getMessage(), ex);
            }
        };
        // un corte momentáneo no debe obligar a repetir a mano: un reintento a los 2 s
        return (uri, accept) -> {
            try {
                return once.get(uri, accept);
            } catch (IOException first) {
                if (first.getMessage() != null && first.getMessage().contains("respondió 4")) {
                    throw first;           // 404 y similares no se arreglan reintentando
                }
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw first;
                }
                return once.get(uri, accept);
            }
        };
    }

    /** Un cliente que nunca conecta: para {@code --offline} y las pruebas. */
    static Fetcher offline() {
        return (uri, accept) -> {
            throw new IOException("modo sin conexión: no se descarga " + uri);
        };
    }
}
