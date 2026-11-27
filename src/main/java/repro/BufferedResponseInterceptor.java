package repro;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.apache.cxf.interceptor.Fault;
import org.apache.cxf.message.Message;
import org.apache.cxf.phase.AbstractPhaseInterceptor;
import org.apache.cxf.phase.Phase;

/**
 * Workaround: reads the whole HTTP response body into memory before
 * midPoint's {@code JaxbXmlProvider} sees it.
 *
 * <p>{@code JaxbXmlProvider.readFrom()} returns {@code null} when
 * {@code InputStream.available() == 0}. On a network stream that is often true
 * just because the first bytes have not arrived yet, so a complete, valid
 * response is discarded. {@link ByteArrayInputStream#available()} returns the
 * real length, so after buffering the provider always parses the body.
 */
public class BufferedResponseInterceptor extends AbstractPhaseInterceptor<Message> {

    public BufferedResponseInterceptor() {
        super(Phase.RECEIVE);
    }

    @Override
    public void handleMessage(Message message) throws Fault {
        InputStream in = message.getContent(InputStream.class);
        if (in == null || in instanceof ByteArrayInputStream) {
            return;
        }
        try (in) {
            message.setContent(InputStream.class, new ByteArrayInputStream(in.readAllBytes()));
        } catch (IOException e) {
            throw new Fault(e);
        }
    }
}
