package repro;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.evolveum.midpoint.client.api.SearchResult;
import com.evolveum.midpoint.client.api.Service;
import com.evolveum.midpoint.xml.ns._public.common.common_3.UserType;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * End-to-end repro through the public client API, with no midPoint server
 * needed.
 *
 * <p>{@link SlowBodyServer} returns a valid search result, but sends the body
 * {@value #BODY_DELAY_MS} ms after the headers. The client's
 * {@code JaxbXmlProvider} sees {@code available() == 0}, returns {@code null},
 * and {@code RestJaxbSearchService.getSearchResultList()} throws
 * {@code NullPointerException: ... because "resultList" is null}.
 *
 * <p>Expected: on client 4.8, {@link #searchWithPlainClient} fails. From
 * 4.8.13 (or earlier) on it passes, because {@code RestJaxbSearchService} now calls
 * {@code Response.hasEntity()} before {@code readEntity()}, and CXF implements
 * {@code hasEntity()} by reading one byte and pushing it back, so
 * {@code available()} is no longer 0. That hides the bug for searches only;
 * {@link SelfAgainstSlowServerTest} shows it on the latest versions.
 * {@link #searchWithBufferingWorkaround} always passes.
 */
class SearchAgainstSlowServerTest {

    static final long BODY_DELAY_MS = 200;
    static final int CALLS = 10;
    /** OID of the user in src/test/resources/search-response.xml. */
    static final String EXPECTED_OID = "00000000-0000-0000-0000-000000000123";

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
    void searchWithPlainClient() throws Exception {
        Service client = Clients.plain(server.url(), "administrator", "secret");
        assertAllSearchesSucceed(client, "plain RestJaxbServiceBuilder client");
    }

    @Test
    void searchWithBufferingWorkaround() throws Exception {
        Service client = Clients.buffered(server.url(), "administrator", "secret");
        assertAllSearchesSucceed(client, "client with BufferedResponseInterceptor");
    }

    // ---------------------------------------------------------------------

    private void assertAllSearchesSucceed(Service client, String label) {
        List<String> failures = new ArrayList<>();
        for (int i = 1; i <= CALLS; i++) {
            try {
                SearchResult<UserType> result = search(client);
                if (result.size() != 1 || !EXPECTED_OID.equals(result.get(0).getOid())) {
                    failures.add("call " + i + ": unexpected result " + result);
                }
            } catch (Exception e) {
                failures.add("call " + i + ": " + e);
            }
        }
        System.out.printf("%s: %d/%d searches OK (server saw %d requests)%n",
                label, CALLS - failures.size(), CALLS, server.requests.get());
        failures.forEach(f -> System.out.println("  " + f));

        assertEquals(List.of(), failures, label + ": " + failures.size() + " of " + CALLS
                + " searches failed even though the server returned a valid 200 every time");
    }

    private static SearchResult<UserType> search(Service client) throws Exception {
        ItemPathType name = new ItemPathType();
        name.setValue("name");
        return client.users().search()
                .queryFor(UserType.class)
                .item(name).eq("jdoe")
                .get();
    }
}
