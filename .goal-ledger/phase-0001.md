# phase-0001 — Require HTTPS for tunnelToken in AdminApi and admin page

- Status: done
- Owner: executor
- Depends on: none
- Goal: Reject `PATCH /api/v1/settings` `tunnelToken` changes over plain HTTP (403) while allowing them over local HTTPS (and keeping 409 through Cloudflare), update the browser admin Settings card, and lock down with unit tests.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest --tests "io.github.lazydroidhost.app.admin.*"` passes with new tests covering plain-HTTP 403 and HTTPS 200 for `tunnelToken`.
- Pattern to follow: `app/src/main/java/io/github/lazydroidhost/app/admin/AdminApi.kt:36-43, 439-450`, `app/src/main/java/io/github/lazydroidhost/app/admin/AdminServer.kt:80-92`, `app/src/main/assets/admin/settings.js:25-39, 99-105`, `app/src/test/java/io/github/lazydroidhost/app/admin/AdminApiTest.kt:48-55, 234-245`

## Context
Read `DOX.md` and `app/DOX.md` before editing.
In `AdminApi.kt:444-450`, `PATCH /api/v1/settings` allows replacing `tunnelToken` over plain HTTP on the LAN (where the bearer key can be sniffed).
Decisions made by planner:
1. **`AdminApi.kt` & `AdminServer.kt`**:
   - Add `val https: Boolean = false` to `AdminRequest` (NOT to `ConnectionJson` — keeping the JSON contract untouched and avoiding confusion over Cloudflare where `caller.https` is `false` on the loopback hop).
   - In `AdminServer.kt:88`, pass `https = caller.https` into `AdminRequest(...)`.
   - In `AdminApi.kt` `"tunnelToken"` handler (`:444-450`):
     - Keep `keepConnection(request)` first (so requests through Cloudflare still return `409` with the existing message).
     - Then check `if (!request.https) throw AdminException(403, "Changing the tunnel token needs HTTPS on the local network, or the phone itself.")`.
     - This blocks both setting a new token and clearing it (`null`) over plain HTTP, while allowing HTTPS on the local network.
2. **`app/src/main/assets/admin/settings.js`**:
   - In `domainCard()` (`:28-37`): when `!connection.cloudflare`:
     - If `location.protocol === 'https:'`, keep the existing `Enter` / `Change` button calling `editToken`.
     - If `location.protocol !== 'https:'`, do not render the `Enter` / `Change` button; instead show a plain-language muted detail on the token `line`: `"Turn on HTTPS for this page, or enter it on the phone."`
   - In `editToken()` (`:99-105`): remove the now-obsolete `location.protocol !== 'https:'` warning line (keep the form clean; never use `innerHTML` or inline scripts/styles).
3. **Tests (`AdminApiTest.kt` & `AdminServerTest.kt`)**:
   - In `AdminApiTest.kt`: add `https: Boolean = false` parameter to `call(...)`, pass `https = true` in the existing test that exercises setting/clearing/validating `tunnelToken`, and add dedicated test assertions verifying that `PATCH settings` with `tunnelToken` (both a valid token and `null`) returns `403` when `https = false` (and leaves `host.settings.tunnelToken` unchanged, even when combined with another setting like `startWithPhone`), while `cloudflare = true` still returns `409`.
   - In `AdminServerTest.kt`: add an end-to-end test over real sockets verifying `PATCH /api/v1/settings` `{"tunnelToken": ...}` returns `403` over plain HTTP and `200` over HTTPS (`start(0, "127.0.0.1", inner = true); startHttps(0, TlsMaterial.selfSigned(listOf("127.0.0.1")))`), following the TLS test pattern in `HttpsTest.kt`.

## Scope
- In: `app/src/main/java/io/github/lazydroidhost/app/admin/AdminApi.kt`, `app/src/main/java/io/github/lazydroidhost/app/admin/AdminServer.kt`, `app/src/main/assets/admin/settings.js`, `app/src/test/java/io/github/lazydroidhost/app/admin/AdminApiTest.kt`, `app/src/test/java/io/github/lazydroidhost/app/admin/AdminServerTest.kt`
- Out: `app/src/main/java/io/github/lazydroidhost/app/admin/AdminModels.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/`, `design/`, `runner/`, `git/`, `docs/`

## Sub-tasks
1. [done] Add `https: Boolean = false` to `AdminRequest`, pass `caller.https` in `AdminServer.kt`, and enforce HTTPS (403 over plain HTTP, keeping 409 through Cloudflare) for `tunnelToken` in `AdminApi.kt` — done when: `:app:compileDebugKotlin` succeeds.
2. [done] Update `app/src/main/assets/admin/settings.js` so the token `Enter`/`Change` button is shown only when `location.protocol === 'https:'` (with a plain-language note otherwise) — done when: `AdminServerTest` (including JS safety checks) passes.
3. [done] Update `AdminApiTest.kt` and add plain-HTTP 403 vs HTTPS 200 end-to-end coverage in `AdminServerTest.kt` — done when: all tests in `io.github.lazydroidhost.app.admin.*` pass cleanly.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest --tests "io.github.lazydroidhost.app.admin.*"
```

## Escalate when
- `AdminApiTest.kt`'s read-only route sweep or any other existing admin test conflicts with the 403 check order (remember read-only 403 runs before dispatch at line 69) → stop, set `Status: needs-human — reason: <test name and failure>`

## Log
- (append-only, one line per event)
- sub-task 1: added `https` to `AdminRequest`, passed `caller.https` in `AdminServer.kt`, 403 for `tunnelToken` without it, after the 409 check
- sub-task 2: `domainCard()` shows the token button only over HTTPS, otherwise a note; removed the old warning in `editToken()`
- sub-task 3: `call(...)` takes `https`; new tests "changes the tunnel token only over HTTPS" (AdminApiTest) and "takes a tunnel token over HTTPS, but not without" (AdminServerTest, real sockets)
- phase verified and closed

## Evidence
- (append-only: command → observed result)
- `./gradlew :app:compileDebugKotlin` → BUILD SUCCESSFUL
- `./gradlew :app:testDebugUnitTest --tests "io.github.lazydroidhost.app.admin.AdminServerTest"` → BUILD SUCCESSFUL; `node --check settings.js` → ok
- Verify: `./gradlew :app:testDebugUnitTest --tests "io.github.lazydroidhost.app.admin.*"` → BUILD SUCCESSFUL; AdminApiTest 30, AdminKeyTest 4, AdminServerTest 14 tests, 0 failures, 0 errors, 0 skipped
