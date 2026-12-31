# phase-0001 — Fix git IP TLS verification and branch pack limits

- Status: done
- Owner: executor
- Depends on: none
- Goal: Fix IP-address TLS certificate verification (High) in `git/server.go` and enforce 500 MB / 20,000-file disk-write bounds (Medium #6) in `git/branch.go`, with unit tests in `git/git_test.go`.
- Done when: `cd git && test -z "$(gofmt -l .)" && go vet ./... && go test -v ./...` passes with new tests covering IP TLS mismatch/pinning and branch packing byte/file caps.
- Pattern to follow: `git/server.go:93-111`, `git/branch.go:187-241`, `git/git_test.go:200-340`

## Context
Two security findings live in `git/` (read `git/DOX.md` before editing):
1. **High (note 11):** `git/server.go:103` calls `Verify(x509.VerifyOptions{DNSName: state.ServerName, ...})`. For IP-address hosts Go leaves `state.ServerName` empty (no SNI for IPs), so `Verify` skips name matching and accepts any CA-signed cert for any domain — even when a fingerprint is pinned, leaking the git password/token. Decision made by planner:
   - Extract an unexported helper `func (o order) verifyCertificate(certs []*x509.Certificate, roots *x509.CertPool) error` called from `VerifyConnection` with `roots = nil`.
   - If `len(certs) == 0`, return `&failure{other, "The server sent no certificate.", ""}`.
   - If `o.Fingerprint != ""`, check ONLY `o.judge(certificateFingerprint(certs[0]))` (strict pinning — matches `docs/DESIGN.md` "from then on only that one is accepted").
   - Otherwise (`o.Fingerprint == ""`), call `certs[0].Verify(x509.VerifyOptions{DNSName: o.Host, Intermediates: rest, Roots: roots})` (Go's `Verify` checks IP SANs when `DNSName` is an IP literal). If `err == nil`, return `nil`; else return `o.judge(certificateFingerprint(certs[0]))`.
2. **Medium #6 (note 04):** `watchSize` only watches `o.Work`, while `save()` and `writeZip()` write uncompressed data to `o.Target` (outside `o.Work`) with no byte cap, no file-count cap, no context check, and no cleanup of `target` on failure. Decision made by planner:
   - Use package-level `var maxBytes int64 = 500 << 20` and `var maxFiles = 20_000` (so tests can restore via `t.Cleanup` without writing 500 MB) and a small `limitWriter` struct wrapping `out` that checks `ctx.Err()` and caps total written bytes to `maxBytes` (returning `&failure{badContent, "The branch is larger than 500 MB.", ""}`).
   - Pass `ctx` from `fetch` into `pack(ctx, tree, o.Target)`, `save(ctx, file, target)`, and `writeZip(ctx, tree, target)`.
   - In `save`, fast-fail if `file.Size > maxBytes` AND copy through `limitWriter` (never trust metadata alone).
   - In `writeZip`, count files (`files++`; if `files > maxFiles`, return `&failure{badContent, "The branch has more than 20,000 files.", ""}`) and write the zip through `limitWriter` so total bytes on disk (including zip headers and central directory) can never exceed `maxBytes`.
   - On any error in `save` or `writeZip`, close `out` first and call `os.Remove(target)` so no partial bomb file remains.

## Scope
- In: `git/server.go`, `git/branch.go`, `git/git_test.go`
- Out: `app/`, `runner/`, `docs/`, `git/keys.go`, `git/main.go`, `git/go.mod`, `git/go.sum`

## Sub-tasks
1. [done] Fix TLS certificate verification in `git/server.go` using `verifyCertificate(certs, roots)` with strict pinning when `o.Fingerprint != ""` and `DNSName: o.Host` when unpinned — done when: `git/server.go` compiles and existing `TestHTTPS` passes.
2. [done] Enforce `maxBytes`, `maxFiles`, context checks, and partial-file removal in `save()` and `writeZip()` in `git/branch.go` via `limitWriter` — done when: `git/branch.go` compiles and `TestContent` / `TestSamePackageForSameFiles` pass.
3. [done] Add unit tests in `git/git_test.go` covering: (a) IP address (`127.0.0.1`) with a CA-trusted cert for `attacker.example` refused with `unknownServer` when unpinned and `changedServer` when pinned, verifying the server never receives the password; (b) CA-trusted cert with matching IP SAN `127.0.0.1` accepted when unpinned, and refused with `changedServer` when another fingerprint is pinned; (c) `save()` and `writeZip()` rejecting oversized output (including a deduplicated-tree bomb referencing one blob repeatedly) and >`maxFiles` entries with `badContent` and removing `target` on failure — done when: all new and existing Go tests pass.

## Verify
```sh
cd git && test -z "$(gofmt -l .)" && go vet ./... && go test -v ./...
```

## Escalate when
- Any existing test in `git/git_test.go` fails unexpectedly due to the new verification or packing rules → stop, set `Status: needs-human — reason: <test name and failure>`
- A change appears needed in `app/` or `git/main.go` → stop, set `Status: needs-human — reason: <why out-of-scope file is needed>`

## Log
- (append-only, one line per event)
- sub-task 1: added `verifyCertificate(certs, roots)` to `git/server.go`; `VerifyConnection` calls it with the system roots
- sub-task 2: added `limitWriter`, `create`, `maxBytes` and `maxFiles` to `git/branch.go`; `ctx` goes from `fetch` through `pack` to `save` and `writeZip`
- sub-task 3: added `TestTrustedCertificateForAnotherName`, `TestTrustedCertificateForThisAddress`, `TestSaveLimits` and `TestZipLimits` to `git/git_test.go`
- phase verified and closed; `git/DOX.md` left for phase-0004, which has it in scope

## Evidence
- (append-only: command → observed result)
- sub-task 1: `go build -o /dev/null . && go test -count=1 -run TestHTTPS -v .` → `--- PASS: TestHTTPS (0.27s)`, ok
- sub-task 2: `go vet . && go test -count=1 -run 'TestContent|TestSamePackageForSameFiles' -v .` → `--- PASS: TestContent (0.61s)`, `--- PASS: TestSamePackageForSameFiles (0.23s)`, ok
- sub-task 3: `go test -count=3 -race ./...` in `git/` → ok
- sub-task 3: six regressions put into a scratch copy, one at a time (no host name, pin not strict, no byte cap, no file cap, no removal, no context check) → the new tests failed for each one
- Verify: `cd git && test -z "$(gofmt -l .)" && go vet ./... && go test -count=1 -v ./...` → exit 0, all 10 tests PASS, `ok github.com/LazyDroidHost/lazy-droid-host/git 2.887s`
