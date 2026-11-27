package repro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.evolveum.midpoint.xml.ns._public.common.api_types_3.ObjectListType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.apache.cxf.message.Message;
import org.apache.cxf.message.MessageImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import repro.JaxbXmlProviderAvailableTest.ZeroAvailableInputStream;

/**
 * PROOF OF FIX (workaround): with {@link BufferedResponseInterceptor}
 * registered, the unmodified client handles the same responses that fail in
 * the repro tests. This is the fix we run in production until the client is
 * patched upstream.
 *
 * <p>Runs in the default build against the stock client jar.
 */
@Tag("proof-of-fix")
@DisplayName("Proof of fix: BufferedResponseInterceptor workaround (stock client)")
class ProofOfFixWorkaroundTest {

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
    @DisplayName("interceptor turns an available()==0 stream into one the provider parses")
    void interceptorMakesProviderParseZeroAvailableStream() throws IOException {
        Message message = new MessageImpl();
        message.setContent(InputStream.class,
                new ZeroAvailableInputStream(new ByteArrayInputStream(JaxbXmlProviderAvailableTest.body())));

        new BufferedResponseInterceptor().handleMessage(message);
        ObjectListType list = JaxbXmlProviderAvailableTest.read(message.getContent(InputStream.class));

        assertNotNull(list, "provider returned null even after the interceptor buffered the body");
        assertEquals(1, list.getObject().size());
    }

    @Test
    @DisplayName("interceptor keeps a genuinely empty body empty")
    void interceptorKeepsEmptyBodyEmpty() throws IOException {
        Message message = new MessageImpl();
        message.setContent(InputStream.class, new ZeroAvailableInputStream(new ByteArrayInputStream(new byte[0])));

        new BufferedResponseInterceptor().handleMessage(message);

        assertNull(JaxbXmlProviderAvailableTest.read(message.getContent(InputStream.class)));
    }

    @Test
    @DisplayName("Service.self() succeeds with the interceptor")
    void selfWithWorkaround() throws Exception {
        SlowServerCalls.assertSelfSucceeds(
                Clients.buffered(server.url(), "administrator", "secret"), server,
                "PROOF OF FIX, BufferedResponseInterceptor");
    }

    @Test
    @DisplayName("search succeeds with the interceptor")
    void searchWithWorkaround() throws Exception {
        SlowServerCalls.assertSearchSucceeds(
                Clients.buffered(server.url(), "administrator", "secret"), server,
                "PROOF OF FIX, BufferedResponseInterceptor");
    }
}
