# phase-0002 — Add ProxyServer response-head timeout

- Status: done
- Owner: executor
- Depends on: none
- Goal: Bound how long `ProxyServer` waits for a web-app backend's HTTP response head so a deadlocked program returns `504 Gateway Timeout` instead of hanging forever (Medium #3).
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest --tests "io.github.lazydroidhost.app.web.ProxyServerTest"` passes with new tests verifying 504 on a hanging backend, slow uploads continuing past `responseHeadMs` succeeding with 200, and SSE/streaming responses unaffected.
- Pattern to follow: `app/src/main/java/io/github/lazydroidhost/app/web/ProxyServer.kt:71-109, 202-211`, `app/src/test/java/io/github/lazydroidhost/app/web/ProxyServerTest.kt:116-135, 179-189`

## Context
Read `DOX.md` and `app/DOX.md` before editing.
In `ProxyServer.kt:96`, `val answer = head(input)` waits indefinitely for the backend program's status line and headers (`CONNECT_MS = 5_000L` only covers the TCP connect). A deadlocked program holds visitor connections and coroutines open forever.
Decisions made by planner:
- Add `private val responseHeadMs: Long = RESPONSE_HEAD_MS` (default `60_000L`, matching `ProgramHost.kt`'s 60 s patience) as a parameter on `ProxyServer` BEFORE `target: () -> Int?` so all existing `ProxyServer(watch) { ... }` trailing-lambda call sites stay unchanged.
- **Planner answer to escalation (Option A):** Count `responseHeadMs` from the last piece of the request successfully handed to the program (`lastSent = AtomicLong(System.nanoTime())`, updated after flushing the request head and after each flushed body chunk in `send()`). Run `val reading = async { head(input) }` alongside a lightweight `watcher` coroutine that sleeps `left = responseHeadMs - (System.nanoTime() - lastSent.get()) / 1_000_000` until `left <= 0`, then marks `timedOut` and cancels `reading`. Always cancel `watcher` in `finally`. If `timedOut`, respond with `respondText("The web app took too long to answer this request.", status = HttpStatusCode.GatewayTimeout)`. Do NOT swallow external `CancellationException` when `timedOut` is false.
- Keep the existing `finally` blocks (`sending.cancel()` and `if (!handedOn) socket.close()`) so the stuck backend socket and body-sender coroutine are cleaned up on timeout.
- Do NOT put a timeout on body streaming (`copy()`) or `Tunnel` (WebSockets/SSE) — long-lived streams must keep working.

## Scope
- In: `app/src/main/java/io/github/lazydroidhost/app/web/ProxyServer.kt`, `app/src/test/java/io/github/lazydroidhost/app/web/ProxyServerTest.kt`
- Out: `app/src/main/java/io/github/lazydroidhost/app/web/HttpServer.kt`, `app/src/main/java/io/github/lazydroidhost/app/web/WebServer.kt`, `app/src/main/java/io/github/lazydroidhost/app/tls/`, `runner/`, `docs/`

## Sub-tasks
1. [done] Update `ProxyServer.kt` to use Option A: track `lastSent` as request head/chunks are flushed to the program, time out `head(input)` only after `responseHeadMs` of inactivity since `lastSent`, and respond `504 Gateway Timeout` with `"The web app took too long to answer this request."` while preserving external cancellation — done when: `:app:compileDebugUnitTestKotlin` succeeds and existing `ProxyServerTest` tests pass.
2. [done] Complete tests in `ProxyServerTest.kt` verifying: (a) a hanging backend returns `504` promptly and closes the backend socket; (b) a streaming SSE/chunked response continuing past `responseHeadMs` succeeds; (c) a slow upload whose chunks keep arriving past `responseHeadMs` succeeds with `200`; (d) a stalled upload where no bytes arrive for `responseHeadMs` returns `504` — done when: `ProxyServerTest` passes cleanly.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest --tests "io.github.lazydroidhost.app.web.ProxyServerTest"
```

## Escalate when
- `withTimeout` interacts unexpectedly with `1xx` interim responses or Ktor's `parseResponse` cancellation behavior → stop, set `Status: needs-human — reason: <exact symptom>`
- Any existing `ProxyServerTest` becomes flaky or fails → stop, set `Status: needs-human — reason: <test name and stack trace>`

## Log
- (append-only, one line per event)
- sub-task 1: added `responseHeadMs` and the 504 answer to `ProxyServer.kt`
- sub-task 2: added the two planned tests to `ProxyServerTest.kt`; both pass. Left ongoing, because the answer to the blocker needs another test
- escalated: slow uploads are cut off by the timeout as planned. The probe that showed it was temporary and isn't in the test file
- planner resolved escalation: chose Option A (count responseHeadMs from last request chunk handed to program), returned sub-tasks 1–2 to [todo], and re-delegated to sub-ldh-p2
- sub-task 1: replaced `withTimeout` in `ProxyServer.kt` by `lastSent`, `reading` and `watcher`, as in Option A
- sub-task 2: added tests for a slow upload and for one that stops halfway. The second first failed, because it waited for Ktor to close the visitor's connection; it now checks the answer and the program's connection
- phase verified and closed; no DOX change, the limit is documented in phase-0004

## Evidence
- (append-only: command → observed result)
- sub-task 1: the Verify command, with the existing tests only → `BUILD SUCCESSFUL in 3s`
- sub-task 2: the Verify command with `--rerun`, three times → `BUILD SUCCESSFUL` each time, 15 tests, 0 failures
- probe `slow upload` (temporary, limit 300 ms, 6 bytes sent 150 ms apart, the program answers after the sixth) → FAILED: got `HTTP/1.1 504 Gateway Timeout`, expected 200
- sub-task 1 (Option A): the Verify command, before the new upload tests → `BUILD SUCCESSFUL in 7s`, 15 tests, 0 failures
- probe (temporary): upload that stops halfway, limit 300 ms → 504 after 322 ms, program's connection closed at the same time, visitor's connection closed by Ktor after 45 s. An early 413 without any timeout → also 45 s
- probe (temporary): program that stops reading a 200 MB upload, limit 500 ms → 504 after 508 ms
- probe (temporary): server stopped while a program hangs, limit 60 s → no 504, program's connection closed
- sub-task 2 and Verify: the Verify command with `--rerun`, five times → `BUILD SUCCESSFUL` each time, 17 tests, 0 failures
- `./gradlew :app:testDebugUnitTest :app:lintDebug` → `BUILD SUCCESSFUL in 31s`
