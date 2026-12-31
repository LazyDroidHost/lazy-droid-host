# phase-0002 — Harden HeaderRules, WebServer, ProgramPackage, SitePackage, ProxyServer, and VisitorIds

- Status: done
- Owner: executor
- Depends on: none
- Goal: Fix all six Low input-handling and resource-bound issues in `app/` (`HeaderRules` newline bypass, `ProgramPackage` manifest size cap, `WebServer` 404 streaming, `SitePackage` directory count and depth cap, `ProxyServer` spoofable forwarding headers, and `VisitorIds` strict IP validation) with unit tests.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug` exits 0 with new passing unit tests for all six changes.
- Pattern to follow: `app/src/main/java/io/github/lazydroidhost/app/web/HeaderRules.kt:69` for `MAX_BYTES = 256 * 1024L`, `app/src/main/java/io/github/lazydroidhost/app/web/WebServer.kt:77-89` for `FileContent`, and the existing unit tests in `HeaderRulesTest.kt`, `ProgramPackageTest.kt`, `WebServerTest.kt`, `SitePackageTest.kt`, `ProxyServerTest.kt`, and `VisitorsTest.kt`.

## Context
- Covers Findings #16 (+ Note 11), #13 (+ Note 11), Note 11 `SitePackage`, #8 (+ Note 11), and #9.
- Decisions already made:
  1. `HeaderRules.regex()` must compile with `RegexOption.DOT_MATCHES_ALL` so `/*` matches percent-decoded paths containing `\n`, `\r`, or U+2028/U+2029.
  2. `ProgramPackage.manifest()` must check `file.length() > MAX_MANIFEST_BYTES` (`256 * 1024L`) before `readText()` and throw `RefusedException("$MANIFEST is bigger than ${MAX_MANIFEST_BYTES / 1024} KB.")`.
  3. `WebServer` must stream `404.html` via its own small `OutgoingContent.WriteChannelContent` (status `HttpStatusCode.NotFound`, `contentLength = page.length()`, `contentType = contentTypeOf(page.name)`, no `EntityTagVersion`, streaming via `file.readChannel(coroutineContext = reading).copyAndClose(channel)`) instead of `page.readBytes()`, leaving `FileContent` unchanged so Ktor's `PartialContent` does not turn a ranged 404 into 206.
  4. `SitePackage` must add `private val maxDepth: Int = 50` (default 50), refuse entries with `parts.size > maxDepth` (`RefusedException("It has folders nested more than $maxDepth levels deep.")`), and create directories component-by-component while counting BOTH created directories and created files against `maxFiles`, preserving the exact refusal text `"It has more than $maxFiles files."` (asserted by `SitePackageTest.kt:75`).
  5. `ProxyServer.head()` must strip `Forwarded`, `X-Real-IP`, `True-Client-IP`, and incoming `X-Forwarded-Host` for **all** requests (both tunnel and non-tunnel), and always append `X-Forwarded-Host: <Host>` when the `Host` header is present. Keep `cf-*` and other `x-forwarded-*` stripping/rewriting for `!tunnel` unchanged.
  6. `VisitorIds.of()` must reject non-IP strings strictly before `InetAddress.getByName` (IPv4: exactly 4 decimal parts of 1–3 ASCII digits each `<= 255`; IPv6: valid hex-colon literal with at most one `::`, valid group count, each group 1–4 hex digits, optional trailing valid IPv4 for IPv4-mapped IPv6, optional `%zone` stripped before validation) so inputs like `999.999.999.999`, `1.2.3`, or `1:2:3:4:5:6:7:8:9` return `null` without ever triggering DNS.

## Scope
- In: `app/src/main/java/io/github/lazydroidhost/app/web/HeaderRules.kt`, `app/src/test/java/io/github/lazydroidhost/app/web/HeaderRulesTest.kt`, `app/src/main/java/io/github/lazydroidhost/app/program/ProgramPackage.kt`, `app/src/test/java/io/github/lazydroidhost/app/program/ProgramPackageTest.kt`, `app/src/main/java/io/github/lazydroidhost/app/web/WebServer.kt`, `app/src/test/java/io/github/lazydroidhost/app/web/WebServerTest.kt`, `app/src/main/java/io/github/lazydroidhost/app/deploy/SitePackage.kt`, `app/src/test/java/io/github/lazydroidhost/app/deploy/SitePackageTest.kt`, `app/src/main/java/io/github/lazydroidhost/app/web/ProxyServer.kt`, `app/src/test/java/io/github/lazydroidhost/app/web/ProxyServerTest.kt`, `app/src/main/java/io/github/lazydroidhost/app/stats/Visitors.kt`, `app/src/test/java/io/github/lazydroidhost/app/stats/VisitorsTest.kt`
- Out: `app/src/main/java/io/github/lazydroidhost/app/ui/**`, `runner/**`, `docs/**`

## Sub-tasks
1. [done] Update `HeaderRules.kt` `regex()` to pass `RegexOption.DOT_MATCHES_ALL` and add tests in `HeaderRulesTest.kt` verifying `/*` matches `/%0a`, `/%0d`, and `/%E2%80%A8`. — done when: `HeaderRulesTest` passes.
2. [done] Update `ProgramPackage.kt` `manifest()` to reject `ldh.json` files larger than `256 * 1024L` bytes with `RefusedException` before `readText()`, and add a unit test in `ProgramPackageTest.kt`. — done when: `ProgramPackageTest` passes.
3. [done] Update `WebServer.kt` to stream `404.html` via a small `OutgoingContent.WriteChannelContent` (status 404, `contentLength`, `contentType`, no `EntityTagVersion`, removing unused `respondBytes` import, leaving `FileContent` unchanged), and verify/extend `WebServerTest.kt` to assert `404.html` returns status 404, full body, no `ETag`, and ignores `Range`. — done when: `WebServerTest` passes.
4. [done] Update `SitePackage.kt` to add `maxDepth: Int = 50`, reject paths deeper than `maxDepth`, and count created directories plus files together against `maxFiles` (preserving `"It has more than $maxFiles files."`). Add unit tests in `SitePackageTest.kt` for exceeding `maxDepth` and for a zip whose nested directories plus files exceed `maxFiles`. — done when: `SitePackageTest` passes.
5. [done] Update `ProxyServer.kt` `head()` to strip `Forwarded`, `X-Real-IP`, `True-Client-IP`, and incoming `X-Forwarded-Host` for all requests and always emit `X-Forwarded-Host: <Host>` when `Host` is present. Add unit tests in `ProxyServerTest.kt` verifying these headers are stripped and `X-Forwarded-Host` reflects `Host` even on tunnel (`127.0.0.1`) requests while `CF-Connecting-IP` and `X-Forwarded-For` still pass through from the tunnel. — done when: `ProxyServerTest` passes.
6. [done] Update `Visitors.kt` `VisitorIds.of()` with strict IPv4 octet (`0..255`) and IPv6 literal validation before `InetAddress.getByName`, and add unit tests in `VisitorsTest.kt` covering `999.999.999.999`, `256.0.0.1`, `1.2.3`, `1.2.3.4.5`, `1:2:3:4:5:6:7:8:9`, `1::2::3`, valid IPv4-mapped IPv6 (`::ffff:192.0.2.1`), and valid IPv6 with zone ID (`fe80::1%wlan0`). — done when: `VisitorsTest` passes.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug
```

## Escalate when
- Ktor's `PartialContent` or `ConditionalHeaders` interacts unexpectedly with `FileContent(..., HttpStatusCode.NotFound)` and causes `WebServerTest` to fail → stop, set `Status: needs-human — reason: <exact test failure>`.
- Any existing unit test in `:app:testDebugUnitTest` breaks due to an unexpected contract change → stop, set `Status: needs-human — reason: <exact test failure>`.

## Log
- (append-only, one line per event)
- sub-task 1: HeaderRules.regex() compiles with DOT_MATCHES_ALL; HeaderRulesTest covers %0a, %0d, U+2028 and U+2029
- sub-task 2: ProgramPackage.manifest() refuses an ldh.json over 256 KB before readText(); test at the limit and one byte over
- sub-task 3: did decision 3 as written; stopped at the first failure, as "Escalate when" says, with the partial change kept and sub-tasks 4-6 not started
- planner answered escalation: approved streaming 404.html via OutgoingContent.WriteChannelContent (leaving FileContent unchanged so PartialContent leaves 404 alone); returned phase-0002 and sub-task 3 to todo
- sub-task 3: 404.html is streamed by MissingContent, a WriteChannelContent; FileContent is back to how it was; tests with Range, If-None-Match and HEAD on a 500 KB page
- sub-task 4: SitePackage makes folders one by one and counts them with the files against maxFiles, and refuses more than maxDepth (50) path parts; tests at and over both limits
- sub-task 5: ProxyServer.head() drops Forwarded, X-Real-IP, True-Client-IP and X-Forwarded-Host from everybody, and always says X-Forwarded-Host from Host
- sub-task 6: VisitorIds.of() checks IPv4 and IPv6 literals strictly before InetAddress.getByName; 33 wrong and 13 right spellings tested
- all sub-tasks done, Verify passes, phase closed

## Evidence
- (append-only: command → observed result)
- `./gradlew --no-daemon :app:testDebugUnitTest --tests '*HeaderRulesTest'` → BUILD SUCCESSFUL
- `./gradlew --no-daemon :app:testDebugUnitTest --tests '*.ProgramPackageTest'` → BUILD SUCCESSFUL, 8 tests, 0 failures
- `./gradlew --no-daemon :app:testDebugUnitTest --tests '*.WebServerTest'` → BUILD FAILED, 18 tests, 2 failures: "answers 404 with the site's own page" (WebServerTest.kt:78) and the new "sends the whole 404 page every time, however big it is" (WebServerTest.kt:88, Range: bytes=0-1), both expected:<404> but was:<206>
- read Ktor 3.6.3 source (ktor-server-partial-content) → PartialContent.kt calls tryProcessRange for any ReadChannelContent with a length and never looks at its status; PartialOutgoingContent.Single and Multiple override status with 206 for a GET. Other kinds of OutgoingContent are left alone
- `./gradlew --no-daemon :app:testDebugUnitTest --tests '*.WebServerTest'` → BUILD SUCCESSFUL, 18 tests, 0 failures (the two failures from before are gone)
- `./gradlew --no-daemon :app:testDebugUnitTest --tests '*.SitePackageTest'` → BUILD SUCCESSFUL, 12 tests, 0 failures
- `./gradlew --no-daemon :app:testDebugUnitTest --tests '*.ProxyServerTest'` → BUILD SUCCESSFUL, 18 tests, 0 failures
- `./gradlew --no-daemon :app:testDebugUnitTest --tests '*.VisitorsTest'` → BUILD SUCCESSFUL, 7 tests, 0 failures
- Verify: `./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug` → BUILD SUCCESSFUL in 38s, exit 0; 337 tests, 0 skipped, 0 failures
