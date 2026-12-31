# phase-0003 — Cap HTTP connections and request header bytes

- Status: done
- Owner: executor
- Depends on: phase-0002
- Goal: Cap concurrent plain-HTTP connections at 128 (Medium #4) and bound per-request HTTP header bytes to 64 KB on both plain HTTP and HTTPS (note 11 Medium) before bytes reach Ktor CIO.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug` passes with new tests in `HttpLimitsTest.kt` locking down header-size rejection (plain + HTTPS), keep-alive/large-body/WebSocket pass-through, Upgrade and chunk-extension bypass prevention, and the plain-HTTP connection cap.
- Pattern to follow: `app/src/main/java/io/github/lazydroidhost/app/tls/TlsFrontend.kt:25-180`, `app/src/main/java/io/github/lazydroidhost/app/web/HttpServer.kt:19-95`, `app/src/test/java/io/github/lazydroidhost/app/web/HttpsTest.kt:30-177`

## Context
Read `DOX.md` and `app/DOX.md` before editing.
Ktor CIO 3.6.3 enforces a 45 s idle timeout and 50 s slow-header timeout, but has NO max-connections setting and NO cap on total request header bytes (one connection sending 100 MB of headers OOMs the app before any key check, over both plain HTTP and HTTPS).
Decisions made by planner:
1. **`app/src/main/java/io/github/lazydroidhost/app/web/RequestGuard.kt`** (package `io.github.lazydroidhost.app.web`):
   - Provides `const val MAX_HEADER_BYTES = 64 * 1024` and `fun forwardRequests(input: InputStream, backend: OutputStream, client: OutputStream, maxHeaderBytes: Int = MAX_HEADER_BYTES)`.
   - Wraps `input` in a buffered byte reader (no `BufferedReader`, preserve exact raw bytes) and loops per HTTP/1.x request:
     - **Head phase:** read line-by-line (ending at `\n`, accepting `\r\n` or `\n`) into a small `ByteArrayOutputStream`, counting total bytes against `maxHeaderBytes`. If EOF before any bytes of this request, return cleanly. If total bytes exceed `maxHeaderBytes`: if `requestsForwarded == 0` (so Ktor has received nothing and the backend→client thread is guaranteed silent), best-effort write `HTTP/1.1 431 Request Header Fields Too Large\r\nConnection: close\r\nContent-Length: 0\r\n\r\n` to `client` and flush; then return (closing the direction without forwarding the oversized head to Ktor).
     - **Planner answer to escalation (approved both fixes):**
       - **Upgrade:** switch to raw passthrough ONLY for a `GET` request with a non-empty `Upgrade` header AND a `Connection` header token naming `upgrade` (case-insensitive). When forwarding that head to `backend`, replace its `Connection` header(s) with `Connection: Upgrade, close` (removing `keep-alive` and adding `close` so Ktor closes the connection if the server declines to upgrade, while accepted WebSocket upgrades continue normally). Treat any other request with `Upgrade` as a normal HTTP request (NOT raw passthrough).
       - **Chunked `Transfer-Encoding`:** stream chunks — read each chunk-size line (capped at 8 KB). If the chunk-size line contains a double quote (`"`), end the connection immediately (return without forwarding, preventing Ktor's `parseChunkSize` quoted-newline desync). Otherwise forward the exact line, parse hex size before `;` (if invalid/negative, return cleanly); if size > 0, stream exact `size` bytes + trailing line ending (`\r\n` or `\n`) to `backend`; when size == 0, read and forward trailer lines until blank line while bounding total trailer bytes by `maxHeaderBytes` (if exceeded, return). Then loop for next keep-alive request.
       - **Fixed `Content-Length`:** parse all `Content-Length` values (splitting comma-separated values if any); if all match a valid non-negative `Long`, stream exactly that many bytes in 16 KB chunks to `backend` (never buffering the body) and loop for next request. If invalid/conflicting, return (close).
       - **Otherwise:** 0-byte body; loop immediately for next keep-alive request.
   - Swallow `IOException` on socket close just like `TlsFrontend.copy`.
2. **`app/src/main/java/io/github/lazydroidhost/app/web/PlainFrontend.kt`** (package `io.github.lazydroidhost.app.web`):
   - Mirrors `tls/TlsFrontend.kt`: binds a plain `ServerSocket` on `(host, port)` with `reuseAddress = true` and `BACKLOG = 50`, caps concurrent connections at `maxConnections: Int = 128` via `AtomicInteger`, tracks open sockets in a synchronized set, records `onCaller(from, visitor.inetAddress)` before connecting to `127.0.0.1:backendPort`, copies `backend → visitor` in a pooled thread and `visitor → backend` via `RequestGuard.forwardRequests(..., maxHeaderBytes)` on the connection thread, sets `visitor.soTimeout = 0` / `keepAlive = true` / `tcpNoDelay = true` (so Ktor CIO's 45 s idle timeout handles idle HTTP connections while SSE/WebSockets stay open), and cleans up sockets/callers/active count in `done()` and `stop()`.
3. **`app/src/main/java/io/github/lazydroidhost/app/web/HttpServer.kt`**:
   - Add optional constructor parameters with defaults (preserving all existing subclass calls): `maxConnections: Int = 128`, `maxHeaderBytes: Int = RequestGuard.MAX_HEADER_BYTES`.
   - Bind Ktor CIO ONLY on `127.0.0.1`: one connector on `plainInnerPort` (always) and a second connector on `innerPort` (when `inner = true`).
   - Start `PlainFrontend` on `(host, port)` forwarding to `plainInnerPort`, recording caller addresses in `plainCallers` (`ConcurrentHashMap<Int, String>`) and HTTPS callers in `callers` (`https = true`).
   - IMPORTANT: If `PlainFrontend.start(host)` throws (e.g. port already in use — see `WebServerTest.kt:162`), call `stop()` inside `catch` before rethrowing so the same `HttpServer` instance can be started again cleanly!
   - Update `findCaller()`: on `innerPort` → `Caller(callers[remotePort] ?: UNKNOWN, https = true)`; on `plainInnerPort` → `Caller(plainCallers[remotePort] ?: UNKNOWN, https = false)`.
   - Update `port()`: return `plainFrontend!!.localPort` (works synchronously with `port = 0`).
   - Pass `maxHeaderBytes` to `TlsFrontend` in `startHttps()`.
4. **`app/src/main/java/io/github/lazydroidhost/app/tls/TlsFrontend.kt`**:
   - Add `private val maxHeaderBytes: Int = RequestGuard.MAX_HEADER_BYTES` to the constructor (after `maxConnections`, with default).
   - Replace `copy(visitor.getInputStream(), backend.getOutputStream())` at line 132 with `RequestGuard.forwardRequests(visitor.getInputStream(), backend.getOutputStream(), visitor.getOutputStream(), maxHeaderBytes)`.

## Scope
- In: `app/src/main/java/io/github/lazydroidhost/app/web/RequestGuard.kt` (new), `app/src/main/java/io/github/lazydroidhost/app/web/PlainFrontend.kt` (new), `app/src/main/java/io/github/lazydroidhost/app/web/HttpServer.kt`, `app/src/main/java/io/github/lazydroidhost/app/tls/TlsFrontend.kt`, `app/src/test/java/io/github/lazydroidhost/app/web/HttpLimitsTest.kt` (new)
- Out: `app/src/main/java/io/github/lazydroidhost/app/web/WebServer.kt`, `app/src/main/java/io/github/lazydroidhost/app/web/ProxyServer.kt`, `app/src/main/java/io/github/lazydroidhost/app/admin/`, `app/src/main/java/io/github/lazydroidhost/app/service/`, `runner/`, `git/`, `docs/`

## Sub-tasks
1. [done] Implement `RequestGuard.kt` with bounded HTTP/1.x request-head forwarding (64 KB default, 431 on first-request overflow, keep-alive, fixed `Content-Length`, chunked rejecting `"` in chunk-size lines + bounded trailers, and `GET` + `Upgrade` + `Connection: upgrade` rewritten to `Connection: Upgrade, close`) — done when: `:app:compileDebugKotlin` succeeds.
2. [done] Implement `PlainFrontend.kt` mirroring `TlsFrontend.kt` with `maxConnections = 128`, `onCaller`, and `RequestGuard.forwardRequests` — done when: `:app:compileDebugKotlin` succeeds.
3. [done] Wire `PlainFrontend` into `HttpServer.kt` (preserving `Caller` tunnel/LAN/HTTPS semantics, `port()`, and rollback-on-bind-failure) and wire `RequestGuard.forwardRequests` into `TlsFrontend.kt` — done when: all existing unit tests (`WebServerTest`, `ProxyServerTest`, `AdminServerTest`, `HttpsTest`) pass.
4. [done] Create `app/src/test/java/io/github/lazydroidhost/app/web/HttpLimitsTest.kt` testing: (a) >64 KB request headers rejected with `431` on plain HTTP and on HTTPS, with subsequent normal requests succeeding; (b) multi-request keep-alive, >64 KB `Content-Length` POST body, >64 KB chunked body, and chunked trailer bomb rejection; (c) bypass regressions (`Upgrade: x` without `Connection: upgrade`, declined WebSocket upgrade followed by oversized 2nd request, and `5;"\n` chunk-size line followed by oversized 2nd request all blocked); (d) plain-HTTP connection cap (e.g. `maxConnections = 3`) rejecting a 4th concurrent connection while accepting new connections once an active one closes — done when: `:app:testDebugUnitTest` and `:app:lintDebug` pass with zero errors.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug
```

## Escalate when
- Any existing test in `WebServerTest`, `ProxyServerTest`, `AdminServerTest`, or `HttpsTest` fails because of caller IP, port binding, keep-alive, SSE, or WebSocket behavior → stop, set `Status: needs-human — reason: <test name and failure>`
- `PlainFrontend` or `RequestGuard` would require changing public signatures in `HostService.kt` or `AdminServer.kt` → stop, set `Status: needs-human — reason: <why>`

## Log
- (append-only, one line per event)
- sub-task 1: wrote RequestGuard.kt exactly as planned; it compiles
- sub-task 1: read the Ktor 3.6.3 sources, found two ways around the limit in the planned rules, and proved both with a temporary test (removed again)
- escalated: closing them changes the planned Upgrade and chunk rules; sub-task 1 stays ongoing, sub-tasks 2-4 not started
- planner resolved escalation: approved both fixes (GET + Upgrade + Connection: upgrade rewritten to Connection: Upgrade, close; close on quote in chunk-size line), added bypass tests to sub-task 4, returned sub-task 1 to [todo], and steered sub-ldh-p3
- sub-task 1: changed the Upgrade and chunk rules in RequestGuard.kt to the approved ones
- sub-task 2: added PlainFrontend.kt after the pattern of TlsFrontend.kt
- sub-task 3: HttpServer.kt now opens its port with PlainFrontend, and Ktor only listens on 127.0.0.1; TlsFrontend.kt uses RequestGuard
- sub-task 4: added HttpLimitsTest.kt with 12 tests; one failed at first because its own test server read the body of a declined WebSocket request, which Ktor keeps open until the answer; fixed in the test
- phase done: Verify passed

## Evidence
- (append-only: command → observed result)
- `./gradlew :app:compileDebugKotlin` → BUILD SUCCESSFUL
- temporary probe, first request and then one with 1 MB of headers through RequestGuard; control without Upgrade → 27 bytes reached Ktor, only the first request answered (WebServer and ProxyServer)
- same, first request with `Upgrade: x` only → 1,033,221 bytes reached Ktor, second request answered (WebServer 404, ProxyServer 502)
- same, first request a valid WebSocket upgrade that is declined → 1,033,262 bytes reached Ktor, second request answered (WebServer 404, ProxyServer 502)
- same, chunked POST with `5;"\n` as chunk-size line → 1,033,274 bytes reached Ktor, second request answered (WebServer 404)
- proposed fix, declined upgrade sent with `Connection: Upgrade, close` → 75 bytes reached Ktor, only the first request answered (both servers)
- proposed fix, accepted upgrade through ProxyServer with `Connection: Upgrade, close` → 101, bytes echoed in both directions, the program still gets `Connection: Upgrade`
- sub-task 1: `./gradlew :app:compileDebugKotlin` → BUILD SUCCESSFUL
- sub-task 2: `./gradlew :app:compileDebugKotlin` → BUILD SUCCESSFUL
- sub-task 3: `./gradlew :app:testDebugUnitTest --tests *WebServerTest --tests *ProxyServerTest --tests *AdminServerTest --tests *HttpsTest` → 17 + 17 + 13 + 8 passed, 0 failed
- sub-task 4: `./gradlew :app:testDebugUnitTest --rerun --tests *HttpLimitsTest --tests *HttpsTest`, five times → 12 + 8 passed each time
- sub-task 4: the same 12 tests in a temporary copy with the Upgrade rule, the quote rule and the connection limit removed → 5 failed, those for these three rules
- Verify: `./gradlew :app:testDebugUnitTest :app:lintDebug` → BUILD SUCCESSFUL, 329 tests in 37 classes, 0 failed, lint 0 errors and 4 warnings, none in the changed files
