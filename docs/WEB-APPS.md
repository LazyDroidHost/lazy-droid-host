# Web apps with a program

LazyDroidHost can also run **web apps written in Go or Rust**: with a login, a database, or anything else that plain files
can't do. A release then has an `ldh-app.zip` instead of a `site.zip`.

- **You want to use one?** Start with [On the phone](#on-the-phone).
- **You want to make one, or bring one that you have?** [Bring your own](BRING-YOUR-OWN.md) says if it fits and what to change.
  [Making one](#making-one) has every rule.

The [demo web app](https://github.com/LazyDroidHost/demo-webapp-generic) has all of this ready to copy: a small
Go program with a database, and the workflow that builds, packs and signs it.

## On the phone

1. **Add a website** with the repository, as usual.
2. LazyDroidHost sees that it's a web app, and asks you to **install Runner 1**. Android asks if that's okay.
3. Some web apps then ask for **settings**, such as your e-mail address or a password. Fill them in and tap **Save**.
4. The web app starts. Everything else works as for a website: port, own domain, temporary address, local network,
   statistics and logs.

What the program prints is under **Log** > **Printed by the program**, or with `ldh logs blog --output`.

If the program ends, it starts again by itself: after a second at first, then after longer and longer breaks, up to
5 minutes.

### Its settings

- They're under **Settings** > **Settings of the web app**, on the admin page, and with `ldh app-settings blog`.
- They're encrypted on the phone. **Secrets are never shown again**, only replaced.
- Some secrets nobody has to know, for example the key for the logins of its users. The phone makes them up by itself.
- When you save, the web app starts again. Its data stays.
- They aren't in a [backup](GETTING-STARTED.md#move-to-another-phone).

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/web-app-dark.webp"><img src="../site/img/web-app-light.webp" alt="The settings of a web app: a headline, a color to choose, and a password." width="250" height="551" loading="lazy"></picture>
</p>

### If an update doesn't work

A new version of a web app has to prove itself:

1. The old version ends, and the phone makes **a copy of its data**.
2. The new version starts. It has a minute to say that all is well.
3. It's watched for another minute, while visitors already use it.
4. If all goes well, it stays, and the copy is deleted. If not, **the old version comes back, with its data as it was**.

The phone doesn't try that release again by itself. To do that anyway, tap **Check now** with "Install automatically", or
**Install** with "Ask first".

- **What visitors store while a bad version is watched is lost** when the old one comes back.
- The copy needs as much space as the data. If there isn't enough, the old version stays.
- If a new version asks for a setting that the old one didn't have, **the old one stays online** until you have filled it in.
- Going back by hand while the new version is still being watched also brings the data back. Later, only the version changes.

### What a Runner is

A program can do everything that the app which started it can do. Inside of LazyDroidHost, a web app with a security hole could
give away your tunnel token. So web apps run in small apps of their own, the **Runners**. Android keeps those apart from
LazyDroidHost, from the rest of the phone, and from each other.

- **Each web app gets its own Runner.** There are five. They're part of LazyDroidHost, so nothing is downloaded.
- **Two web apps can share one**, for example if all five are taken. Then they can read and change each other's data, and read
  each other's settings, also the secret ones. Only do that with web apps you trust.
- **A web app keeps its Runner**, because its data is in there. For another one, remove the web app and add it again. That
  deletes its data.
- **Don't uninstall a Runner that is in use.** Android deletes the data in it.
- **Runners get updates too**, now and then. A new one comes inside of an update of LazyDroidHost.
  - **On Android 12 and newer**, that happens by itself, once you have allowed LazyDroidHost to install apps.
  - **On Android 11 and older**, Android asks for each one. A card at the top of **Websites** says so, and a notification. Tap **Update all Runners** there,
    and then **Install** for each one that Android asks about.
  - Each web app is offline for a few seconds. Its data stays. You find the versions under **Settings > Runners**.
- A Runner may only use the network. It can't see your photos, contacts or messages.

**A Runner keeps files apart, not the network.** A web app can reach your home network like any device in it. And every app on the
phone, also another web app, can open your web apps directly at `127.0.0.1`, the address that a phone has for itself. That way
goes around HTTPS, the switch for the local network, and Cloudflare Access, which is a login that Cloudflare puts in front of a website.

- **A private web app needs a login of its own.** It can't rely on being open only to this phone.
- **With Cloudflare Access in front of it, the web app should also check the pass** that Cloudflare sends along with each request,
  in the header `Cf-Access-Jwt-Assertion`. Cloudflare signs it, so nobody else can make one, and
  [Cloudflare's guide](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/authorization-cookie/validating-json/)
  says how to check it. Other headers, such as the one with the visitor's e-mail address, can be made up by any app on the phone.

### Its data

- **LazyDroidHost never changes the data**, except to [put it back](#if-an-update-doesnt-work) after an update that didn't work.
  If you go back to an older version later, that one has to get along with what the newer one has stored.
- Removing the web app deletes its data.
- The data belongs to the website on your phone, not to the name of its repository. See [Another repository](#another-repository).
- The data isn't in a [backup](GETTING-STARTED.md#move-to-another-phone), which only has your settings. If you can't lose
  it, the web app needs a way to download it.

### Another repository

If you change the repository of a web app under **Settings**, LazyDroidHost asks whether it's still the same web app:

- **Same web app, keep its data**: it only has a new name or a new place. It goes on with everything it has stored and with its settings, also the
  secret ones. It has to be signed with the same key as before. If the makers have a new key too, enter the repository a second time. **That
  hands all of it to whoever has the new key**, so ask them first.
- **Another one, start empty**: it gets nothing from the one before. That one's data stays on the phone until you remove the website.
- **Go on with its own data from before**: only if you go back to a repository that this website had already.

**If the repository was renamed on GitHub**, the website says so. Tap **Use the new name**, and everything goes on as before. Until then, a web app
stays at its version, because the next one is signed for the new name.

You can also give each website **a name of your own** under **Settings**. It's only for you: visitors don't see it, and nothing depends on it.
The **ID** below it [never changes](GETTING-STARTED.md#5-use-your-own-website).

### Whom you trust

A web app from somebody else runs on your phone and in your network, with a wall around it. **Only add repositories of
people you trust.**

LazyDroidHost remembers the key that signed the first version, and **refuses updates that are signed with another one**. So
somebody who gets into the repository can't put their own program on your phone. If the makers really have a new key, enter the
repository again under **Settings**. Ask them first.

### Without a signature

A signature proves that a new version comes from the same makers as the first one. Without one, LazyDroidHost doesn't install a
web app, unless you allow it. When a release has no signature, the website says so. Then open its **Settings**, and turn on **Allow
unsigned releases**. That's handy for trying out a web app of your own.

- **It's only for this repository**, and off again if you enter another one.
- **Whoever can publish a release there can run a program on your phone**, also somebody who has broken into the GitHub account.
  The [Runner](#what-a-runner-is) still keeps it away from the rest of the phone.
- If one version was signed, a later one with **another** key is still refused. One without a signature isn't.
- Everything else stays the same: the download is checked, and a bad update [undoes itself](#if-an-update-doesnt-work).

## Making one

**In short:** a Go or Rust program that listens on `HOST` and `PORT`, keeps its data in `LDH_DATA`, and is built for Android. `ldh`
packs it with an `ldh.json` and signs it, and both files go into a GitHub release, or into [a branch](GIT.md) of a private repository.

### 1. What the program has to do

- **Listen on `HOST` and `PORT`.** Both are environment variables, which are named values that a program gets when it starts.
  Within a minute, the port has to be open.
- **Store everything in the folder `LDH_DATA`.** It also starts in there. All other folders can be gone after an update.
- **Get its settings** from the [form in LazyDroidHost](#settings), which it finds as environment variables. Or ask for them when
  it's opened the first time. Then protect that first time: until somebody has set a password, whoever opens it first can do it.
- **Say how it is**, at a [health page](#a-health-page). That's optional, but without it nobody notices a new version that runs
  and doesn't work.

| Variable | What is in it |
| --- | --- |
| `HOST`, `PORT` | Where to listen: `127.0.0.1` and a port that changes with every start |
| `LDH_DATA` | The folder for its data. Also `HOME` |
| `LDH_APP` | The folder with the files from the package |
| `LDH_VERSION` | The tag of the release |
| `TMPDIR` | A folder for temporary files, emptied with every start |
| `TZ` | The phone's time zone, such as `Asia/Manila` |

This is a whole web app in Go. It shows what is in a file, says that all is well, and ends cleanly:

```go
package main

import (
	"context"
	"log"
	"net/http"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"
)

func main() {
	file := filepath.Join(os.Getenv("LDH_DATA"), "note.txt")
	http.HandleFunc("GET /healthz", func(w http.ResponseWriter, r *http.Request) { w.Write([]byte("ok")) })
	http.HandleFunc("GET /{$}", func(w http.ResponseWriter, r *http.Request) { http.ServeFile(w, r, file) })

	stopped, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM, os.Interrupt)
	defer stop()
	done := make(chan struct{})
	server := &http.Server{Addr: os.Getenv("HOST") + ":" + os.Getenv("PORT")}
	go func() {
		<-stopped.Done()
		soon, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		server.Shutdown(soon) // Lets open requests finish.
		close(done)
	}()
	if err := server.ListenAndServe(); err != http.ErrServerClosed {
		log.Fatal(err) // What it prints is in the log of the web app.
	}
	<-done
	// Close the database here.
}
```

**When it has to stop**, the program gets the signal `SIGTERM`, and has 10 seconds to close its database.

**It can't start other programs from the package**, such as `ffmpeg`. Android forbids that since version 10.

**Who is visiting:** requests come from LazyDroidHost, with these headers from Cloudflare or from LazyDroidHost itself:
`X-Forwarded-For` has the visitor's address, and `X-Forwarded-Proto` says `https` or `http`. `Host` and `X-Forwarded-Host` are the
address that the visitor opened. What the web app does with that is
up to it. LazyDroidHost's own logs and statistics [don't store who visited](LOGS.md#privacy).

Through Cloudflare, there is also `CF-Connecting-IP`, with only the visitor's address. Use that one if it's there: a visitor can send an
`X-Forwarded-For` too, and Cloudflare only adds the real address at its end. On the local network, LazyDroidHost removes what visitors send
under these names, and writes `X-Forwarded-For` itself. `Forwarded`, `X-Real-IP` and `True-Client-IP` never reach the program, because
visitors could make them up. Other apps on the phone can still [open the program's port directly](#what-a-runner-is), and send any header.

**Live connections:** WebSockets work, and so do streams from the web app to the browser ("server-sent events"). Both end when the
web app starts again, so the page has to connect again by itself.

**Time to answer:** once a request has arrived, the web app has 60 seconds to begin its answer, with the status and the headers.
Otherwise the visitor gets the error `504`. After that, a stream or a WebSocket can stay open as long as it likes.

**When a visitor leaves** before the answer is complete, LazyDroidHost closes its connection to the program at once. Many servers, such as
Go's, then tell your code to stop. Work that has to be finished in any case shouldn't depend on that request.

### 2. Build it for Android

A program for Linux doesn't start on a phone. Both languages need the
[Android NDK](https://developer.android.com/ndk/downloads), which GitHub's Ubuntu machines already have.

**Go:**

```sh
CGO_ENABLED=1 GOOS=android GOARCH=arm64 \
CC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android28-clang" \
go build -trimpath -ldflags "-s -w" -o build/bin/arm64-v8a/server .
```

Don't leave out `CGO_ENABLED=1`: the program would start, but couldn't look up names such as `github.com`.

**Rust:**

```sh
rustup target add aarch64-linux-android
NDK="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK/aarch64-linux-android28-clang" \
CC_aarch64_linux_android="$NDK/aarch64-linux-android28-clang" AR_aarch64_linux_android="$NDK/llvm-ar" \
cargo build --release --target aarch64-linux-android
```

SQLite works in both, for example with `modernc.org/sqlite` or `rusqlite` (with its feature `bundled`).

On Android 10 and newer, the program can't find out where its own file is: it only sees Android's loader. Use `LDH_APP` instead.

**No NDK on your computer?** Let GitHub build the release, with the [workflow below](#a-workflow-to-copy). To only check the
package, Go can do [without it](BRING-YOUR-OWN.md#check-it-before-you-publish).

### 3. Pack it

Put the program and the files it needs into a folder, with an `ldh.json` at the top:

```json
{
  "name": "Guestbook",
  "program": "bin/{abi}/server",
  "health": "/healthz"
}
```

| Field | What it does |
| --- | --- |
| `program` | Where the program is in the folder. The phone puts its own kind of processor in the place of `{abi}`: `arm64-v8a` for almost all phones, or `armeabi-v7a` for many from before 2018 |
| `name` | What the web app is called. You can leave it out |
| `health` | The [health page](#a-health-page). You can leave it out |
| `settings` | What the user [fills in](#settings). You can leave it out |

#### Settings

What the user should fill in goes into `ldh.json` too:

```json
{
  "program": "bin/{abi}/server",
  "health": "/healthz",
  "settings": [
    { "name": "ADMIN_MAIL", "label": "Your e-mail address", "help": "Gets a message when somebody signs up.", "required": true },
    { "name": "SMTP_PASSWORD", "label": "Password of the mail server", "secret": true },
    { "name": "SMTP_PORT", "label": "Port of the mail server", "type": "number", "default": 587 },
    { "name": "SIGN_UP", "label": "Anybody can sign up", "type": "switch" },
    { "name": "COLORS", "label": "Colors", "type": "choice", "choices": ["light", "dark"], "default": "dark" },
    { "name": "SESSION_KEY", "label": "Key for the logins", "generate": true }
  ]
}
```

| Field | What it does |
| --- | --- |
| `name` | The environment variable: capital letters, digits and `_`. Not one from the table above, and none that starts with `LDH_`, `LD_` or `ANDROID_` |
| `label`, `help` | What the user reads |
| `type` | `text`, if there is none. Or `number`, `switch` (the program gets `true` or `false`), or `choice` with `choices` |
| `default` | Used until the user fills in something else |
| `required` | The web app doesn't start without it |
| `secret` | A password field, and never shown again. Only for text, and without a default |
| `generate` | The phone makes up a secret with 64 letters and digits. The user doesn't have to do anything, but can type another one, for example from an older phone |

**`secret` or `generate`?** A password that people type is `secret`. A key that only the program needs is `generate`: nobody gets to see that one.

There can be up to 50 settings, and each value can have up to 10,000 characters.

**What isn't filled in and has no default isn't there** for the program. Only a `switch` is always there.

**Ask for little.** An update with a new `required` setting only goes live once somebody has filled it in. A default is friendlier.

#### A health page

With `"health": "/healthz"`, LazyDroidHost opens this page of a new version every few seconds, during its
[first minute](#if-an-update-doesnt-work). It has to answer with a status from 200 to 399. Check there what the web app can't do
without, for example its database, but not other servers: if one of those is down, that's no reason to go back.

#### Pack it with ldh

Let [`ldh`](ADMIN.md#the-command-line) check and pack it:

```sh
ldh pack build        # makes ldh-app.zip
```

It finds what a phone would refuse, for example a program that isn't built for Android or a typing mistake in `ldh.json`. It also
stops if the name of a file looks like a secret or a key, such as `.env` or `server.pem`: everybody can download a release. The zip follows the same
[rules](SITE-PACKAGE.md#the-zip) as a `site.zip`, only with `ldh.json` instead of `index.html`.

**For old phones too:** build the program for `armeabi-v7a` as well, and put it into `build/bin/armeabi-v7a/`. The
[workflow below](#a-workflow-to-copy) does that. Without it, old phones say that they need it.

### 4. Sign it

You can try a web app out [without a signature](#without-a-signature). Sign it before others use it: they'd have to switch off a
protection otherwise.

Once, create a key:

```sh
ldh new-key
```

It says where the key is. **Keep a copy in a safe place.** Without it, phones refuse your next version. Whoever has it can
publish web apps in your name.

Then sign each package for its release:

```sh
ldh sign ldh-app.zip me/guestbook v1.0.0        # makes ldh-app.zip.sig
```

A signature is only good for this file, this repository and this version. On a [git server](GIT.md#a-web-app-with-a-program), the version is
the commit message.

**Think twice before you rename the repository.** The next version is signed for the new name, so phones with the old one refuse it. Nothing breaks: the
version before goes on. On GitHub, phones notice the new name and offer it, and with one tap, the web app goes on with its data. But somebody has
to do that on every phone. Always sign with the same key, and never give the old name to another repository: then GitHub no longer leads to the new one.

**Where should the key live?**

| | Good | Bad |
| --- | --- | --- |
| **On your computer** | Protects your users even if somebody takes over your GitHub account | You sign each release by hand |
| **In a GitHub secret** | Releases are automatic | Somebody with your GitHub account can publish too |

For a GitHub secret, put the whole text of the file into the secret `LDH_SIGNING_KEY`, and give it to `ldh sign` as an environment
variable. The demo's workflow does that.

### 5. Publish it

The release needs both files: **`ldh-app.zip`** and **`ldh-app.zip.sig`**. As with a website, it has to be the latest full
release.

To sign on your computer, let the workflow publish only the `ldh-app.zip`. Phones wait until there is a signature:

```sh
gh release download v1.0.0 --repo me/guestbook --pattern ldh-app.zip
ldh sign ldh-app.zip me/guestbook v1.0.0
gh release upload v1.0.0 ldh-app.zip.sig --repo me/guestbook
```

#### A workflow to copy

Save it as `.github/workflows/release.yml`. It's for Go, and signs with the secret `LDH_SIGNING_KEY`. Your `ldh.json` is at the top of
the repository, with `"program": "bin/{abi}/server"`.

```yaml
name: Release

on:
  push:
    tags: ["v*"]

permissions:
  contents: write

jobs:
  release:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-go@v7
        with:
          go-version-file: go.mod
      - name: Build it for new and old phones
        run: |
          clang="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
          export CGO_ENABLED=1 GOOS=android
          GOARCH=arm64 CC="$clang/aarch64-linux-android28-clang" \
            go build -trimpath -ldflags "-s -w" -o build/bin/arm64-v8a/server .
          GOARCH=arm GOARM=7 CC="$clang/armv7a-linux-androideabi28-clang" \
            go build -trimpath -ldflags "-s -w" -o build/bin/armeabi-v7a/server .
          cp ldh.json build/
      - name: Get ldh
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          # This program gets your signing key, so take exactly this one. For a newer ldh, change the version and the checksum together.
          gh release download v1.2.0 --repo LazyDroidHost/ldh-cli --pattern ldh-linux-amd64 --dir tools
          echo "8af9a4fc675ed4f218f813682f85594cc2781abec1b53abea9c0cfe18c8afded  tools/ldh-linux-amd64" | sha256sum --check
          chmod +x tools/ldh-linux-amd64
      - name: Pack and sign it
        env:
          LDH_SIGNING_KEY: ${{ secrets.LDH_SIGNING_KEY }}
        run: |
          tools/ldh-linux-amd64 pack build
          tools/ldh-linux-amd64 sign ldh-app.zip "$GITHUB_REPOSITORY" "$GITHUB_REF_NAME"
      - name: Publish the release
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          flags=(--verify-tag --generate-notes)
          # v1.0.0 is a full release. Phones skip pre-releases such as v1.0.0-beta.1.
          case "$GITHUB_REF_NAME" in *-*) flags+=(--prerelease) ;; esac
          gh release create "$GITHUB_REF_NAME" ldh-app.zip ldh-app.zip.sig "${flags[@]}"
```

**A newer `ldh`?** The checksum is a fingerprint of the file: with any other file, the workflow stops. The one for each version is in
`SHA256SUMS.txt` of [its release](https://github.com/LazyDroidHost/ldh-cli/releases). Before you change the checksum, download the file and check its
attestation, which is GitHub's proof of where it was built: `gh attestation verify ldh-linux-amd64 --repo LazyDroidHost/ldh-cli`.

**Without a signature?** Leave out the line with `sign` and the `env` above it, and `ldh-app.zip.sig` at the end. To
[sign on your computer](#5-publish-it), do the same and add the signature afterwards. With the line but without the secret, the workflow stops
before it publishes anything.

For Rust, change the build step as in [step 2](#2-build-it-for-android), and copy the program to the same places. For old phones, that
is the target `armv7-linux-androideabi`.

## If it doesn't work

| What you see | What to do |
| --- | --- |
| "Its program isn't built for Android" | Build it as in [step 2](#2-build-it-for-android) |
| "This phone needs armeabi-v7a" | It's an old phone. Add a program for it, see [step 3](#3-pack-it) |
| "has no signature yet" | The release needs an `ldh-app.zip.sig`, see [step 4](#4-sign-it). Or allow [unsigned releases](#without-a-signature) |
| "signed with another key" | See [Whom you trust](#whom-you-trust) |
| "didn't open the port in PORT" | The program has to listen on `HOST` and `PORT`, not on a fixed port |
| "can't go live yet", "can't start yet" | Fill in the [settings of the web app](#its-settings) |
| "didn't work, so v1.0.0 is back" | See [If an update doesn't work](#if-an-update-doesnt-work). The reason is behind it, and what the program printed is under **Log** |
| "has to wait. Runner 1 needs an update first" | Open the web app in LazyDroidHost on the phone, and tap **Update Runner 1**, or **Update all Runners**. Only phones with Android 11 or older ask for that |
| "ended with the error code 1" | Look at what the program printed, under **Log** |
| It can't reach other servers by name | In Go, build with `CGO_ENABLED=1` |
