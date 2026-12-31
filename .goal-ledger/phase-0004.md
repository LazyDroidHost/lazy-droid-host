# phase-0004 — Add Runner dataExtractionRules and update security docs

- Status: done
- Owner: executor
- Depends on: phase-0001, phase-0002, phase-0003
- Goal: Exclude Runner web-app data from Android 12+ device-to-device transfers (Finding #7), bump the Runner version, and update `runner/DOX.md`, `docs/WEB-APPS.md`, `docs/DESIGN.md`, `app/DOX.md`, and `git/DOX.md` for Findings #2, #4, #5 and the DOX closeout pass.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :runner:lintRunner1Debug :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` passes and all doc/DOX updates match the code in plain, non-technical language where user-facing.
- Pattern to follow: `app/src/main/res/xml/data_extraction_rules.xml`, `app/src/main/AndroidManifest.xml:27-35`, `docs/WEB-APPS.md:54-71`, `docs/DESIGN.md:190-275`

## Context
Read `DOX.md`, `app/DOX.md`, `git/DOX.md`, and `runner/DOX.md` before editing.
Follow the User Preferences in `DOX.md`:
- Plain words and short sentences for people without a technical background in `docs/*.md`. Explain a technical term where it first appears.
- Public repository: no private hostnames, IPs, tokens, or personal details.
- Never move or rename existing `docs/` files or headings that the app links to (`docs/WEB-APPS.md`, `docs/DESIGN.md`, etc.).

Decisions made by planner:
1. **Finding #7 (`runner/`):**
   - Create `runner/src/main/res/xml/data_extraction_rules.xml` matching `app/src/main/res/xml/data_extraction_rules.xml` (excluding `root`, `file`, `database`, `sharedpref`, `external` for both `<cloud-backup>` and `<device-transfer>`, with a short comment noting web-app data stays on this phone).
   - Add `android:dataExtractionRules="@xml/data_extraction_rules"` and `tools:targetApi="31"` to `<application>` in `runner/src/main/AndroidManifest.xml`.
   - Bump `runner = "2"` → `runner = "3"` in `gradle/libs.versions.toml` (required by `runner/DOX.md` and `CONTRIBUTING.md` whenever anything in `runner/` changes).
2. **Finding #2 (`runner/DOX.md`):**
   - Add one concise Local Contract bullet in `runner/DOX.md`: programs sharing one Runner run under the same Android UID and can read each other's data folders and environment variables (including secret settings); sharing is opt-in and only for mutually trusted web apps.
3. **Finding #5 (`docs/WEB-APPS.md` and `docs/DESIGN.md`):**
   - In `docs/WEB-APPS.md` (around line 67, under "What a Runner is"): replace/expand the single sentence about reaching other web apps so it says honestly in plain words that any web app (or other app on the phone) can reach other web apps directly on the phone itself (`127.0.0.1`), bypassing HTTPS, the "local network" switch, and Cloudflare Access. Private web apps therefore need a login of their own; if you put a web app behind Cloudflare Access, the web app should verify Cloudflare's signed Access token (`Cf-Access-Jwt-Assertion`) itself rather than trusting headers or local-only connections.
   - In `docs/DESIGN.md`:
     - Under "HTTPS on the local network" or "Statistics": state explicitly that "came from the tunnel" (`isTunnel`) means "arrived from this phone without TLS" (`127.0.0.1`), so other apps on the phone can also reach that plain port.
     - Under "Web apps with a program" ("The way of a request"): clarify that Android separates Runners by storage/UID, not by network, so another Runner or app on the phone can reach a web app's raw `127.0.0.1` port directly — bypassing the proxy, HTTPS, `localNetwork = false`, and Cloudflare Access.
4. **Findings #3, #4, note 11, and DOX pass (`docs/WEB-APPS.md`, `docs/DESIGN.md`, `app/DOX.md`, `git/DOX.md`):**
   - In `docs/WEB-APPS.md` (near the "Live connections" note under "Making one"): add one plain sentence noting that a web app has 60 seconds after the request arrives to begin answering (status and headers), after which visitors get a `504` timeout (streams and WebSockets can then stay open).
   - In `docs/DESIGN.md`: document the web server limits (up to 128 concurrent connections per server on both HTTP and HTTPS, 64 KB cap on request headers per request, 45 s idle timeout, and 60 s wait after the last request bytes for a web app's response headers; no per-IP rate limiter on a personal phone) and note under "Private repositories and other git servers" that git branch packing enforces the same 500 MB / 20,000-file limits as releases and checks IP-address certificates against the IP (strictly honoring a pinned fingerprint).
   - In `app/DOX.md`: update the Feature Map entries for **Web server** / **HTTPS on the local network** if needed to mention `web/PlainFrontend.kt` and `web/RequestGuard.kt` (check if any Local Contract needs a short note on limits).
   - In `git/DOX.md`: verify Local Contracts remain accurate (strict pinning + 500 MB / 20,000-file branch packing); update only if needed.

## Scope
- In: `runner/src/main/res/xml/data_extraction_rules.xml` (new), `runner/src/main/AndroidManifest.xml`, `gradle/libs.versions.toml`, `runner/DOX.md`, `app/DOX.md`, `git/DOX.md`, `docs/WEB-APPS.md`, `docs/DESIGN.md`
- Out: `app/src/`, `git/*.go`, `runner/src/main/java/`, `runner/src/main/aidl/`, `site/`, `docs/ADMIN.md`, `docs/API.md`

## Sub-tasks
1. [done] Create `runner/src/main/res/xml/data_extraction_rules.xml`, add `android:dataExtractionRules="@xml/data_extraction_rules"` + `tools:targetApi="31"` to `runner/src/main/AndroidManifest.xml`, and bump `runner = "3"` in `gradle/libs.versions.toml` — done when: `:runner:lintRunner1Debug` and `:app:assembleDebug` succeed.
2. [done] Update `runner/DOX.md` (shared-Runner UID contract), `docs/WEB-APPS.md` (cross-Runner loopback & Cloudflare Access JWT verification in plain words), and `docs/DESIGN.md` (loopback/`isTunnel` boundary, 128-connection / 64 KB header / 60 s head-timeout limits, git IP/pin & pack limits) — done when: all edited docs follow plain-language style and contain no broken headings or links.
3. [done] Complete DOX pass on `app/DOX.md` and `git/DOX.md` so Feature Maps and Local Contracts reflect `PlainFrontend.kt`, `RequestGuard.kt`, and the tightened git/server contracts — done when: every new file from phases 0001–0003 is accounted for and full Gradle verification passes.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :runner:lintRunner1Debug :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

## Escalate when
- `:runner:lintRunner1Debug` or `:app:lintDebug` reports any new lint error from `dataExtractionRules` or `runner = "3"` → stop, set `Status: needs-human — reason: <exact lint output>`
- Any existing test fails after bumping `runner = "3"` → stop, set `Status: needs-human — reason: <test name and failure>`

## Log
- (append-only, one line per event)
- sub-task 1: added the Runner's data_extraction_rules.xml, set it in the manifest with tools:targetApi="31", and counted runner up to 3
- sub-task 2: updated runner/DOX.md, docs/WEB-APPS.md and docs/DESIGN.md (new section "Limits of the web servers"); corrected the size of a Runner there to 58 kB
- sub-task 3: updated the Feature Map and Local Contracts of app/DOX.md, and the Local Contracts of git/DOX.md; phase done

## Evidence
- (append-only: command → observed result)
- `./gradlew :runner:lintRunner1Debug :app:assembleDebug` → BUILD SUCCESSFUL; Runner lint: 0 errors, 3 warnings. One is new, `DataExtractionRules` (suggests `fullBackupContent` for before Android 12); the app has the same one with the same pattern, and `allowBackup="false"` covers those versions
- `aapt2 dump badging` and `dump xmltree` on the built Runner APKs → runner1 and runner5 have versionCode 3; runner1 has allowBackup=false and dataExtractionRules=@0x7f040000 (xml/data_extraction_rules)
- link and heading check over docs/WEB-APPS.md and docs/DESIGN.md → 0 broken links, no heading removed or renamed; Cloudflare's guide on checking the token → HTTP 200
- `javap` on ktor-server-cio 3.6.3 → connectionIdleTimeoutSeconds is 45 by default, and the app doesn't change it; release Runner APK → 57,772 bytes
- new files of phases 0001–0003 (`PlainFrontend.kt`, `RequestGuard.kt`, `HttpLimitsTest.kt`) → all named in app/DOX.md
- Verify: `./gradlew :runner:lintRunner1Debug :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` → BUILD SUCCESSFUL; 329 tests, 0 failures; lint: app 0 errors and 4 warnings, Runner 0 errors and 3 warnings
