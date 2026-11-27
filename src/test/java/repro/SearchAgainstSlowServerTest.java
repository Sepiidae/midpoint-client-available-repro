package repro;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * REPRO: end-to-end through a search, with no midPoint server needed.
 *
 * <p>{@link SlowBodyServer} returns a valid search result, but sends the body
 * {@value SlowServerCalls#BODY_DELAY_MS} ms after the headers. The client's
 * {@code JaxbXmlProvider} sees {@code available() == 0}, returns {@code null},
 * and {@code RestJaxbSearchService.getSearchResultList()} throws
 * {@code NullPointerException: ... because "resultList" is null}.
 *
 * <p>Expected: fails on client 4.8. From 4.8.13 (or earlier) it passes,
 * because {@code RestJaxbSearchService} now calls {@code Response.hasEntity()}
 * before {@code readEntity()}, and CXF implements {@code hasEntity()} by
 * reading one byte and pushing it back, so {@code available()} is no longer 0.
 * That hides the bug for searches only; {@link SelfAgainstSlowServerTest}
 * shows it on the latest versions.
 */
@Tag("repro")
class SearchAgainstSlowServerTest {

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
    void searchWithPlainClient() throws Exception {
        SlowServerCalls.assertSearchSucceeds(
                Clients.plain(server.url(), "administrator", "secret"), server,
                "plain RestJaxbServiceBuilder client");
    }
}
