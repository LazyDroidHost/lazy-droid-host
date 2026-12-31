# phase-0004 — Harden CI, cloudflared build, and Gradle supply chain

- Status: done
- Owner: executor
- Depends on: phase-0001, phase-0002, phase-0003
- Goal: Add `govulncheck` to CI, pin all GitHub Actions and `cloudflared` to exact commit SHAs, stop reusing cached `jniLibs` in `release.yml`, add `distributionSha256Sum` to the Gradle wrapper, and generate cross-platform `gradle/verification-metadata.xml`.
- Done when: All workflow actions use 40-char commit SHAs, `build-cloudflared.sh` verifies `CLOUDFLARED_COMMIT`, `release.yml` builds `cloudflared` without `actions/cache`, `gradle-wrapper.properties` has `distributionSha256Sum`, `gradle/verification-metadata.xml` verifies both macOS and Linux builds, and the local verification command passes with zero verification errors.
- Pattern to follow: `.github/workflows/ci.yml:19-49` and `.github/workflows/release.yml:22-45`.

## Context
- Covers Findings #11 and #14 (+ Note 11).
- Exact verified commit SHAs (resolved 2026-12-31):
  - `actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7`
  - `actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880 # v6`
  - `gradle/actions/setup-gradle@e8fca55a592a1b6a1217db26eec54c8faaf5aceb # v6`
  - `actions/setup-go@d8cbb8045d7f43706b9177cceb36c1f91a6644d5 # v7`
  - `actions/cache@55cc8345863c7cc4c66a329aec7e433d2d1c52a9 # v6`
  - `actions/upload-artifact@cf430e030ddbb5b0abf93d22962f4752f3646cd9 # v7`
  - `actions/configure-pages@45bfe0192ca1faeb007ade9deae92b16b8254a0d # v6`
  - `actions/upload-pages-artifact@184611a949513b20f61dfa428290541c8711cfdf # v5`
  - `actions/deploy-pages@368f82528645a54fb793d4d04e342629a3f51346 # v5`
  - `cloudflare/cloudflared` tag `2026.12.2` → `73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df`
  - `gradle-9.9.4-bin.zip` SHA-256 → `b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b`
- In `scripts/build-cloudflared.sh`, define `PINNED_VERSION="$(cat "$(dirname "$0")/cloudflared-version.txt")"` and `CLOUDFLARED_COMMIT="${CLOUDFLARED_COMMIT:-73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df}"`. When `$CLOUDFLARED_VERSION = "$PINNED_VERSION"`, assert `test "$(git -C "$WORK" rev-parse HEAD)" = "$CLOUDFLARED_COMMIT"` right after clone/reuse and fail with a clear error if it mismatches. (Because `ci.yml` already hashes `scripts/cloudflared-version.txt` and `scripts/build-cloudflared.sh`, bumping either busts the CI cache.)
- IMPORTANT for `gradle/verification-metadata.xml`: running `--write-verification-metadata sha256` on macOS records macOS-specific native artifacts (such as `aapt2-*-osx.jar`, `kotlin-native`/JNI or `protoc`/lint native binaries if any) without their `-linux` counterparts, which would break `ubuntu-latest` CI! After generating `gradle/verification-metadata.xml`, inspect it for any artifact name containing `osx`, `macos`, `darwin`, or `aarch64`, download the corresponding `-linux` (x86_64) artifact's official `.sha256` from Google Maven (`https://dl.google.com/dl/android/maven2/...`) or Maven Central (`https://repo1.maven.org/maven2/...`), and add its `<artifact name="...">` `<sha256 value="..." origin="..."/>` entry alongside the macOS one!

## Scope
- In: `.github/workflows/ci.yml`, `.github/workflows/release.yml`, `.github/workflows/pages.yml`, `scripts/build-cloudflared.sh`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/verification-metadata.xml` (new)
- Out: `app/**`, `runner/**`, `git/**`, `docs/**`

## Sub-tasks
1. [done] Pin all `uses:` entries in `.github/workflows/ci.yml`, `.github/workflows/release.yml`, and `.github/workflows/pages.yml` to the exact 40-char commit SHAs listed in Context (with `# vN` trailing comments). In `ci.yml`, add `go run golang.org/x/vuln/cmd/govulncheck@latest ./...` to the Go test step for `git/`. In `release.yml`, remove the `actions/cache` step for `app/src/main/jniLibs` and remove the `if:` condition on `Build cloudflared for Android` so tagged releases always compile `cloudflared` fresh. — done when: `rg -n "uses:" .github/workflows/` shows only 40-char SHA pins, `ci.yml` contains `govulncheck`, and `release.yml` does not use `actions/cache`.
2. [done] Update `scripts/build-cloudflared.sh` to pin `CLOUDFLARED_COMMIT=73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df` for the pinned version in `scripts/cloudflared-version.txt`, and verify `git -C "$WORK" rev-parse HEAD` equals `$CLOUDFLARED_COMMIT` before building (exiting non-zero on mismatch). — done when: `bash -n scripts/build-cloudflared.sh` exits 0 and `rg -n "73fc76dfd2d2af8e9714d0b31fbb81b95e4f40df" scripts/build-cloudflared.sh` matches.
3. [done] Add `distributionSha256Sum=b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b` to `gradle/wrapper/gradle-wrapper.properties`. — done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --version` succeeds.
4. [done] Generate `gradle/verification-metadata.xml` by running `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --write-verification-metadata sha256 --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :design:testDebugUnitTest :design:lintDebug :runner:lintRunner1Debug :app:assembleRelease`. Inspect `gradle/verification-metadata.xml` for every platform-specific (`osx`/`macos`/`darwin`/`aarch`) artifact, fetch the official `-linux` / `-linux-x86_64` SHA-256 from Google Maven or Maven Central for each, add those `<artifact>` entries cleanly, and re-run the full Gradle build WITHOUT `--write-verification-metadata` to confirm strict verification passes locally. — done when: the Verify command exits 0 with `gradle/verification-metadata.xml` active and every `osx`/`macos`/`darwin` artifact in `gradle/verification-metadata.xml` has its matching Linux artifact entry.

## Verify
```sh
bash -n scripts/build-cloudflared.sh && (cd git && go run golang.org/x/vuln/cmd/govulncheck@latest ./...) && ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :design:testDebugUnitTest :design:lintDebug :runner:lintRunner1Debug :app:assembleRelease
```

## Escalate when
- `gradle/verification-metadata.xml` fails on Gradle's own build-time resolution or a platform-specific Linux artifact SHA-256 cannot be retrieved cleanly from Google Maven / Maven Central → stop, set `Status: needs-human — reason: <exact artifact name and error>`.
- `govulncheck` reports a vulnerability in `git/` → stop, set `Status: needs-human — reason: <govulncheck output>`.

## Log
- (append-only, one line per event)
- sub-task 1: pinned every action to its commit, added govulncheck to ci.yml, removed the cloudflared cache from release.yml
- sub-task 2: build-cloudflared.sh compares the commit of the pinned version after the clone or reuse, and stops if it differs
- sub-task 3: added distributionSha256Sum to the Gradle wrapper
- sub-task 4: generated gradle/verification-metadata.xml with an empty Gradle home, and added the Linux aapt2 jar; it was the only artifact for one platform
- phase done: Verify passes; not run on a Linux machine

## Evidence
- (append-only: command → observed result)
- `git ls-remote` for all 9 actions and cloudflared 2026.12.2 → every commit in Context matches upstream
- `rg -n "uses:" .github/workflows/` → 14 lines, all 40-char SHAs; `rg -c "actions/cache" .github/workflows/release.yml` → no match
- `cd git && go run golang.org/x/vuln/cmd/govulncheck@latest ./...` → No vulnerabilities found, exit 0
- `bash -n scripts/build-cloudflared.sh` → exit 0
- `curl -sL https://services.gradle.org/distributions/gradle-9.9.4-bin.zip.sha256` → same as distributionSha256Sum; `./gradlew --version` → Gradle 9.9.4, exit 0
- `scripts/build-cloudflared.sh none` (a wrong ABI, so it stops before building) → right commit passes the check, also after a fresh clone; `CLOUDFLARED_COMMIT=0000` → "error: cloudflared 2026.12.2 is commit 73fc76df…, expected 0000", exit 1. cloudflared itself was not compiled
- generation with `--write-verification-metadata sha256` and an empty GRADLE_USER_HOME → BUILD SUCCESSFUL, exit 0; the wrapper downloaded Gradle and accepted distributionSha256Sum
- search of verification-metadata.xml for osx, macos, darwin, aarch, linux, windows → only aapt2-9.5.3-16666295-osx.jar
- Google Maven's aapt2-9.5.3-16666295-linux.jar.sha256 → fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f, same as the downloaded jar
- a small Gradle project that resolves aapt2:linux with this metadata → exit 0; with one digit of the checksum changed → dependency verification failure, exit 1
- Verify command from the phase file → No vulnerabilities found, BUILD SUCCESSFUL, exit 0, 345 tests, 0 failures (588 of 597 Gradle tasks were up to date)
- same Gradle tasks in a clean copy with an empty GRADLE_USER_HOME → BUILD SUCCESSFUL, exit 0, all 597 tasks executed, 345 tests, 0 failures
- `cd git && test -z "$(gofmt -l .)" && go vet ./... && go test ./...` → ok, exit 0
