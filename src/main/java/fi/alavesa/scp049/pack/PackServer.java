package fi.alavesa.scp049.pack;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal HTTP host for generated/pack.zip (JDK built-in server). Serves /pack.zip (any query string, the client's
 * cache is keyed by the SHA-1 anyway); everything else is 404. Runs on two daemon threads, never on the main thread.
 */
public final class PackServer {

    private final HttpServer server;
    private final ExecutorService pool;
    private volatile byte[] zip = new byte[0];

    public PackServer(String bind, int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(bind, port), 16);
        pool = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "SCP049-pack-http");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(pool);
        server.createContext("/", this::handle);
        server.start();
    }

    /** From now on, this is what /pack.zip answers. */
    public void serve(byte[] zip) { this.zip = zip; }

    public void stop() {
        server.stop(0);
        pool.shutdownNow();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            boolean get = ex.getRequestMethod().equals("GET"), head = ex.getRequestMethod().equals("HEAD");
            if ((!get && !head) || !ex.getRequestURI().getPath().equals("/pack.zip")) {
                ex.sendResponseHeaders(404, -1);
                return;
            }
            byte[] body = zip;
            ex.getResponseHeaders().set("Content-Type", "application/zip");
            ex.sendResponseHeaders(200, head ? -1 : body.length);
            if (get) {
                try (OutputStream out = ex.getResponseBody()) { out.write(body); }
            }
        }
    }
}
