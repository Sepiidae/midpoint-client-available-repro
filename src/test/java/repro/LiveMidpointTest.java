package repro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.evolveum.midpoint.client.api.SearchResult;
import com.evolveum.midpoint.client.api.Service;
import com.evolveum.midpoint.xml.ns._public.common.common_3.UserType;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Optional: the same searches against a real midPoint server. Read-only.
 *
 * <p>Skipped unless {@code mp.url} is set:
 *
 * <pre>
 * mvn test -Dtest=LiveMidpointTest \
 *     -Dmp.url=https://midpoint.example.org/midpoint/ws/rest \
 *     -Dmp.username=administrator -Dmp.password=... \
 *     -Dmp.path=name -Dmp.value=someuser
 * </pre>
 *
 * <p>Use a server reached over the network, not localhost: the bug depends on
 * the body arriving after the headers.
 *
 * <p>Properties: {@code mp.path} (item path, default {@code name}),
 * {@code mp.value} (value that matches exactly one user), {@code mp.calls}
 * (default 25), {@code mp.threads} (default 8).
 */
@Tag("live")
class LiveMidpointTest {

    private String url;
    private String username;
    private String password;
    private String path;
    private String value;
    private int calls;
    private int threads;

    @BeforeEach
    void config() {
        url = prop("mp.url", "");
        assumeTrue(!url.isBlank(), "Live test; set -Dmp.url=... to run");
        username = prop("mp.username", "administrator");
        password = prop("mp.password", "");
        path = prop("mp.path", "name");
        value = prop("mp.value", "administrator");
        calls = Integer.parseInt(prop("mp.calls", "25"));
        threads = Integer.parseInt(prop("mp.threads", "8"));
    }

    /** Bug 1. Fails intermittently on affected versions; no concurrency involved. */
    @Test
    void serialSearchesPlainClient() throws Exception {
        Tally t = new Tally();
        Service client = Clients.plain(url, username, password);
        for (int i = 0; i < calls; i++) {
            t.record(() -> search(client));
        }
        t.assertNoFailures("serial, plain client");
    }

    /** Bug 1 workaround. Should pass. */
    @Test
    void serialSearchesBufferedClient() throws Exception {
        Tally t = new Tally();
        Service client = Clients.buffered(url, username, password);
        for (int i = 0; i < calls; i++) {
            t.record(() -> search(client));
        }
        t.assertNoFailures("serial, buffered client");
    }

    /**
     * Separate issue: one {@code RestJaxbService} shared by several threads.
     * The client wraps one CXF {@code WebClient}, which is not thread-safe, so
     * this can fail even with the buffering workaround.
     */
    @Test
    void concurrentSearchesSharedBufferedClient() throws Exception {
        Service shared = Clients.buffered(url, username, password);
        runConcurrently(() -> shared).assertNoFailures("concurrent, one shared buffered client");
    }

    /** Control for the test above: one client per thread. Should pass. */
    @Test
    void concurrentSearchesBufferedClientPerThread() throws Exception {
        runConcurrently(() -> Clients.buffered(url, username, password))
                .assertNoFailures("concurrent, buffered client per thread");
    }

    // ---------------------------------------------------------------------

    private interface ClientFactory {
        Service get() throws IOException;
    }

    private interface Search {
        SearchResult<UserType> run() throws Exception;
    }

    private SearchResult<UserType> search(Service client) throws Exception {
        ItemPathType item = new ItemPathType();
        item.setValue(path);
        return client.users().search()
                .queryFor(UserType.class)
                .item(item).eq(value)
                .get();
    }

    private Tally runConcurrently(ClientFactory factory) throws Exception {
        Tally t = new Tally();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    Service client = factory.get();
                    go.await(); // start all threads together
                    for (int c = 0; c < calls; c++) {
                        t.record(() -> search(client));
                    }
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.MINUTES);
            }
        } finally {
            pool.shutdownNow();
        }
        return t;
    }

    private static String prop(String name, String dflt) {
        String v = System.getProperty(name);
        // Surefire passes unset ${...} placeholders through literally.
        return v == null || v.isBlank() || v.startsWith("${") ? dflt : v;
    }

    /** Thread-safe count of outcomes. */
    private static final class Tally {
        private final Map<String, Integer> counts = new TreeMap<>();
        private int ok;
        private int failed;

        void record(Search search) {
            String outcome;
            try {
                int n = search.run().size();
                outcome = n == 1 ? "OK" : "expected 1 result, got " + n;
            } catch (Exception e) {
                outcome = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            synchronized (this) {
                counts.merge(outcome, 1, Integer::sum);
                if ("OK".equals(outcome)) {
                    ok++;
                } else {
                    failed++;
                }
            }
        }

        synchronized void assertNoFailures(String label) {
            System.out.printf("%s: ok=%d failed=%d%n", label, ok, failed);
            counts.forEach((k, v) -> System.out.printf("  %4d  %s%n", v, k));
            assertEquals(0, failed, label + ": " + counts);
        }
    }
}
