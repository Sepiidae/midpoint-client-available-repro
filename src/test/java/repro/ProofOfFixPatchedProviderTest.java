package repro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.evolveum.midpoint.client.impl.restjaxb.JaxbXmlProvider;
import com.evolveum.midpoint.xml.ns._public.common.api_types_3.ObjectListType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import repro.JaxbXmlProviderAvailableTest.ZeroAvailableInputStream;

/**
 * PROOF OF FIX (upstream patch): the same calls that fail in the repro tests
 * succeed once {@code fix/JaxbXmlProvider.patch} is applied to the client,
 * with no workaround and no other change.
 *
 * <p>Runs only with {@code mvn test -Pfixed-provider}, which compiles the
 * patched {@code JaxbXmlProvider} from {@code src/fix/java} ahead of the
 * client jar. Without the profile these tests are skipped.
 *
 * <p>Under the profile the repro tests ({@link JaxbXmlProviderAvailableTest},
 * {@link SelfAgainstSlowServerTest}, {@link SearchAgainstSlowServerTest}) pass
 * too, unchanged.
 */
@Tag("proof-of-fix")
@DisplayName("Proof of fix: patched JaxbXmlProvider (fix/JaxbXmlProvider.patch)")
class ProofOfFixPatchedProviderTest {

    private SlowBodyServer server;

    @BeforeAll
    static void requirePatchedProvider() {
        URL location = JaxbXmlProvider.class.getProtectionDomain().getCodeSource().getLocation();
        System.out.println("JaxbXmlProvider loaded from " + location);
        assumeTrue(!location.getPath().endsWith(".jar"),
                "JaxbXmlProvider is the unpatched class from the client jar; "
                        + "run with -Pfixed-provider to test the patch");
    }

    @BeforeEach
    void start() throws Exception {
        server = new SlowBodyServer(SlowServerCalls.BODY_DELAY_MS);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    @DisplayName("readFrom() parses a valid body when available() is 0")
    void providerParsesBodyWhenAvailableIsZero() throws IOException {
        ObjectListType list = JaxbXmlProviderAvailableTest.read(
                new ZeroAvailableInputStream(new ByteArrayInputStream(JaxbXmlProviderAvailableTest.body())));

        assertNotNull(list, "patched readFrom() returned null for a valid body");
        assertEquals(1, list.getObject().size());
    }

    @Test
    @DisplayName("readFrom() still returns null for a genuinely empty body")
    void providerStillReturnsNullForEmptyBody() throws IOException {
        assertNull(JaxbXmlProviderAvailableTest.read(new ByteArrayInputStream(new byte[0])));
        assertNull(JaxbXmlProviderAvailableTest.read(
                new ZeroAvailableInputStream(new ByteArrayInputStream(new byte[0]))));
    }

    @Test
    @DisplayName("Service.self() succeeds with a plain client")
    void selfWithPlainClient() throws Exception {
        SlowServerCalls.assertSelfSucceeds(
                Clients.plain(server.url(), "administrator", "secret"), server,
                "PROOF OF FIX, patched provider, plain client");
    }

    @Test
    @DisplayName("search succeeds with a plain client")
    void searchWithPlainClient() throws Exception {
        SlowServerCalls.assertSearchSucceeds(
                Clients.plain(server.url(), "administrator", "secret"), server,
                "PROOF OF FIX, patched provider, plain client");
    }
}
