# Design

The decisions behind LazyDroidHost, and the reasons. Most of it isn't built yet; the
[roadmap](ROADMAP.md) shows how far it is.

## The idea

**A GitHub release is the deployment.** The build happens in GitHub Actions, and the phone installs the
finished result. That gives us:

- **No build tools on the phone.** It downloads a zip and serves it.
- **No inbound deploy requests.** The phone asks GitHub; nothing asks the phone. There is no deploy token
  to leak and no admin page to protect.
- **Rollback for free.** Each version is a complete folder that never changes, so going back is a switch.

## Parts

```mermaid
flowchart LR
    gh[GitHub release<br/>site.zip] -->|download| dep
    subgraph phone[Android app]
        dep[Deployer] --> store[(Versions<br/>on disk)]
        store --> web[Web server<br/>127.0.0.1]
        web --- cfd[cloudflared]
        svc[Foreground service] -.keeps alive.- web & cfd
    end
    cfd -->|connects out| cf[Cloudflare]
    visitor[Visitor] --> cf
```

| Part | Notes |
| --- | --- |
| Web server | Ktor with the CIO engine, inside the app. Listens on `127.0.0.1:8090` by default, or on the local network if turned on |
| Tunnel | cloudflared, built from source and shipped in the APK, run as a child process |
| Deployer | Finds, downloads, checks and unpacks releases, and switches versions |
| Service | Foreground service with wake and Wi-Fi locks; starts at boot |
| Updater | Updates the app itself from this repository's releases |

The tunnel, service, updater and backup code starts as a copy from
[SMS Gateway for Android](https://github.com/jpbaking/sms-gateway-android), where it already runs. It becomes
a shared library only once both apps have shipped with it, because until then we don't know which parts
are really common.

Until the first site is installed, the web server shows a welcome page that ships with the app.

## Finding new releases

GitHub's API allows 60 requests per hour without a login, counted per IP address. On mobile data many
phones share one address, so polling the API is not reliable.

The app instead requests `https://github.com/<owner>/<repo>/releases/latest` without following the
redirect. The redirect's address ends in the newest tag. Only when the tag is new does it call the API,
for the file's SHA-256. If the API refuses, `SHA256SUMS.txt` has the same information.

The default is one check every 15 minutes, plus a **Check now** button.

## Installing a version

1. Download `site.zip` to a temporary file and compare its SHA-256.
2. Unpack it into a new folder, within the [limits](SITE-PACKAGE.md#the-zip). Refuse it if any path leaves
   that folder.
3. Check that `index.html` is there.
4. Point the web server at the new folder, in one step.
5. Delete the oldest version beyond the last three, but never the one that is online.

The server has to be running for the regular checks.

If a step fails, the old version stays online and the app shows why. It remembers the failed version by
tag **and** checksum, so it doesn't retry it forever, but does pick up a corrected file under the same tag.

The app also remembers which release it installed last, apart from which version is online. That way a rollback
stays: the next check only installs something newer. If you delete a release on GitHub, the one before it is the
latest again, and the phone goes back to it.

Folders are kept per site from the start (`sites/<id>/<version>/`), so several sites can come later without
moving anything.

## Public access

- **Your own domain:** a Cloudflare Tunnel token, and a hostname that points to the app's port. The app learns the
  hostname from Cloudflare, so nobody has to type it, and warns if it points to another port. The token is stored
  encrypted with a key from the Android Keystore.
- **Try it out:** a temporary `trycloudflare.com` address with no account. SMS Gateway dropped these because
  exposing an SMS API by accident is dangerous. For a public website, being public is the purpose.
  Some ad and malware blocklists block these addresses, because they are also abused.

Later, several sites are told apart by hostname and not by path, because a path prefix breaks links that
start with `/`.

## Left alone in a drawer

- **After a restart of the phone** or an update of the app, the server starts again, but only if it was on before.
  On a phone with a screen lock, Android holds this back until the first unlock, because the app's storage is
  encrypted until then. Starting earlier would mean keeping the tunnel token outside of that encryption.
- **Battery saving:** the app asks to be left out of it. Some manufacturers have settings of their own on top,
  which an app can't read.
- **Last problems:** the app remembers the last ten, with when they started and how long they took. Interruptions
  under 30 seconds are left out, because every change of network causes one.

## Server code, later

Programs that a site needs to run bring two problems:

**Android doesn't run downloaded programs.** Since Android 10, an app can only run programs that came in its
APK. Termux works around this by starting programs through Android's own linker. We have to prove on real
phones that this works for Go and Rust programs before we promise it.

**A program started by the app has the app's rights**, including access to the tunnel token. So server code
runs in a second app, the *runner*, which Android keeps apart from the main one. The main app forwards
requests to it on the phone itself.

| Runtime | Plan |
| --- | --- |
| Go and Rust programs | First. Nothing extra to ship |
| Node.js | Second, for apps bundled into plain JavaScript. Needs a maintained Node.js build for Android; the best-known one, nodejs-mobile, last released in October 2024 |
| Python | Possible. Python has official Android builds, but they have to be embedded in an app |
| Java | Not planned. Android can't run normal JAR files, and a full JDK needs a Linux environment |

## Android versions

- **Minimum: Android 9** (API 28), like SMS Gateway. Server code will need Android 10.
- **Target: Android 16** (API 36). From target 37, apps need an extra permission for the local network.
- **Not on Google Play.** A foreground service like this is hard to get approved there, and the runner breaks
  its rule against downloaded code.
- **Developer verification.** Google starts rolling it out worldwide in January 2027. The app has to be
  registered, or people need extra steps to install it.
