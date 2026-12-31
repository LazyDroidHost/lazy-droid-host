# phase-0005 — Update docs, release template, and DOX

- Status: done
- Owner: executor
- Depends on: phase-0001, phase-0002, phase-0003, phase-0004
- Goal: Document `CF-Connecting-IP` and pin `ldh` in `docs/WEB-APPS.md`, document `cloudflared`'s loopback metrics port in `docs/DESIGN.md`, add the `TunnelLog` bump-checklist comment, and update `app/DOX.md` and `runner/DOX.md`.
- Done when: All target docs and DOX files accurately reflect phases 0001–0004 in the repo's plain-language style, and `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug` exits 0.
- Pattern to follow: `docs/WEB-APPS.md:145-153` and `docs/WEB-APPS.md:360-390` for tone and workflow formatting; `docs/DESIGN.md:308-315` for localhost trust-boundary explanations.

## Context
- Covers Findings #8 doc update (`CF-Connecting-IP`), #10 (`TunnelLog` log-format bump reminder), Note 11 (`cloudflared` loopback metrics port `127.0.0.1:20241`–`20245`), Note 12 (pinned `ldh-cli` version and SHA-256 in `docs/WEB-APPS.md` release template), and DOX closeout.
- Exact `ldh-cli` `v1.1.0` SHA-256 (verified from GitHub release `v1.1.0` `SHA256SUMS.txt`):
  `508c5fe1db5a4de34cd106e7ae43a8305f0cb3be0a4ae637bbc3f006393f5e97  ldh-linux-amd64`
- In `docs/WEB-APPS.md` "A workflow to copy":
  - Change the `Get ldh` step to download a pinned version (`v1.1.0`) and check `ldh-linux-amd64` against the hardcoded SHA-256 above (`echo "508c5fe1db5a4de34cd106e7ae43a8305f0cb3be0a4ae637bbc3f006393f5e97  tools/ldh-linux-amd64" | sha256sum --check`) instead of downloading `latest` and checking against `SHA256SUMS.txt` from the same release. Add a short comment explaining to update the version and checksum together (and optionally verify with `gh attestation verify` on newer `ldh-cli` releases).
- Keep all writing in LazyDroidHost's house style: plain words, short sentences, explain technical terms on first use. Keep private hostnames, IPs, and personal details out of all files.

## Scope
- In: `docs/WEB-APPS.md`, `docs/DESIGN.md`, `app/src/main/java/io/github/lazydroidhost/app/tunnel/TunnelLog.kt`, `scripts/build-cloudflared.sh`, `DOX.md`, `app/DOX.md`, `runner/DOX.md`
- Out: `site/**`, `design/**`, `git/**`

## Sub-tasks
1. [done] In `docs/WEB-APPS.md`: (a) under "Who is visiting", mention `CF-Connecting-IP` alongside `X-Forwarded-For`, `X-Forwarded-Proto`, and `X-Forwarded-Host` (noting `Forwarded`, `X-Real-IP`, and `True-Client-IP` are stripped); (b) in "A workflow to copy", pin `ldh-cli` to `v1.1.0` with hardcoded SHA-256 `508c5fe1db5a4de34cd106e7ae43a8305f0cb3be0a4ae637bbc3f006393f5e97` instead of downloading latest + `SHA256SUMS.txt`, and mention `gh attestation verify` for future attested releases. — done when: `rg -n "CF-Connecting-IP|508c5fe1db5a4de34cd106e7ae43a8305f0cb3be0a4ae637bbc3f006393f5e97" docs/WEB-APPS.md` matches both.
2. [done] In `docs/DESIGN.md`, under "Public access" (or alongside the `127.0.0.1` note under "Web apps with a program"), add a concise note that `cloudflared` also opens a local metrics server on `127.0.0.1` (ports `20241`–`20245`) without a login, reachable by other apps on the phone just like local web app ports. — done when: `rg -n "20241" docs/DESIGN.md` matches.
3. [done] Add a brief comment in `app/src/main/java/io/github/lazydroidhost/app/tunnel/TunnelLog.kt` and `scripts/build-cloudflared.sh` noting that when bumping `scripts/cloudflared-version.txt`, check `TunnelLogTest` against real log lines from the new `cloudflared` version. — done when: `rg -n "TunnelLogTest" app/src/main/java/io/github/lazydroidhost/app/tunnel/TunnelLog.kt scripts/build-cloudflared.sh` matches both.
4. [done] Update `DOX.md` (briefly noting `gradle/verification-metadata.xml` + Linux `aapt2` and `CLOUDFLARED_COMMIT` when bumping dependencies/cloudflared), `app/DOX.md`, and `runner/DOX.md` Feature Maps and notes to reflect `PrivateScreen.kt` (`FLAG_SECURE`), `HeaderRules` `DOT_MATCHES_ALL`, `ProgramPackage` 256 KB manifest cap, `WebServer` streaming `404.html`, `SitePackage` directory count and depth cap, `ProxyServer` stripped forwarding headers, `VisitorIds` strict IP validation, Runner `signature` permission (`${applicationId}.permission.RUNNER`), and Runner remembered-PID SIGKILL + process-wide idle `killStrays()` (noting that a daemonized stray hidden from `/proc` via `PR_SET_DUMPABLE(0)` cannot be found by `killStrays()`, though the direct child itself is still killed). — done when: `rg -n "PrivateScreen|permission\.RUNNER|verification-metadata" DOX.md app/DOX.md runner/DOX.md` matches all three and `:app:testDebugUnitTest :app:lintDebug` passes.

## Verify
```sh
bash -n scripts/build-cloudflared.sh && ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug
```

## Escalate when
- Any DOX.md structure or existing documentation contradicts what phases 0001–0004 implemented → stop, set `Status: needs-human — reason: <exact discrepancy>`.

## Log
- (append-only, one line per event)
- executor started phase-0005
- sub-task 1: WEB-APPS.md explains CF-Connecting-IP, X-Forwarded-Host and the three headers that are removed; the workflow takes ldh v1.1.0 with a fixed checksum; a paragraph on newer versions and gh attestation verify
- sub-task 2: DESIGN.md has a note on cloudflared's metrics port after "What Runners don't keep apart is the network", also that it takes any other port if 20241-20245 are taken
- sub-task 3: comments on TunnelLogTest in TunnelLog.kt and build-cloudflared.sh
- sub-task 4: DOX.md, app/DOX.md and runner/DOX.md have the rules and Feature Map entries for phases 0001-0004
- Verify passed; phase closed

## Evidence
- (append-only: command → observed result)
- sub-task 1: `rg -n "CF-Connecting-IP|508c5fe1..." docs/WEB-APPS.md` → lines 181 and 387; ldh-linux-amd64 downloaded from release v1.1.0 → the checksum line of the workflow says OK (with `shasum -a 256 --check` on macOS); `gh attestation verify` on it → HTTP 404, so v1.1.0 has no attestation, as the text says
- sub-task 2: `rg -n "20241" docs/DESIGN.md` → line 322; metrics/metrics.go of cloudflared 2026.12.2 → localhost:20241 to 20245, then a random port, with /metrics, /ready, /quicktunnel and /config without a login; CloudflaredTunnel.kt:284 passes no --metrics
- sub-task 3: `rg -n "TunnelLogTest"` → TunnelLog.kt:36 and build-cloudflared.sh:15
- sub-task 4: `rg -n "PrivateScreen|permission\.RUNNER|verification-metadata" DOX.md app/DOX.md runner/DOX.md` → matches all three files
- Verify: `bash -n scripts/build-cloudflared.sh && ./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug` → BUILD SUCCESSFUL in 25s, exit 0; 337 tests, 0 skipped, 0 failures
