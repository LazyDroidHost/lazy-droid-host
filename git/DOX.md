# git

## Purpose
A small Go program that gets the newest commit of a branch from any git server, for the app. It also makes and reads SSH keys.

## Ownership
Owns everything under `git/`. The app's side is `../app/src/main/java/io/github/lazydroidhost/app/git/`. `../scripts/build-git.sh` builds it into the app as `libldhgit.so`.

## Local Contracts
- One order as JSON on the standard input, one line of JSON as the answer. `order` and `answer` in `main.go` are the same as `GitOrder` and `GitAnswer` in `GitProgram.kt`: change both. The kinds of errors have their words in `GitSource.kt`.
- Passwords and keys only come in on the input. Never in arguments, files, the environment or error messages.
- A server that nobody vouches for is never talked to before the user has compared its fingerprint, and not even a password goes there. The keys of github.com and gitlab.com in `server.go` are the ones they publish: check them there before changing one.
- With a fingerprint in the order, only that certificate or key is accepted, even if everybody trusts another one. Without one, the certificate has to be for the host in the order, also if that is an IP address.
- A redirect to another server is an error, not something to follow: the password would go there.
- What comes out is a package as in `../docs/SITE-PACKAGE.md` or `../docs/WEB-APPS.md`. The same files always make the same package. The app checks it as it checks a release.
- The limits are those of a release: 500 MB from the server and again for the package, and 20,000 files. A small branch can have the same file many times, so count while packing, and don't trust the sizes that the server gives.
- It only reads. It has no way to push.

## Work Guidance
- Few dependencies: go-git and `golang.org/x/crypto`. Every megabyte is in the app twice, for new and old phones.

## Verification
- In this folder: `test -z "$(gofmt -l .)" && go vet ./... && go test ./...`. The tests start servers of their own, and need `git` and `ssh-keygen`.
- Changes to logins are also tried from the app against a real server, such as Gitea. Never against the owner's.

## Feature Map
- **Orders** — reads what to do, and answers. Start: `main.go`.
- **Servers and logins** — HTTPS and SSH, fingerprints, and what went wrong. Start: `server.go`.
- **Branches** — the newest commit, and its files as one package. Start: `branch.go`.
- **SSH keys** — makes one, or reads one with its passphrase. Start: `keys.go`.

## Child DOX Index
- (none)
