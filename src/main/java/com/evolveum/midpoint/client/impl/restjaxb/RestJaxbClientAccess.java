package com.evolveum.midpoint.client.impl.restjaxb;

import org.apache.cxf.jaxrs.client.ClientConfiguration;

/**
 * Not part of the midPoint library.
 *
 * <p>Lives in midPoint's package only to reach the package-private
 * {@link RestJaxbService#getClientConfiguration()}, so CXF interceptors such as
 * {@code repro.BufferedResponseInterceptor} can be registered. If a client
 * version removes or renames that method, this class stops compiling.
 */
public final class RestJaxbClientAccess {

    private RestJaxbClientAccess() {
    }

    public static ClientConfiguration clientConfiguration(RestJaxbService service) {
        return service.getClientConfiguration();
    }
}
