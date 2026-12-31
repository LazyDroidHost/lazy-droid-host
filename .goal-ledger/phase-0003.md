# phase-0003 — Update admin docs and DOX

- Status: done
- Owner: executor
- Depends on: phase-0001, phase-0002
- Goal: Update `docs/ADMIN.md`, `docs/API.md`, `docs/DESIGN.md`, and `app/DOX.md` to document the HTTPS requirement for changing `tunnelToken`, the power of the main admin key, and the plain-HTTP LAN reminders.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` passes and all doc/DOX updates are accurate and in plain language.
- Pattern to follow: `docs/ADMIN.md:30-40, 120-135`, `docs/API.md:25-35, 248-255`, `docs/DESIGN.md:220-265`, `app/DOX.md:45-60`

## Context
Read `DOX.md` and `app/DOX.md` before editing.
Follow `DOX.md` User Preferences: plain words and short sentences, public repo (no private hostnames/IPs/secrets), never move or rename `docs/ADMIN.md` or its `#protect-it-with-cloudflare-access` heading (the app and admin page link directly to it!).
Decisions made by planner:
- **`docs/ADMIN.md`**:
  - Make clear that the main key is as powerful as being in your home network (it can replace websites, install web apps, and over local HTTPS change the tunnel token — keep it secret, and use HTTPS on the local network or Cloudflare Access over the internet).
  - Under **What it can't do**: add that changing the tunnel token requires HTTPS on the local network, or entering it in the app on the phone itself (plain `http://` requests — including `http://127.0.0.1` — get `403`, and requests through the tunnel get `409`).
- **`docs/API.md`**:
  - Under the `PATCH settings` table row and/or a short `## Refused with 403` note: document that `tunnelToken` requires HTTPS on the local network (`403` over plain HTTP; `409` through the tunnel).
- **`docs/DESIGN.md`**:
  - Under **Admin page**: update "What the key can't do" to note honestly that changing the tunnel token needs HTTPS on the local network (or the phone itself), and that holding the main key can otherwise replace websites or add unsigned web apps, so treat it with the same care as your home network.
- **`app/DOX.md`**:
  - Check Local Contracts and Feature Map (`Admin page and API`, `Way to the phone`, `Keep running`); add one brief contract note that `PATCH settings` `tunnelToken` requires HTTPS (`caller.https`) and keep Feature Map accurate.

## Scope
- In: `docs/ADMIN.md`, `docs/API.md`, `docs/DESIGN.md`, `app/DOX.md`
- Out: `app/src/`, `design/`, `runner/`, `git/`, `site/`

## Sub-tasks
1. [done] Update `docs/ADMIN.md`, `docs/API.md`, and `docs/DESIGN.md` with plain-language documentation for the HTTPS-only `tunnelToken` guard and the power of the main key — done when: all links and linked headings (`#protect-it-with-cloudflare-access`, etc.) remain intact.
2. [done] Complete DOX pass on `app/DOX.md` and run full Gradle verification — done when: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` succeeds.

## Verify
```sh
ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

## Escalate when
- Any link or heading check finds a broken anchor referenced by `app/` or `assets/admin/` → stop, set `Status: needs-human — reason: <broken anchor>`

## Log
- (append-only, one line per event)
- sub-task 1: `docs/ADMIN.md`, `docs/API.md` (new `## Refused with 403`) and `docs/DESIGN.md` say that `tunnelToken` needs HTTPS, what the main key can do, and where the reminders are
- sub-task 2: `app/DOX.md` has a contract for `tunnelToken` over the API, and the reminders in the Feature Map (`Way to the phone`)
- phase verified and closed; documents only, no code changed

## Evidence
- (append-only: command → observed result)
- link check over all tracked .md, .kt, .js and .html files, with headings (relative links, and links to `main` from the app, admin page and website) → 209 links, 0 broken; `#protect-it-with-cloudflare-access` intact
- Verify (also the check of sub-task 2): `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` → BUILD SUCCESSFUL; 331 tests, 0 failures, 0 errors, 0 skipped; lint 0 errors, 4 warnings
