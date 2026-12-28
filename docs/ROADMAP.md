# Roadmap

Only test builds are out so far. Versions are in order, without dates.

## v0.1: static sites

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

8. **Manage it from elsewhere** (done). An [admin page](ADMIN.md) in the browser, an [API](API.md), and `ldh` for the
   command line.
9. **See what happens** (done). [Statistics](STATISTICS.md) about visits, and about what the app and each website need.
10. **Know what happened** (done). [Logs](LOGS.md) of the app and of each website.

**Done when** the [demo site](https://github.com/LazyDroidHost/lazy-droid-hosting-demo) runs on a spare phone
for 7 days, and in that time:

- [ ] passes all of the demo's host checks through the tunnel
- [ ] installs 3 new releases without being touched
- [ ] refuses a deliberately broken release and stays online
- [ ] comes back by itself after a restart of the phone
- [ ] comes back by itself after the Wi-Fi drops

**Not in v0.1:** server code, private repositories, building on the phone, Google Play.

## v0.2: private sites

- Private repositories, with a read-only GitHub token
- A reusable GitHub Action that builds the site package

## v0.3: signed releases

- Releases signed in GitHub Actions, with the public key pinned on the phone

A checksum can't help when the repository itself is taken over. That has to be solved before the phone runs
programs from a release.

## v0.4: server code

- The runner app, for Go and Rust programs built for Android
- Environment variables, logs, and a health check with automatic rollback

This depends on a test on real phones: see [Server code, later](DESIGN.md#server-code-later).

## Later, if people ask

- Node.js, then Python
