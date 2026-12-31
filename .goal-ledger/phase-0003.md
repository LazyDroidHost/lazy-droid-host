# phase-0003 — Protect secret UI screens with FLAG_SECURE

- Status: done
- Owner: executor
- Depends on: none
- Goal: Set `WindowManager.LayoutParams.FLAG_SECURE` on the activity window while any secret-displaying or secret-entry form is visible in `lazy-droid-host`, and clear it cleanly when none remain visible.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` exits 0 and `KeepScreenPrivate()` is wired into all five secret UI composables.
- Pattern to follow: `app/src/main/java/io/github/lazydroidhost/app/ui/AdminCard.kt:125-143` (`FreshKey`), `DomainCard.kt:148-183` (`Token`), `GitCard.kt:211-374` (`GitServerForm`), `HttpsCard.kt:148-219` (`NewCertificate`), and `AppSettingsCard.kt:38-64` (`AppSettingsCard`).

## Context
- Assessment Finding #17: fresh admin keys (`FreshKey`) are shown in plain text, and secret entry forms (`Token`, `GitServerForm`, `NewCertificate`, `AppSettingsCard`) accept sensitive credentials. Without `FLAG_SECURE`, Android's recent-apps switcher thumbnail, screen recordings, or assistant screen capture can retain them.
- Multiple secret forms can be composed at the same time on a scrollable screen (for example, `FreshKey` for main key and read-only key, or `Token` and `GitServerForm`). Therefore `KeepScreenPrivate()` must use a per-`Window` reference count (e.g., `WeakHashMap<Window, Int>` or `IdentityHashMap<Window, Int>` on the main thread) so `FLAG_SECURE` is added when the count goes `0 -> 1` and cleared only when the count returns `1 -> 0`.
- Keep `KeepScreenPrivate()` inside `app/src/main/java/io/github/lazydroidhost/app/ui/PrivateScreen.kt` (do NOT modify `design/`, which is synced with `ldh-companion`).
- Unwrap `ContextWrapper` cleanly to find the `Activity` (`tailrec fun Context.findActivity(): Activity?`).

## Scope
- In: `app/src/main/java/io/github/lazydroidhost/app/ui/PrivateScreen.kt` (new), `app/src/main/java/io/github/lazydroidhost/app/ui/AdminCard.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/DomainCard.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/GitCard.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/HttpsCard.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/AppSettingsCard.kt`
- Out: `design/**`, `app/src/main/java/io/github/lazydroidhost/app/ui/MainActivity.kt`

## Sub-tasks
1. [done] Create `app/src/main/java/io/github/lazydroidhost/app/ui/PrivateScreen.kt` with a reference-counted `@Composable internal fun KeepScreenPrivate()` that unwraps `LocalContext.current` to its `Activity?.window`, increments a per-`Window` counter on enter (adding `WindowManager.LayoutParams.FLAG_SECURE` on `0 -> 1`), and decrements on dispose (clearing `FLAG_SECURE` and removing the map entry on `1 -> 0`). — done when: `PrivateScreen.kt` compiles cleanly with no lint warnings.
2. [done] Call `KeepScreenPrivate()` in `AdminCard.kt` (`FreshKey`), `DomainCard.kt` (`Token`, after the `if (settings.tunnelToken != null)` return), `GitCard.kt` (`GitServerForm`), `HttpsCard.kt` (`NewCertificate`), and `AppSettingsCard.kt` (`AppSettingsCard`, when `asked.settings.any { it.isSecret }`). — done when: `rg -n "KeepScreenPrivate" app/src/main/java/io/github/lazydroidhost/app/ui/` finds the definition plus all 5 call sites and `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` passes.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

## Escalate when
- Compose or Android Lint flags any lifecycle or window-flag issue in `PrivateScreen.kt` → stop, set `Status: needs-human — reason: <exact lint output>`.

## Log
- (append-only, one line per event)
- executor started phase-0003
- sub-task 1: added PrivateScreen.kt with a count per Window in a WeakHashMap
- sub-task 2: called KeepScreenPrivate() in FreshKey, Token (after its return), GitServerForm, NewCertificate and AppSettingsCard (only if a setting is secret)
- Verify passed; phase closed. Not tried on an emulator or phone: none was connected

## Evidence
- (append-only: command → observed result)
- sub-task 1: `./gradlew --no-daemon :app:assembleDebug :app:lintDebug` → BUILD SUCCESSFUL, no compiler warnings, PrivateScreen.kt not named in the lint report
- sub-task 2: `rg -n "KeepScreenPrivate" app/src/main/java/io/github/lazydroidhost/app/ui/` → definition PrivateScreen.kt:21 and 5 calls: AdminCard.kt:129, DomainCard.kt:160, GitCard.kt:235, HttpsCard.kt:152, AppSettingsCard.kt:43
- sub-task 2: `./gradlew --parallel :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` → BUILD SUCCESSFUL, 337 tests, 0 failures; lint 0 errors, 4 warnings, none in the files of this phase
- Verify: `./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` → exit 0, BUILD SUCCESSFUL (tests up to date from the run before)
