package repro;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Minimal stand-in for the midPoint REST API on localhost.
 *
 * <p>Every request gets {@code 200 OK} with a valid body: a {@code user} for
 * {@code GET .../self}, otherwise an {@code objectList} (search result).
 * The server sends the status line and headers, waits {@code bodyDelayMs},
 * then sends the body, chunked with no {@code Content-Length}. That is what a
 * real server does whenever the first bytes of the body arrive a little after
 * the headers (network latency, a proxy, a slow query), and it makes the
 * client see {@code available() == 0} when it starts reading.
 */
final class SlowBodyServer implements AutoCloseable {

    private final HttpServer server;
    private final byte[] searchBody;
    private final byte[] selfBody;
    private final long bodyDelayMs;
    final AtomicInteger requests = new AtomicInteger();

    SlowBodyServer(long bodyDelayMs) throws IOException {
        this.bodyDelayMs = bodyDelayMs;
        this.searchBody = resource("/search-response.xml");
        this.selfBody = resource("/self-response.xml");
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
    }

    /** Base URL to pass to {@code RestJaxbServiceBuilder.url(...)}. */
    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/ws/rest";
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/xml");
            exchange.sendResponseHeaders(200, 0); // 0 = chunked, no Content-Length
            OutputStream out = exchange.getResponseBody();
            out.flush();
            sleep(bodyDelayMs);
            out.write(exchange.getRequestURI().getPath().endsWith("/self") ? selfBody : searchBody);
        }
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = SlowBodyServer.class.getResourceAsStream(name)) {
            return in.readAllBytes();
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
