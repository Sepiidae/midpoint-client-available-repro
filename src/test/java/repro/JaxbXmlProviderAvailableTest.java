package repro;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.evolveum.midpoint.client.impl.restjaxb.JaxbXmlProvider;
import com.evolveum.midpoint.client.impl.restjaxb.RestJaxbService;
import com.evolveum.midpoint.xml.ns._public.common.api_types_3.ObjectListType;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedHashMap;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * REPRO: calls {@code JaxbXmlProvider.readFrom()} directly with a complete, valid
 * {@code objectList} body.
 *
 * <p>The only difference between the two tests is what the stream's
 * {@code available()} returns. {@code available()} is allowed to return 0 for
 * a stream that still has data (it only reports what can be read without
 * blocking), and network streams routinely do. A correct provider must parse
 * both.
 *
 * <p>Expected on affected versions: {@link #parsesBodyWhenAvailableIsNonZero}
 * passes, {@link #parsesBodyWhenAvailableIsZero} fails because
 * {@code readFrom()} returns {@code null}.
 */
@Tag("repro")
class JaxbXmlProviderAvailableTest {

    @Test
    void parsesBodyWhenAvailableIsNonZero() throws IOException {
        ObjectListType list = read(new ByteArrayInputStream(body()));

        assertNotNull(list, "readFrom() returned null for a buffered, valid body");
        assertEquals(1, list.getObject().size());
    }

    @Test
    void parsesBodyWhenAvailableIsZero() throws IOException {
        // Same bytes; available() returns 0, like a socket stream before the
        // first packet arrives.
        ObjectListType list = read(new ZeroAvailableInputStream(new ByteArrayInputStream(body())));

        assertNotNull(list, "BUG: readFrom() returned null for a valid body because "
                + "InputStream.available() was 0. available() does not mean 'empty'.");
        assertEquals(1, list.getObject().size());
    }

    // ---------------------------------------------------------------------

    @SuppressWarnings({"unchecked", "rawtypes"})
    static ObjectListType read(InputStream in) throws IOException {
        // Building a client doesn't contact the server; we only want its JAXBContext.
        RestJaxbService service = Clients.plain("http://127.0.0.1:9/ws/rest", "unused", "unused");
        JaxbXmlProvider provider = new JaxbXmlProvider(service.getJaxbContext());
        return (ObjectListType) provider.readFrom(
                (Class) ObjectListType.class,
                ObjectListType.class,
                new Annotation[0],
                MediaType.APPLICATION_XML_TYPE,
                new MultivaluedHashMap<>(),
                in);
    }

    static byte[] body() throws IOException {
        try (InputStream in = JaxbXmlProviderAvailableTest.class.getResourceAsStream("/search-response.xml")) {
            return in.readAllBytes();
        }
    }

    /** A stream that has data but reports nothing available without blocking. */
    static final class ZeroAvailableInputStream extends FilterInputStream {

        ZeroAvailableInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int available() {
            return 0;
        }
    }
}
