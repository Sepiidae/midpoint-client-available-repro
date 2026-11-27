# midPoint client: `JaxbXmlProvider` drops valid responses when `available()` is 0

A small Maven project that reproduces a bug in the midPoint Java REST client
(`com.evolveum.midpoint.client:midpoint-client-impl-rest-jaxb`). No midPoint
server is needed for the main tests.

## The bug

`JaxbXmlProvider.readFrom()` starts with:

```java
if (inputStream == null || inputStream.available() == 0) {
    return null;
}
```

`InputStream.available()` only estimates how many bytes can be read **without
blocking**. It doesn't say whether the body is empty. On a network stream it's
often 0 just because the first bytes haven't arrived yet. When that happens the
provider throws away a complete, valid `200 OK` response.

For searches, `RestJaxbSearchService.getSearchResultList()` then dereferences
the `null`:

```
java.lang.NullPointerException: Cannot invoke "com.evolveum.midpoint.xml.ns._public.common.api_types_3.ObjectListType.getObject()" because "resultList" is null
    at com.evolveum.midpoint.client.impl.restjaxb.RestJaxbSearchService.getSearchResultList(RestJaxbSearchService.java:108)
    at com.evolveum.midpoint.client.impl.restjaxb.RestJaxbSearchService.get(RestJaxbSearchService.java:86)
```

Against a real server the failures are intermittent because they depend on
network timing. They also happen on a single thread, so this isn't a
concurrency bug.

## Running it

Requires Java 17+ and Maven. The client isn't on Maven Central, so the POM adds
Evolveum's public Nexus repository.

```bash
mvn test                                        # client 4.8 (default)
mvn test -Dmidpoint.client.version=4.11.0       # any other version
```

`mvn test` is **expected to fail** on affected versions. The tests assert the
correct behavior, so a failing test is the bug showing.

## The tests

| Test | What it does | 4.8 | 4.8.14 / 4.11.0 |
|---|---|---|---|
| `JaxbXmlProviderAvailableTest.parsesBodyWhenAvailableIsNonZero` | Calls `readFrom()` with a valid `objectList` body in a `ByteArrayInputStream`. Control. | pass | pass |
| `JaxbXmlProviderAvailableTest.parsesBodyWhenAvailableIsZero` | Same bytes, but the stream's `available()` returns 0. `readFrom()` returns `null`. | **fail** | **fail** |
| `SearchAgainstSlowServerTest.searchWithPlainClient` | Runs 10 searches through the public API against a local HTTP server that sends the headers, waits 200 ms, then sends a valid body. | **fail** (0/10 OK) | pass (10/10)* |
| `SearchAgainstSlowServerTest.searchWithBufferingWorkaround` | Same, with the workaround below. | pass | pass |
| `LiveMidpointTest.*` | Optional, against a real server. Skipped unless `-Dmp.url` is set. | | |

\* Clients 4.8.14 and 4.11.0 ship with CXF 4.2.x instead of 4.0.1. In this
local setup CXF 4.2.x still hands the response to the client with
`available() == 0`, but something between there and the provider masks it, so
the end-to-end search succeeds. The `available()` check in `JaxbXmlProvider` is
unchanged in those versions, as `parsesBodyWhenAvailableIsZero` shows, and has
not been verified against a live server with them.

Results above are from OpenJDK 25 on macOS.

### Live server (optional)

The searches are read-only. Use a server reached over the network, not
localhost.

```bash
mvn test -Dtest=LiveMidpointTest \
    -Dmp.url=https://midpoint.example.org/midpoint/ws/rest \
    -Dmp.username=administrator -Dmp.password='...' \
    -Dmp.path=name -Dmp.value=someuser \
    -Dmp.calls=25 -Dmp.threads=8
```

`mp.path` and `mp.value` must match exactly one user. The live tests cover:

- `serialSearchesPlainClient`: the bug, with no concurrency.
- `serialSearchesBufferedClient`: the workaround.
- `concurrentSearchesSharedBufferedClient` and
  `concurrentSearchesBufferedClientPerThread`: a separate issue (see below).

In our environment, against midPoint 4.8.x over HTTPS and HTTP/2 through a
Kubernetes ingress, with client 4.8, 7 of 10 serial searches on one client
failed, and 129 of 200 over a longer run. The same request sent with `curl`
returned an identical, valid 200 response every time.

## Workaround

Read the body into memory before the provider sees it.
`ByteArrayInputStream.available()` returns the real length, so the early
`return null` is never hit. See
[`BufferedResponseInterceptor`](src/main/java/repro/BufferedResponseInterceptor.java)
and [`Clients.buffered()`](src/main/java/repro/Clients.java).

`RestJaxbService.getClientConfiguration()` is package-private, so registering
the interceptor needs a small helper in midPoint's package:
[`RestJaxbClientAccess`](src/main/java/com/evolveum/midpoint/client/impl/restjaxb/RestJaxbClientAccess.java).

## Suggested fix

Detect an empty body by reading, not by calling `available()`:

```java
if (inputStream == null) {
    return null;
}
PushbackInputStream in = new PushbackInputStream(inputStream, 1);
int first = in.read();
if (first == -1) {
    return null;
}
in.unread(first);
// ...unmarshal from `in`
```

It would also help if `RestJaxbSearchService.getSearchResultList()` threw a
descriptive exception when `readEntity()` returns `null`, rather than an NPE,
and if `getClientConfiguration()` were public, or the builder accepted CXF
interceptors, so workarounds don't need the package trick.

## Related issue: sharing one client across threads

`RestJaxbService` wraps a single CXF `WebClient`, which isn't thread-safe.
Even with the workaround, 8 threads sharing one client saw occasional failures
(6 of 200: `ObjectNotFoundException: Not Found` and
`DOMException: HIERARCHY_REQUEST_ERR`). With one client per thread, none
failed. Use one client per thread, or document that instances mustn't be
shared.

## Affected versions

The `available()` check is present in the published jars for 4.8, 4.8.3,
4.8.3.p1, 4.8.4, 4.8.5, 4.8.13, 4.8.14, 4.9.9, 4.10.1 and 4.11.0, and in the
`support-4.8` and `master` source branches.

## License

Apache License 2.0. See [LICENSE](LICENSE).
