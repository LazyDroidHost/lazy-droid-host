# phase-0002 — Add plain-HTTP LAN reminders in admin page and phone UI

- Status: done
- Owner: executor
- Depends on: phase-0001
- Goal: Add three plain-HTTP LAN reminders (Finding #1): a persistent banner in the browser admin page, a warning on the phone's website Local Network switch, and a soft Health card on the phone Home screen when the admin page is open on the LAN without HTTPS.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` passes cleanly with zero errors.
- Pattern to follow: `app/src/main/assets/admin/app.js:289-307`, `app/src/main/java/io/github/lazydroidhost/app/ui/AdminCard.kt:105-110`, `app/src/main/java/io/github/lazydroidhost/app/ui/HealthCards.kt:30-55`, `app/src/main/java/io/github/lazydroidhost/app/ui/HomeScreen.kt:95-105`

## Context
Read `DOX.md` and `app/DOX.md` before editing. Never edit `design/` or `assets/admin/style.css` / `symbols.js` (keeping `AdminServerTest` design-sync green). Use plain words and short sentences for non-technical users.
Decisions made by planner:
1. **Browser admin page persistent banner (`app/src/main/assets/admin/app.js`):**
   - In `notices()` (`app.js:289-307`), right after the `silent` notice, when `location.protocol === 'http:' && !['localhost', '127.0.0.1'].includes(location.hostname)` (matching `showLogin()`'s check at `app.js:77`, and also checking `'::1'` / `'[::1]'` for IPv6 loopback):
     - Push `notice('warning', "This connection isn't encrypted. Your key travels in plain text on this network. Turn on HTTPS in the app under Connect.", el('a', { href: 'https://github.com/LazyDroidHost/lazy-droid-host/blob/main/docs/HTTPS.md', target: '_blank', rel: 'noopener noreferrer' }, 'Show me how'))`.
   - Zero new CSS needed — reuses the exact `.notice` component and `symbol('warning', 'warn')` already used by the Cloudflare Access notice.
2. **Phone website Local Network switch warning (`app/src/main/java/io/github/lazydroidhost/app/ui/SiteScreen.kt`):**
   - In `AddressSettingsCard` (`SiteScreen.kt:204-209`), append a plain-language warning matching `AdminCard.kt:107` when `settings.localNetwork && !settings.https`:
     `"Other devices on the same network can open this website. Off: only this phone and the addresses above." + if (settings.localNetwork && !settings.https) " Without HTTPS, visits aren't encrypted on this network." else ""`
3. **Soft Health card on phone Home screen (`HealthCards.kt`, `HomeScreen.kt`, `AppScreen.kt`):**
   - In `HealthCards.kt`, add `@Composable internal fun PlainAdminCard(settings: HostSettings, openConnect: () -> Unit)`:
     - Returns immediately unless `settings.admin.enabled && settings.admin.localNetwork && !settings.admin.https`.
     - Renders `Section("Admin page isn't encrypted", Symbol.WARNING, tint = palette.warn)` with `Muted("The admin page is open to the local network without HTTPS, so its key isn't encrypted on its way. Turn on HTTPS under Connect, or use it only on a network you trust.")` and `OutlinedButton(onClick = openConnect) { Text("Open Connect") }`.
   - In `HomeScreen.kt`: accept `connect: () -> Unit` parameter and render `if (state.isUp) PlainAdminCard(settings, connect)` inside the top `WholeWidth` block right after `if (state.isUp) BatteryCard()`.
   - In `AppScreen.kt:85`: pass `connect = { go(Tab.CONNECT) }` to `HomeScreen(...)`.
4. **Tests:**
   - Ensure `AdminServerTest.kt` still passes (its JS sink check inspects all scripts in `assets/admin/` and its CSS/symbol check inspects `design/` sync). Add a focused check in `AdminServerTest.kt` if helpful, or verify existing `AdminServerTest` covers `app.js` + `settings.js`.

## Scope
- In: `app/src/main/assets/admin/app.js`, `app/src/main/java/io/github/lazydroidhost/app/ui/SiteScreen.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/HealthCards.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/HomeScreen.kt`, `app/src/main/java/io/github/lazydroidhost/app/ui/AppScreen.kt`
- Out: `design/`, `app/src/main/assets/admin/style.css`, `app/src/main/assets/admin/symbols.js`, `runner/`, `git/`, `docs/`

## Sub-tasks
1. [done] Add the persistent unencrypted-connection notice to `notices()` in `app/src/main/assets/admin/app.js` — done when: `AdminServerTest` passes with zero errors.
2. [done] Add the unencrypted warning suffix to the website `Local network` switch in `SiteScreen.kt`, and add `PlainAdminCard` in `HealthCards.kt` wired into `HomeScreen.kt` and `AppScreen.kt` — done when: `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` passes cleanly.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

## Escalate when
- `HomeScreen` has any other caller besides `AppScreen.kt` → stop, set `Status: needs-human — reason: <caller path>`
- `:app:lintDebug` or `AdminServerTest` reports any error → stop, set `Status: needs-human — reason: <exact output>`

## Log
- (append-only, one line per event)
- sub-task 1: `notices()` in `app.js` shows the unencrypted-connection notice right after the `silent` one, over plain HTTP from anywhere but the phone itself
- sub-task 2: warning suffix on the website `Local network` switch in `SiteScreen.kt`; `PlainAdminCard` in `HealthCards.kt`, shown by `HomeScreen.kt` after `BatteryCard`, with `connect` wired in `AppScreen.kt`
- phase verified and closed; screens not tried on a phone or in a browser

## Evidence
- (append-only: command → observed result)
- `./gradlew :app:testDebugUnitTest --tests "io.github.lazydroidhost.app.admin.AdminServerTest"` → BUILD SUCCESSFUL, 14 tests, 0 failures, 0 errors, 0 skipped; `node --check app.js` → ok
- Verify (also the check of sub-task 2): `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` → BUILD SUCCESSFUL; 331 tests, 0 failures, 0 errors, 0 skipped; lint 0 errors, 4 warnings, none in changed files
