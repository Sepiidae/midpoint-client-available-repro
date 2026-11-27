# midPoint client: `JaxbXmlProvider` drops valid responses when `available()` is 0

[![repro](https://github.com/Sepiidae/midpoint-client-available-repro/actions/workflows/repro.yml/badge.svg)](https://github.com/Sepiidae/midpoint-client-available-repro/actions/workflows/repro.yml)

A small Maven project that reproduces a bug in the midPoint Java REST client
(`com.evolveum.midpoint.client:midpoint-client-impl-rest-jaxb`). It needs no
midPoint server.

**The build is red on purpose.** The tests assert correct client behavior, so
each failing CI job is the bug reproducing with that client version. It
reproduces on every version tested, including the latest release (**4.11.1**)
and the current development snapshots (**4.12.0-SNAPSHOT**,
**4.8.16-SNAPSHOT**). Each job's summary lists which tests failed and why.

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
provider throws away a complete, valid `200 OK` response, and
`Response.readEntity()` returns `null`.

What the caller sees depends on the operation:

- `Service.self()` returns `null`.
- On client 4.8, searches throw:

  ```
  java.lang.NullPointerException: Cannot invoke "com.evolveum.midpoint.xml.ns._public.common.api_types_3.ObjectListType.getObject()" because "resultList" is null
      at com.evolveum.midpoint.client.impl.restjaxb.RestJaxbSearchService.getSearchResultList(RestJaxbSearchService.java:108)
      at com.evolveum.midpoint.client.impl.restjaxb.RestJaxbSearchService.get(RestJaxbSearchService.java:86)
  ```

Against a real server the failures are intermittent because they depend on
network timing. They also happen on a single thread, so this isn't a
concurrency bug.

### Why searches stopped failing in later 4.8.x, but the bug is still there

By 4.8.13 (versions between 4.8 and 4.8.13 weren't checked),
`RestJaxbSearchService.getSearchResultList()` calls
`Response.hasEntity()` before `readEntity()`. CXF implements `hasEntity()` by
reading one byte and pushing it back into a `PushbackInputStream`, so by the
time `JaxbXmlProvider` runs, `available()` is at least 1. That hides the bug
**for searches only**. `JaxbXmlProvider` is unchanged, and other callers still
pass it the raw stream. In 4.11.1 these call `readEntity()` with no
`hasEntity()` first:

- `RestJaxbService.self()`, `scriptingUtil()`
- `RestJaxbFocusPolicyService.get()`
- `RestJaxbFocusCredentialService.apost()`
- `RestJaxbExecuteScriptRpcService.apost()`
- `RestJaxbPolicyGenerateService.apost()`
- `RestJaxbShadowService.importShadow()`
- `RestJaxbResourceService` test-connection response handling

This repo uses `self()` to show it, because it needs no request body.

## Running it

Requires Java 17+ and Maven. The client isn't on Maven Central, so the POM adds
Evolveum's public Nexus repositories (releases and snapshots).

```bash
mvn test                                            # client 4.11.1 (default)
mvn test -Dmidpoint.client.version=4.8              # any release
mvn test -Dmidpoint.client.version=4.12.0-SNAPSHOT  # development build
```

`mvn test` **fails** while the bug is present.

## The tests

| Test | What it does | 4.8 | 4.8.15, 4.11.1, snapshots |
|---|---|---|---|
| `JaxbXmlProviderAvailableTest.parsesBodyWhenAvailableIsNonZero` | Calls `readFrom()` with a valid `objectList` body in a `ByteArrayInputStream`. Control. | pass | pass |
| `JaxbXmlProviderAvailableTest.parsesBodyWhenAvailableIsZero` | Same bytes, but the stream's `available()` returns 0. `readFrom()` returns `null`. | **FAIL** | **FAIL** |
| `SelfAgainstSlowServerTest.selfWithPlainClient` | Calls `Service.self()` 10 times against a local HTTP server that sends the headers, waits 200 ms, then sends a valid `user` body. | **FAIL** (0/10 OK) | **FAIL** (0/10 OK) |
| `SelfAgainstSlowServerTest.selfWithBufferingWorkaround` | Same, with the workaround below. | pass | pass |
| `SearchAgainstSlowServerTest.searchWithPlainClient` | Same server, 10 searches. | **FAIL** (0/10 OK) | pass (hidden by `hasEntity()`, see above) |
| `SearchAgainstSlowServerTest.searchWithBufferingWorkaround` | Same, with the workaround. | pass | pass |
| `LiveMidpointTest.*` | Optional, against a real server. Skipped unless `-Dmp.url` is set. | | |

The local server is a stand-in for any real server whose response body arrives
a little after its headers, through network latency, a proxy, or a slow query.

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

- `serialSearchesPlainClient`: the bug, with no concurrency. With client 4.8
  this fails against a real server. With 4.8.13 and later, searches are
  protected by `hasEntity()`, as described above.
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

This fixes every caller at once, instead of adding `hasEntity()` to each one.
It would also help if callers threw a descriptive exception when
`readEntity()` returns `null` for a `200`, rather than returning `null` or
hitting an NPE, and if `getClientConfiguration()` were public, or the builder
accepted CXF interceptors, so workarounds don't need the package trick.

## Related issue: sharing one client across threads

`RestJaxbService` wraps a single CXF `WebClient`, which isn't thread-safe.
Even with the workaround, 8 threads sharing one client saw occasional failures
(6 of 200: `ObjectNotFoundException: Not Found` and
`DOMException: HIERARCHY_REQUEST_ERR`). With one client per thread, none
failed. Use one client per thread, or document that instances mustn't be
shared.

## Versions checked

- **Fail** (`self()` returns `null`): 4.8, 4.8.14, 4.8.15, 4.11.0, 4.11.1,
  4.8.16-SNAPSHOT and 4.12.0-SNAPSHOT (both built 2026-11-27).
- **`available()` check present** in the published jars for 4.8, 4.8.3,
  4.8.3.p1, 4.8.4, 4.8.5, 4.8.13, 4.8.14, 4.9.9, 4.10.1 and 4.11.0, and in the
  `support-4.8` and `master` source branches.

CI runs 4.8, 4.8.15, 4.11.1 and both snapshots on every push and weekly.

## License

Apache License 2.0. See [LICENSE](LICENSE).
