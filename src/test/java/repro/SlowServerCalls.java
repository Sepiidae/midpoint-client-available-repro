package repro;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.evolveum.midpoint.client.api.SearchResult;
import com.evolveum.midpoint.client.api.Service;
import com.evolveum.midpoint.xml.ns._public.common.common_3.UserType;
import com.evolveum.prism.xml.ns._public.types_3.ItemPathType;
import java.util.ArrayList;
import java.util.List;

/**
 * The calls the repro and proof-of-fix tests make against {@link SlowBodyServer}.
 * Each runs {@value #CALLS} times and fails with every bad call listed.
 */
final class SlowServerCalls {

    /** Delay between response headers and body. */
    static final long BODY_DELAY_MS = 200;
    static final int CALLS = 10;
    /** OID of the user in src/test/resources/self-response.xml. */
    static final String SELF_OID = "00000000-0000-0000-0000-000000000002";
    /** OID of the user in src/test/resources/search-response.xml. */
    static final String SEARCH_OID = "00000000-0000-0000-0000-000000000123";

    private SlowServerCalls() {
    }

    /** {@code Service.self()}: {@code GET /self}, returns {@code readEntity(UserType.class)}. */
    static void assertSelfSucceeds(Service client, SlowBodyServer server, String label) {
        List<String> failures = new ArrayList<>();
        for (int i = 1; i <= CALLS; i++) {
            try {
                UserType self = client.self();
                if (self == null) {
                    failures.add("call " + i + ": self() returned null");
                } else if (!SELF_OID.equals(self.getOid())) {
                    failures.add("call " + i + ": unexpected oid " + self.getOid());
                }
            } catch (Exception e) {
                failures.add("call " + i + ": " + e);
            }
        }
        report(label, "self() calls", failures, server);
    }

    /** {@code users().search()...get()}: an equality search on {@code name}. */
    static void assertSearchSucceeds(Service client, SlowBodyServer server, String label) {
        List<String> failures = new ArrayList<>();
        for (int i = 1; i <= CALLS; i++) {
            try {
                ItemPathType name = new ItemPathType();
                name.setValue("name");
                SearchResult<UserType> result = client.users().search()
                        .queryFor(UserType.class)
                        .item(name).eq("jdoe")
                        .get();
                if (result.size() != 1 || !SEARCH_OID.equals(result.get(0).getOid())) {
                    failures.add("call " + i + ": unexpected result " + result);
                }
            } catch (Exception e) {
                failures.add("call " + i + ": " + e);
            }
        }
        report(label, "searches", failures, server);
    }

    private static void report(String label, String what, List<String> failures, SlowBodyServer server) {
        System.out.printf("%s: %d/%d %s OK (server saw %d requests)%n",
                label, CALLS - failures.size(), CALLS, what, server.requests.get());
        failures.forEach(f -> System.out.println("  " + f));
        assertEquals(List.of(), failures, label + ": " + failures.size() + " of " + CALLS + " " + what
                + " failed even though the server returned a valid 200 every time");
    }
}
