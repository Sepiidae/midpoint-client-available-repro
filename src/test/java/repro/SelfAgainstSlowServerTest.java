package repro;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * REPRO: end-to-end through {@code Service.self()} ({@code GET /self}), with no
 * midPoint server needed. Fails on every client version checked, including
 * the latest release.
 *
 * <p>{@code RestJaxbService.self()} returns {@code response.readEntity(UserType.class)}
 * directly on {@code 200 OK}. {@link SlowBodyServer} sends a valid {@code user}
 * body {@value SlowServerCalls#BODY_DELAY_MS} ms after the headers,
 * {@code JaxbXmlProvider} sees {@code available() == 0}, and {@code self()}
 * returns {@code null}.
 *
 * <p>Unlike search, this path has no {@code Response.hasEntity()} call before
 * {@code readEntity()}. In later 4.8.x (4.8.13 at the latest),
 * {@code RestJaxbSearchService} calls {@code hasEntity()} first; CXF
 * implements it by reading one byte and pushing it back, which hides the bug
 * for searches only.
 *
 * <p>See {@link ProofOfFixPatchedProviderTest} and
 * {@link ProofOfFixWorkaroundTest} for the same call succeeding with each fix.
 */
@Tag("repro")
class SelfAgainstSlowServerTest {

    private SlowBodyServer server;

    @BeforeEach
    void start() throws Exception {
        server = new SlowBodyServer(SlowServerCalls.BODY_DELAY_MS);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void selfWithPlainClient() throws Exception {
        SlowServerCalls.assertSelfSucceeds(
                Clients.plain(server.url(), "administrator", "secret"), server,
                "plain RestJaxbServiceBuilder client");
    }
}
