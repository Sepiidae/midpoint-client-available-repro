package repro;

import com.evolveum.midpoint.client.impl.restjaxb.AuthenticationType;
import com.evolveum.midpoint.client.impl.restjaxb.RestJaxbClientAccess;
import com.evolveum.midpoint.client.impl.restjaxb.RestJaxbService;
import com.evolveum.midpoint.client.impl.restjaxb.RestJaxbServiceBuilder;
import java.io.IOException;
import org.apache.cxf.jaxrs.client.ClientConfiguration;

/** Builds midPoint REST clients, with or without the buffering workaround. */
public final class Clients {

    private Clients() {
    }

    /** A client exactly as {@link RestJaxbServiceBuilder} creates it. */
    public static RestJaxbService plain(String url, String username, String password) throws IOException {
        return new RestJaxbServiceBuilder()
                .authentication(AuthenticationType.BASIC)
                .username(username)
                .password(password)
                .url(url)
                .build();
    }

    /** The same client with {@link BufferedResponseInterceptor} registered. */
    public static RestJaxbService buffered(String url, String username, String password) throws IOException {
        RestJaxbService service = plain(url, username, password);
        ClientConfiguration cxf = RestJaxbClientAccess.clientConfiguration(service);
        cxf.getInInterceptors().add(new BufferedResponseInterceptor());
        cxf.getInFaultInterceptors().add(new BufferedResponseInterceptor());
        return service;
    }
}
