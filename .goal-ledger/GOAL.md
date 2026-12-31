# GOAL — Fix UX-affecting Medium security findings in LazyDroidHost

## Goal
- Goal ID: 20261231-security-ux-hardening
- Outcome: Require HTTPS for changing the Cloudflare tunnel token through the admin API, and add clear plain-HTTP LAN reminders in the browser admin page, website Local Network settings, and phone Home Health section.
- Done when: `ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` passes, unit tests verify `PATCH /api/v1/settings` rejects `tunnelToken` over plain HTTP (403) and accepts it over local HTTPS while preserving 409 through Cloudflare, browser admin and phone UI show the plain-HTTP LAN reminders cleanly, and `docs/ADMIN.md`, `docs/API.md`, `docs/DESIGN.md`, and `app/DOX.md` are updated.
- Goal status: completed
- Goal status meaning: drafting | approved | executing | blocked-on-human | in-review | awaiting-acceptance | completed | abandoned
- Last completed phase: phase-0003

## Execution
- Execution mode: delegated
- Planner tier: Antigravity (Gemini High)
- Executor tier: Claude Code (opus, effort: high) via herdr-subagent
- Full verification: ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

## Git
- Repository: yes
- Strategy: isolated-branch
- Starting branch: goal/20261231-security-hardening-non-ux
- Work branch: goal/20261231-security-ux-hardening
- Baseline commit: 0ebfadf3655a30e44a6f2cde25f7a267d9c33e73
- Starting upstream at start: none
- Work upstream at start: none

## Phases
- [done] phase-0001 — Require HTTPS for tunnelToken in AdminApi and admin page
- [done] phase-0002 — Add plain-HTTP LAN reminders in admin page and phone UI
- [done] phase-0003 — Update admin docs and DOX

## Handoff
- Current position: completed
- Next role: planner
- Next action: none
- Last verified evidence: Full verification passed (:app:testDebugUnitTest --rerun 331/331, :app:lintDebug 0 errors, :app:assembleDebug ok)
- Blockers: none

## Review
- Reviewed by: Antigravity (Gemini High)
- Verification result: pass — Gradle (:app:testDebugUnitTest --rerun 331/331, :app:lintDebug 0 errors, :app:assembleDebug ok); 209 doc links checked with 0 broken
- Diff reviewed: 0ebfadf3655a30e44a6f2cde25f7a267d9c33e73..2399839 (read in full; zero scope drift across 14 non-ledger files)
- Findings: none

## Log
- created ledger with 3 phases
- user approved goal, isolated branch goal/20261231-security-ux-hardening (from 0ebfadf), and execution (Gates A–C)
- delegated phase-0001 to claude (opus, effort: high) via herdr-subagent
- phase-0001 done: tunnelToken needs HTTPS (403 otherwise, 409 through Cloudflare), admin page and tests updated
- planner accepted phase-0001 and delegated phase-0002 to claude (opus, effort: high) via herdr-subagent
- phase-0002 done: plain-HTTP reminders in the admin page, on the website Local network switch and on the phone Home screen
- planner accepted phase-0002, clarified phase-0003 wording (in the app on the phone, not http://127.0.0.1), and delegated phase-0003 to claude (opus, effort: high) via herdr-subagent
- phase-0003 done: admin guide, API reference, design notes and app/DOX.md cover the HTTPS-only tunnel token, the power of the main key and the reminders
- Gate D planner review passed with no findings; status set to awaiting-acceptance
- user accepted goal and chose squash; squashed 11 goal commits into one commit on goal/20261231-security-ux-hardening with completed ledger retained
