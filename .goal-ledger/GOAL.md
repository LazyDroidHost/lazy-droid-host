# GOAL — Fix non-UX High and Medium security findings

## Goal
- Goal ID: 20261231-security-hardening-non-ux
- Outcome: Fix or mitigate all eight non-UX High and Medium findings from the 2026-12-31 security assessment across `lazy-droid-host` (`git/`, `app/`, `runner/`, and `docs/`).
- Done when: Go tests (`gofmt`, `go vet`, `go test`) and Android Gradle checks (`:runner:lintRunner1Debug`, `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`) all pass, new unit tests lock down every code fix (IP TLS check, branch pack limits, ProxyServer head timeout, HTTP/HTTPS header-size and connection caps), Runner APKs exclude all domains via `dataExtractionRules` with bumped `runner` version, and docs/DOX reflect the new limits and architectural boundaries.
- Goal status: completed
- Goal status meaning: drafting | approved | executing | blocked-on-human | in-review | awaiting-acceptance | completed | abandoned
- Last completed phase: phase-0004

## Execution
- Execution mode: delegated
- Planner tier: Antigravity (Gemini High)
- Executor tier: Claude Code (opus, effort: high) via herdr-subagent
- Full verification: (cd git && test -z "$(gofmt -l .)" && go vet ./... && go test ./...) && ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}" ./gradlew :runner:lintRunner1Debug :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

## Git
- Repository: yes
- Strategy: isolated-branch
- Starting branch: main
- Work branch: goal/20261231-security-hardening-non-ux
- Baseline commit: 68bd85b18c9998e8750383e35ffc5f307d318a13
- Starting upstream at start: origin/main@68bd85b18c9998e8750383e35ffc5f307d318a13
- Work upstream at start: none

## Phases
- [done] phase-0001 — Fix git IP TLS verification and branch pack limits
- [done] phase-0002 — Add ProxyServer response-head timeout
- [done] phase-0003 — Cap HTTP connections and request header bytes
- [done] phase-0004 — Add Runner dataExtractionRules and update security docs

## Handoff
- Current position: completed
- Next role: planner
- Next action: none
- Last verified evidence: Full verification passed (Go 10/10 tests, Gradle 329/329 unit tests --rerun, runner and app lint 0 errors, assembleDebug ok)
- Blockers: none

## Review
- Reviewed by: Antigravity (Gemini High)
- Verification result: pass — Go (gofmt, go vet, go test 10/10) and Gradle (:runner:lintRunner1Debug 0 errors, :app:testDebugUnitTest --rerun 329/329, :app:lintDebug 0 errors, :app:assembleDebug ok)
- Diff reviewed: 68bd85b18c9998e8750383e35ffc5f307d318a13..f03bf5d (read in full; zero scope drift across 18 non-ledger files)
- Findings: none

## Log
- created ledger with 4 phases
- user approved goal, isolated branch goal/20261231-security-hardening-non-ux, and execution (Gates A–C)
- delegated phase-0001 to claude (opus, effort: high) via herdr-subagent
- phase-0001 done: IP TLS check, strict pinning and pack limits, with tests; Verify passed
- planner accepted phase-0001 and delegated phase-0002 to claude (opus, effort: high) via herdr-subagent
- phase-0002 escalated: the timeout as planned cuts off uploads that take longer than 60 s
- planner answered phase-0002 escalation with Option A (activity-based 60 s head timeout) and steered sub-ldh-p2; also amended phase-0004 to document the 60 s answer-head limit in docs/WEB-APPS.md
- phase-0002 done: 504 after 60 s without an answer, counted from the last piece of the request, with tests; Verify passed
- planner accepted phase-0002 and delegated phase-0003 to claude (opus, effort: high) via herdr-subagent
- phase-0003 escalated: the planned Upgrade and chunk rules let headers past the 64 KB limit
- planner approved both RequestGuard bypass fixes (Connection: Upgrade, close and rejecting quotes in chunk-size lines) and steered sub-ldh-p3
- phase-0003 done: 128 plain connections at most, 64 KB of headers for each request over HTTP and HTTPS, with tests; Verify passed
- planner accepted phase-0003 and delegated phase-0004 to claude (opus, effort: high) via herdr-subagent
- phase-0004 done: Runner data excluded from transfers (Runner version 3), limits and boundaries documented, DOX pass; Verify passed
- Gate D planner review passed with no findings; status set to awaiting-acceptance
- user accepted goal and chose squash; squashed 20 goal commits into one commit on goal/20261231-security-hardening-non-ux with completed ledger retained
