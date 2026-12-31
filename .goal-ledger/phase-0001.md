# phase-0001 — Harden Runner process cleanup and service permission

- Status: done
- Owner: executor
- Depends on: none
- Goal: Ensure RunnerService always force-kills stubborn or argv-mutating children plus same-UID orphans when idle, and gate RunnerService binding with a signature-level Android permission while keeping `onlyForHost()`.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :runner:lintRunner1Debug :app:assembleDebug :app:lintDebug :app:assembleRelease` exits 0 and merged manifests show the signature permission declared on `app` and required on `RunnerService`.
- Pattern to follow: `runner/src/main/java/io/github/lazydroidhost/runner/RunnerService.kt:279-310` for `/proc` UID-checked process cleanup and `runner/src/main/AndroidManifest.xml:10-25` for `${host}` manifest placeholders.

## Context
- Assessment Findings #12 (+ Note 11) and #15.
- `RunnerService.end()` currently relies on `family(program)` (which matches `program.file in commandOf(pid)`) to kill processes after 10 s; if a web app overwrites `argv` or daemonizes a helper reparented to PID 1, `end()` can hang in `program.process.waitFor()` or leave orphan processes running.
- Planner decision after escalation:
  - (A) Because `Process.destroyForcibly()` only sends `SIGTERM` on Android libcore, remember the child's PID in `Program` at start (parsing `process.toString()` for `\bpid=(\d+)`, with `/proc` scan fallback). Use that stored PID as the root of `family(program)` AND include it directly in the `Process.killProcess(pid)` (`SIGKILL`) list after the 10 s patience loop (guarded by `uidOf(it) == Process.myUid()` and still checking `alive(program)` / `destroyForcibly()` only as fallback when `pid == null`).
  - (B) Use a process-wide lock + counter in `RunnerService`'s `companion object` (`activeLock` + `activeCount`) covering every program that is starting, running, or ending across service instances: increment under `activeLock` before `ProcessBuilder.start()`, decrement in a `catch` if `start()` throws, and attach an `AtomicBoolean(true)` to `Program` so `release(program)` decrements `activeCount` exactly once AFTER `end(program)` returns (for `stopNow`/`onDestroy`) or after the `"end of $site"` thread removes it on natural exit (`byItself == true`). Inside `synchronized(activeLock)`, call `killStrays()` ONLY when `activeCount == 0`.
- `runner/src/main/AndroidManifest.xml` exports `RunnerService` with `tools:ignore="ExportedService"` and no `android:permission`. Adding a `signature`-level `<permission>` in `app/src/main/AndroidManifest.xml` (`${applicationId}.permission.RUNNER` — which resolves to `${host}.permission.RUNNER` for both debug and release builds, avoiding duplicate-permission conflicts across the 5 Runner APKs and allowing debug + release to coexist on one phone) plus `<uses-permission>` in `app` and `android:permission="${host}.permission.RUNNER"` on `RunnerService` enforces signature checks at bind time. Keep `onlyForHost()` in `RunnerService.kt` as defense-in-depth (it also prevents sibling Runners from calling each other).
- Do NOT bump `runner = "3"` in `gradle/libs.versions.toml` (v3 was bumped in PR #40 and has not been released yet) and do NOT change `RunnerService.version()` (returns AIDL protocol version `2`).

## Scope
- In: `runner/src/main/java/io/github/lazydroidhost/runner/RunnerService.kt`, `runner/src/main/AndroidManifest.xml`, `app/src/main/AndroidManifest.xml`
- Out: `gradle/libs.versions.toml`, `runner/src/main/aidl/**`, `app/src/main/java/**`

## Sub-tasks
1. [done] In `runner/src/main/java/io/github/lazydroidhost/runner/RunnerService.kt`: (a) store the child's PID in `Program` at start via `process.toString()` (`\bpid=(\d+)`) with `/proc` scan fallback, use it as the root of `family(program)`, and in `end(program)` SIGKILL (`Process.killProcess`) the stored PID plus all PIDs found by `family(program)` (with `uidOf(it) == Process.myUid()`) after the 10 s grace period (keeping `destroyForcibly()` as fallback if `pid == null`); (b) track all starting/running/ending programs across service instances with a companion-object lock and counter (`activeLock`/`activeCount`) plus per-`Program` once-only release (`AtomicBoolean`), calling `killStrays()` (same-UID PIDs != `Process.myPid()`) under `activeLock` ONLY when `activeCount == 0`. — done when: `rg -n "killStrays|activeCount|destroyForcibly" runner/src/main/java/io/github/lazydroidhost/runner/RunnerService.kt` matches all three and `:runner:lintRunner1Debug` passes.
2. [done] In `app/src/main/AndroidManifest.xml`, declare `<permission android:name="${applicationId}.permission.RUNNER" android:protectionLevel="signature" />` and `<uses-permission android:name="${applicationId}.permission.RUNNER" />`. In `runner/src/main/AndroidManifest.xml`, add `android:permission="${host}.permission.RUNNER"` to the `RunnerService` `<service>` element, remove `tools:ignore="ExportedService"`, and update the comment above `<service>` to note both the signature permission and `onlyForHost()`. Keep `onlyForHost()` in `RunnerService.kt` unchanged. — done when: `:runner:lintRunner1Debug`, `:app:assembleDebug`, `:app:lintDebug`, and `:app:assembleRelease` all pass with exit 0 and `rg -n "permission\.RUNNER" app/src/main/AndroidManifest.xml runner/src/main/AndroidManifest.xml` matches both files.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :runner:lintRunner1Debug :app:assembleDebug :app:lintDebug :app:assembleRelease
```

## Escalate when
- `:runner:lintRunner1Debug` or `:app:lintDebug` reports an error about `${applicationId}.permission.RUNNER` or `${host}.permission.RUNNER` placeholder resolution or `ExportedService` → stop, set `Status: needs-human — reason: <exact lint message>`.
- Any manifest merger conflict occurs across `runner1`..`runner5` or debug/release build types → stop, set `Status: needs-human — reason: <exact Gradle error>`.

## Log
- (append-only, one line per event)
- started phase-0001; sub-task 1 ongoing
- sub-task 1, partial: end() calls destroyForcibly() if the program is still alive after the 10 s, with the PIDs of family() looked up before it; killStrays() not written
- escalated: destroyForcibly() is only SIGTERM on Android, and the killStrays() condition can kill web apps that are starting or ending; sub-task 2 not started
- planner answered escalation: approved storing child PID at start (toString() with /proc fallback) for family() + SIGKILL, and process-wide companion activeLock/activeCount gating killStrays() at zero; returned phase-0001 and sub-task 1 to todo
- restarted phase-0001 with the planner's answers; sub-task 1 ongoing
- sub-task 1 done: PID kept from the start for family() and SIGKILL, activeLock/activeCount across service instances, killStrays() only at zero; destroyForcibly() only without a PID
- sub-task 2 done: signature permission declared and used by the app, required by RunnerService; onlyForHost() unchanged
- tried on a temporary Android 9 emulator with a test app outside the repository, since deleted: 4 of 5 process scenarios work, a program hidden from /proc still hangs stop(); escalated
- planner took back phase-0001 after second escalation, updated RunnerService.end() to SIGKILL remembered program.pid directly while alive(program) is true (bypassing /proc uidOf() guard for the unreaped direct child while keeping uidOf() for all other PIDs), re-ran Verify, and closed phase-0001

## Evidence
- (append-only: command → observed result)
- `./gradlew --no-daemon :runner:lintRunner1Debug` with the partial change → BUILD SUCCESSFUL, exit 0 (compile and lint only, nothing was run on a device)
- AOSP libcore, tags android-9.0.0_r1, 10.0.0_r1, 14.0.0_r1, 16.0.0_r1 and main → `ojluni/src/main/java/java/lang/Process.java:244` destroyForcibly() is `destroy(); return this;`, UNIXProcess.java doesn't override it, and `ojluni/src/main/native/UNIXProcess_md.c` destroyProcess is `kill(pid, SIGTERM)`
- read RunnerService.kt → stopNow() removes a program from `programs` before end() waits up to 10 s; start() adds one only after ProcessBuilder.start(); `programs` belongs to one service instance, and onDestroy() clears it before its cleanup thread runs
- `rg -n "killStrays|activeCount|destroyForcibly" runner/src/main/java/io/github/lazydroidhost/runner/RunnerService.kt` → all three match; `./gradlew --no-daemon :runner:lintRunner1Debug` → BUILD SUCCESSFUL
- `./gradlew --no-daemon :runner:lintRunner1Debug :app:assembleDebug :app:lintDebug :app:assembleRelease` → BUILD SUCCESSFUL, exit 0; `rg -n "permission\.RUNNER"` matches both manifests
- `aapt2 dump xmltree` on the built APKs → app debug and release declare and use `<applicationId>.permission.RUNNER` with protectionLevel 2 (signature); all 10 Runner APKs require the name of their own build type
- Android 9 emulator, permission → granted=true for app-debug; `am startservice` on RunnerService as shell → "Error: Requires permission io.github.lazydroidhost.app.debug.permission.RUNNER"
- Android 9 emulator, processes → SIGTERM ignored with another argv: killed after 10026 ms; two web apps in one Runner: the second still saved its data (4210 ms), and the first one's stray was killed after it; a new service instance while the old one ends: the new program stays alive; a stray after an exit by itself: killed
- Android 9 emulator, SIGTERM ignored and PR_SET_DUMPABLE 0 → usage() is empty, stop() still hangs after 20 s; `kill -9` from the same UID in a shell → ended with 137
- planner final Verify after direct SIGKILL fix (`ANDROID_HOME=... ./gradlew --no-daemon :runner:lintRunner1Debug :app:assembleDebug :app:lintDebug :app:assembleRelease`) → BUILD SUCCESSFUL in 12s, exit 0
