# Roadmap

Only test builds are out so far. Versions are in order, without dates.

## v1.0: websites and web apps

Its test versions were called v0.1. The first release candidate is `v1.0.0-rc.1`.

**Goal:** paste `owner/repo` and a tunnel token, and the site is online. Publish a release, and the phone
updates itself.

1. **App skeleton** (done). Project, CI with a debug APK, and signed releases from a tag.
2. **Serve a folder** (done). Web server and foreground service, following the
   [serving rules](SITE-PACKAGE.md#how-files-are-served).
3. **Install releases** (done). Check, download, verify, unpack, switch. Keep three versions, with rollback.
4. **Go public** (done). Cloudflare Tunnel with your own domain or a temporary address.
5. **Run unattended** (done). Start at boot, survive network changes, show the
   live version, the last check and the last error.
6. **Several websites** (done). Each has its own repository, versions, port and temporary address, and can be opened
   to the local network by itself. One tunnel for your own domain leads to all of them.
7. **Ship it** (done). A [setup guide](GETTING-STARTED.md), updates of the app itself, and a backup of the settings.

8. **Manage it from elsewhere** (done). An [admin page](ADMIN.md) in the browser, an [API](API.md), `ldh` for the
   command line, and an [app](https://github.com/LazyDroidHost/ldh-companion) for another Android device.
9. **See what happens** (done). [Statistics](STATISTICS.md) about visits, and about what the app and each website need.
10. **Know what happened** (done). [Logs](LOGS.md) of the app and of each website.
11. **Web apps with a program** (in testing). [Go and Rust](WEB-APPS.md), signed, and each in a Runner of its own.
12. **Web apps, the rest** (in testing). [Settings](WEB-APPS.md#its-settings) that the user fills in, updates that
    [undo themselves](WEB-APPS.md#if-an-update-doesnt-work) if they don't work, and WebSockets.

13. **HTTPS on your own network** (done). [Certificates](HTTPS.md) for each website and the admin page, their own or a shared one.

**Done when** the [demo site](https://github.com/LazyDroidHost/demo-static-generic) runs on a spare phone, and:

- [x] passes all of the demo's host checks through the tunnel
- [x] installs 3 new releases without being touched
- [x] refuses a deliberately broken release and stays online
- [x] comes back by itself after a restart of the phone, once it's unlocked
- [x] updates itself from a test version to a full one
- [x] comes back by itself after the Wi-Fi drops: it went on over mobile data, and then back to Wi-Fi

This was planned as a test over 7 days. Instead, the steps ran on the evening of 2026-12-28, on a phone with Android 9. The next
morning, after 9½ hours, all checks passed again, and the log had no restart and no time offline since the last step. The
Wi-Fi test followed that morning. A longer run is still to come: only that shows whether the app slowly needs more memory.

**Not in v1.0:** private repositories, building on the phone, Google Play.

## v1.1: private sites

- Private repositories, with a read-only GitHub token
- A reusable GitHub Action that builds the site package

## Later, if people ask

- Node.js, then Python
