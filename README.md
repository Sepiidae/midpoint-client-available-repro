# midPoint client: `JaxbXmlProvider` drops valid responses when `available()` is 0

[![repro](https://github.com/Sepiidae/midpoint-client-available-repro/actions/workflows/repro.yml/badge.svg)](https://github.com/Sepiidae/midpoint-client-available-repro/actions/workflows/repro.yml)

A small Maven project that reproduces a bug in the midPoint Java REST client
(`com.evolveum.midpoint.client:midpoint-client-impl-rest-jaxb`). It needs no
midPoint server.

CI runs two jobs for each client version:

| Job | What runs | Result |
|---|---|---|
| **repro** | The stock client, repro tests only | **Red**: the bug reproduces on every version tested, including the latest release (**4.11.1**) and the current development snapshots (**4.12.0-SNAPSHOT**, **4.8.16-SNAPSHOT**). |
| **proof of fix** | The client with [the one-method patch](fix/JaxbXmlProvider.patch) applied, every test | **Green**: the same repro tests pass unchanged, plus the proof-of-fix tests. |

The tests assert correct client behavior, so a red repro job is the bug
reproducing. Each job's summary lists every test and its result.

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

## The fix

[`fix/JaxbXmlProvider.patch`](fix/JaxbXmlProvider.patch) changes only
`JaxbXmlProvider.readFrom()`. It detects an empty body by reading one byte
instead of calling `available()`:

```diff
-		if (inputStream == null || inputStream.available() == 0) {
+		if (inputStream == null) {
 			return null;
 		}
+		// available() == 0 does not mean the body is empty: it only means no bytes can be
+		// read without blocking yet. Peek one byte to detect a genuinely empty body.
+		PushbackInputStream in = new PushbackInputStream(inputStream, 1);
+		int first = in.read();
+		if (first == -1) {
+			return null;
+		}
+		in.unread(first);
 			try {
 
 			Unmarshaller unmarshaller = jaxbContext.createUnmarshaller();
-			Object object = unmarshaller.unmarshal(inputStream);
+			Object object = unmarshaller.unmarshal(in);
```

The patch applies cleanly with `git apply` to `master` and `support-4.8` of
[Evolveum/midpoint-client-java](https://github.com/Evolveum/midpoint-client-java).
It fixes every caller at once, instead of adding `hasEntity()` to each one, and
a genuinely empty body still returns `null`.

[`src/fix/java/.../JaxbXmlProvider.java`](src/fix/java/com/evolveum/midpoint/client/impl/restjaxb/JaxbXmlProvider.java)
is the upstream file with this patch applied. `mvn test -Pfixed-provider`
compiles it ahead of the client jar, so the tests run against the patched
client with no other change.

## Running it

Requires Java 17+ and Maven. The client isn't on Maven Central, so the POM adds
Evolveum's public Nexus repositories (releases and snapshots).

```bash
mvn test                                            # client 4.11.1 (default): FAILS, bug reproduced
mvn test -Pfixed-provider                           # same client, patched: PASSES, proof of fix
mvn test -Dgroups=repro                             # repro tests only
mvn test -Dgroups=proof-of-fix                      # proof-of-fix tests only
mvn test -Dmidpoint.client.version=4.8              # any release
mvn test -Dmidpoint.client.version=4.12.0-SNAPSHOT  # development build
```

## The tests

The local test server sends the response headers, waits 200 ms, then sends a
valid body. It stands in for any real server whose body arrives a little after
its headers, through network latency, a proxy, or a slow query.

### Repro tests (`@Tag("repro")`)

| Test | What it does | Stock 4.8 | Stock 4.8.15, 4.11.1, snapshots | Patched (`-Pfixed-provider`) |
|---|---|---|---|---|
| `JaxbXmlProviderAvailableTest.parsesBodyWhenAvailableIsNonZero` | Calls `readFrom()` with a valid `objectList` body in a `ByteArrayInputStream`. Control. | pass | pass | pass |
| `JaxbXmlProviderAvailableTest.parsesBodyWhenAvailableIsZero` | Same bytes, but the stream's `available()` returns 0. | **FAIL**: returns `null` | **FAIL**: returns `null` | pass |
| `SelfAgainstSlowServerTest.selfWithPlainClient` | `Service.self()` 10 times against the test server. | **FAIL** (0/10 OK) | **FAIL** (0/10 OK) | pass (10/10) |
| `SearchAgainstSlowServerTest.searchWithPlainClient` | 10 searches against the test server. | **FAIL** (0/10 OK) | pass (hidden by `hasEntity()`, see above) | pass (10/10) |

### Proof-of-fix tests (`@Tag("proof-of-fix")`)

**`ProofOfFixPatchedProviderTest`**: the upstream patch. Runs only with
`-Pfixed-provider`, and is skipped otherwise. No workaround is involved.

| Test | Shows |
|---|---|
| `providerParsesBodyWhenAvailableIsZero` | The patched `readFrom()` parses the body that the stock provider drops. |
| `providerStillReturnsNullForEmptyBody` | A genuinely empty body still returns `null`, so behavior is unchanged for empty responses. |
| `selfWithPlainClient` | `self()` succeeds 10/10 with a plain client. |
| `searchWithPlainClient` | Search succeeds 10/10 with a plain client, including on 4.8. |

**`ProofOfFixWorkaroundTest`**: the workaround we run in production
(`BufferedResponseInterceptor`, see below), on the **stock** client. Runs in
every build.

| Test | Shows |
|---|---|
| `interceptorMakesProviderParseZeroAvailableStream` | After the interceptor runs, the stock provider parses a stream that reported `available() == 0`. |
| `interceptorKeepsEmptyBodyEmpty` | A genuinely empty body still returns `null`. |
| `selfWithWorkaround` | `self()` succeeds 10/10. |
| `searchWithWorkaround` | Search succeeds 10/10. |

### Results

| Build | Client | Tests | Failures |
|---|---|---|---|
| `mvn test` | 4.11.1 (stock) | 12 (4 live skipped; `ProofOfFixPatchedProviderTest` not run) | **2** (the repro) |
| `mvn test -Pfixed-provider` | 4.11.1 (patched) | 16 (4 live skipped) | 0 |
| `mvn test -Pfixed-provider` | 4.8 (patched) | 16 (4 live skipped) | 0 |

`LiveMidpointTest` (`@Tag("live")`) is optional and runs against a real server
only when `-Dmp.url` is set.

#### GitHub Actions results

[Run 46045587797](https://github.com/Sepiidae/midpoint-client-available-repro/actions/runs/46045587797)
on commit `390990a` (Java 21, Temurin). The repro jobs run the stock client.
The proof-of-fix jobs run the same tests with `fix/JaxbXmlProvider.patch`
applied. The run is marked "failure" overall because the repro jobs fail, which
is intended.

| Client | Repro (stock client) | Proof of fix (patched) |
|---|---|---|
| 4.8 | failed: bug reproduced | passed |
| 4.8.15 (latest 4.8.x) | failed: bug reproduced | passed |
| 4.11.1 (latest release) | failed: bug reproduced | passed |
| 4.8.16-SNAPSHOT | failed: bug reproduced | passed |
| 4.12.0-SNAPSHOT | failed: bug reproduced | passed |

Each job's summary lists every test and its result. The surefire reports are
attached to the run as `surefire-<mode>-<client>` artifacts.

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

## Workaround (what we run in production)

Until the client is fixed upstream, read the body into memory before the provider sees it.
`ByteArrayInputStream.available()` returns the real length, so the early
`return null` is never hit. See
[`BufferedResponseInterceptor`](src/main/java/repro/BufferedResponseInterceptor.java)
and [`Clients.buffered()`](src/main/java/repro/Clients.java).

`RestJaxbService.getClientConfiguration()` is package-private, so registering
the interceptor needs a small helper in midPoint's package:
[`RestJaxbClientAccess`](src/main/java/com/evolveum/midpoint/client/impl/restjaxb/RestJaxbClientAccess.java).

## Other suggestions

Beyond [the fix](#the-fix), it would help if callers threw a descriptive exception when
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

CI runs 4.8, 4.8.15, 4.11.1 and both snapshots, stock and patched, on every
push and weekly.

## License

Apache License 2.0. See [LICENSE](LICENSE).
`src/fix/java/.../JaxbXmlProvider.java` and `fix/JaxbXmlProvider.patch` are
derived from Evolveum's `midpoint-client-java`, also Apache License 2.0; the
modification is noted in the file header.
