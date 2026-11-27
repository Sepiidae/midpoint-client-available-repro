package repro;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.evolveum.midpoint.client.api.Service;
import com.evolveum.midpoint.xml.ns._public.common.common_3.UserType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * End-to-end repro through {@code Service.self()} ({@code GET /self}), with no
 * midPoint server needed. Fails on every client version checked, including
 * the latest release.
 *
 * <p>{@code RestJaxbService.self()} returns {@code response.readEntity(UserType.class)}
 * directly on {@code 200 OK}. {@link SlowBodyServer} sends a valid {@code user}
 * body {@value #BODY_DELAY_MS} ms after the headers, {@code JaxbXmlProvider}
 * sees {@code available() == 0}, and {@code self()} returns {@code null}.
 *
 * <p>Unlike search, this path has no {@code Response.hasEntity()} call before
 * {@code readEntity()}. In later 4.8.x (4.8.13 at the latest), {@code RestJaxbSearchService} calls
 * {@code hasEntity()} first; CXF implements it by reading one byte and
 * pushing it back, which hides the bug for searches only.
 *
 * <p>Expected on affected versions: {@link #selfWithPlainClient} fails,
 * {@link #selfWithBufferingWorkaround} passes.
 */
class SelfAgainstSlowServerTest {

    static final long BODY_DELAY_MS = 200;
    static final int CALLS = 10;
    /** OID of the user in src/test/resources/self-response.xml. */
    static final String EXPECTED_OID = "00000000-0000-0000-0000-000000000002";

    private SlowBodyServer server;

    @BeforeEach
    void start() throws Exception {
        server = new SlowBodyServer(BODY_DELAY_MS);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void selfWithPlainClient() throws Exception {
        Service client = Clients.plain(server.url(), "administrator", "secret");
        assertAllCallsSucceed(client, "plain RestJaxbServiceBuilder client");
    }

    @Test
    void selfWithBufferingWorkaround() throws Exception {
        Service client = Clients.buffered(server.url(), "administrator", "secret");
        assertAllCallsSucceed(client, "client with BufferedResponseInterceptor");
    }

    // ---------------------------------------------------------------------

    private void assertAllCallsSucceed(Service client, String label) {
        List<String> failures = new ArrayList<>();
        for (int i = 1; i <= CALLS; i++) {
            try {
                UserType self = client.self();
                if (self == null) {
                    failures.add("call " + i + ": self() returned null");
                } else if (!EXPECTED_OID.equals(self.getOid())) {
                    failures.add("call " + i + ": unexpected oid " + self.getOid());
                }
            } catch (Exception e) {
                failures.add("call " + i + ": " + e);
            }
        }
        System.out.printf("%s: %d/%d self() calls OK (server saw %d requests)%n",
                label, CALLS - failures.size(), CALLS, server.requests.get());
        failures.forEach(f -> System.out.println("  " + f));

        assertEquals(List.of(), failures, label + ": " + failures.size() + " of " + CALLS
                + " self() calls failed even though the server returned a valid 200 every time");
    }
}
