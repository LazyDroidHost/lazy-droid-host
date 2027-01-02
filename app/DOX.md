# app

## Purpose
The Android app. It serves websites and web apps from the phone, installs new versions from GitHub releases or a branch on any git server, and puts them online through Cloudflare Tunnels.

## Ownership
Owns everything under `app/`. The package formats it follows are owned by `../docs/SITE-PACKAGE.md` and `../docs/WEB-APPS.md`, the Runners by `../runner/`, the git program by `../git/`, and the scripts that build it and cloudflared by the root.

Paths below are relative to `src/main/java/io/github/lazydroidhost/app/`, unless they start with `src/`.

## Local Contracts
- Never change the application ID `io.github.lazydroidhost.app` or the signing key: installed apps could no longer update.
- The live website must survive every failure. A version's folder never changes after the install, and switching versions is one step.
- Each website has a port, a web server, a `SiteStore`, a `Deployer` and a tunnel for its temporary address, all under one ID. The ID never changes, and `main` is the website from before there could be several.
- A change to one website never interrupts another. The tunnel for the user's own domain is shared, so it must not depend on the list of websites or their ports.
- The order of the websites is only in the settings. A change of it must not restart or reconnect anything.
- `HostApp.kt` holds the app-wide objects. `HostedSites` creates and removes the parts of a website. A tunnel follows its web server: no server, no tunnel.
- `HostService` follows the settings and opens and closes ports strictly one after the other. Don't do that anywhere else.
- The tunnel token is stored only through `SecretBox.kt`. It never goes into logs, program arguments, or the saved state of a screen.
- Through the API, `PATCH settings` takes a `tunnelToken` only over HTTPS (`caller.https`). Over plain HTTP it's refused with 403, also from `127.0.0.1`, and through Cloudflare with 409, which is checked first. `AdminApiTest.kt` and `AdminServerTest.kt` check that.
- The key of a certificate is stored only through `SecretBox.kt`, and only the app's own screens add or replace one. It never goes into logs, backups, the API, or the saved state of a screen.
- Passwords and private keys for git servers are stored only through `GitSecrets`, apart from the settings, and only the app's own screens take them. They never go into logs, program arguments, backups, the API, or the saved state of a screen. The API shows the servers and their public keys.
- The host of a git server never changes: it's in the name of each repository (`Repo.toString`), and that names the data of web apps. The branch isn't in the name, on purpose.
- A backup with websites from git servers has format 2, so that older apps refuse it. They would look for the same name on GitHub, which can belong to somebody else.
- With HTTPS on, the local network never gets plain HTTP, also not after a mistake or a failure. Only `127.0.0.1` has it.
- Everything that shows or asks for a secret calls `KeepScreenPrivate()` from `ui/PrivateScreen.kt`. It sets `FLAG_SECURE`, which keeps the screen out of screenshots, recordings and the list of recent apps.
- Headers of websites are only set through `web/HeaderRules.kt`. A file `_headers` made for Cloudflare must mean the same here, and a mistake in it never keeps a version from going live. Its patterns need `DOT_MATCHES_ALL`, or a path with a line break (`%0A`) gets around a rule.
- A website's `404.html` is streamed, never read into memory as a whole. It must not be a `ReadChannelContent`: Ktor's PartialContent would turn the 404 into a 206.
- `web/ProxyServer.kt` never hands `Forwarded`, `X-Real-IP`, `True-Client-IP` or a visitor's `X-Forwarded-Host` on to a program, not even from the tunnel. It writes `X-Forwarded-Host` itself, from `Host`. Without the tunnel, it also drops `CF-*` and `X-Forwarded-*`, and writes `X-Forwarded-For` and `X-Forwarded-Proto` itself.
- `web/ProxyServer.kt` asks programs for `Connection: keep-alive`, although it closes each connection after one answer. With `close`, servers such as those of Go and Node don't read the rest of a request that they refuse, and their answer gets lost.
- `web/ProxyServer.kt` ends a request as soon as its visitor leaves, also at the program (`HttpRequestLifecycle`). Without that, a broken connection to a slow stream keeps more than one core busy on Android. A unit test on a computer only shows that the program isn't told, so measure on an emulator after an update of Ktor.
- Who a request comes from is `call.caller` in `web/Caller.kt`. Never read Cloudflare's headers elsewhere: anybody on the local network can send them. `isTunnel` only means "from this phone, without encryption", so other apps on the phone can send them too: never let anybody in because of it.
- Ktor only listens on `127.0.0.1`. Everything from outside comes through `web/PlainFrontend.kt` or `tls/TlsFrontend.kt`, with at most 128 connections each and 64 KB of headers for each request. `web/RequestGuard.kt` has to agree with Ktor on where a request ends, or headers get past the limit: check `HttpLimitsTest.kt` after an update of Ktor.
- Text from cloudflared's log is a contract with one version of cloudflared. When `../scripts/cloudflared-version.txt` changes, check `tunnel/TunnelLog.kt` and its tests against the new log lines.
- Don't restart a tunnel that is connected: a temporary address would change.
- Settings that an older version stored must still be read. `SitesCodec` has the format, and `SettingsTest.kt` the examples.
- Backups that an older version wrote must still be read, forever. `Backup.kt` has the format, and `BackupTest.kt` the examples. The tunnel token never goes into one.
- The app finds its own updates by the tag and the APK's file name, which `../.github/workflows/release.yml` sets.
- The server comes back by itself after an update, a crash or a restart, unless the user stopped it. `shouldRun` in `Settings.kt` decides, and only `Watchdog.revive` acts on it. Don't rely on `BootReceiver` alone: some phones never call it. To test that, disable it with `adb shell pm disable` on a rooted emulator.
- Anything that has to survive a restart of the phone goes through `SettingsStore`, `SiteStore` or `ProblemLog`. Memory is lost whenever Android ends the app.

- What is in a package can be made to do harm, so everything has a limit. `deploy/SitePackage.kt` counts folders like files, up to 20,000 together, and refuses paths with more than 50 parts. `program/ProgramPackage.kt` refuses an `ldh.json` over 256 KB before reading it.
- This app never runs a program from a release itself: it could read the tunnel token. Only a Runner does, see `../runner/DOX.md`.
- The manifest declares `${applicationId}.permission.RUNNER` with the protection level `signature`, and uses it. The Runners ask for it, so never rename it.
- A program is installed only with a valid signature, and only from the key that signed the first version. Without a signature, only if the user allows it for this website, which ends when its repository changes. Only the user can accept another key, by entering the repository again on the phone, the admin page or `ldh`.
- Each web app gets a Runner of its own. Two share one only if the user says so. A web app never changes its Runner: its data is in there.
- The data and settings of a web app are kept under `SiteSettings.dataOf`, never under the name of a repository. Another repository only gets them if the user says that it's the same web app (`keepData`), and then only with the same key. Without an answer, it's another one. A backup never decides that (`HostedSites.restore`), and a repository from which nothing was installed keeps no claim to them (`SiteSettings.withoutTrace`).
- Runners are updated one after the other through `program/UpdateRound.kt`. The app tries each one only once by itself, because each try can stop a web app.
- An update of a web app always has a way back: a copy of the data in the Runner, and `Trial` on disk, written before each step. The phone can go off at any moment, so every step can be done again. Don't delete a copy before the trial is over.
- A web app that works never goes offline because the next version needs a setting. That version waits.
- What the user fills in for a web app is a secret, all of it: encrypted through `EncryptedStorage`, only names in logs, never in a backup. The API and the form never give back what is marked as secret.
- The rules for `settings` and `health` in `ldh.json` are in `program/ProgramSettings.kt` and `program/ProgramPackage.kt`, and again in `webapp.go` of `LazyDroidHost/ldh-cli`. Keep both the same: `src/test/resources/web-app-examples.json` is the same file in both repositories, with a test on each side.
- The signed text in `program/ProgramSignature.kt` is a contract with `webapp.go` of `LazyDroidHost/ldh-cli`. `ProgramPackageTest.kt` checks a signature that `ldh` made.
- `VisitorIds` in `stats/Visitors.kt` only takes complete IPv4 and IPv6 addresses, checked before `InetAddress` sees them: Java would ask the DNS for anything else.
- Statistics never store the address of a visitor, a number made from it, or what follows a `?`. The salt in `SettingsStore` never leaves the phone, and never changes: visitors would count twice.
- Files that `stats/History.kt` wrote must still be read. New fields need a default.
- The logs never say who visited, and never have a token or key in them. What cloudflared says stays out too: it can have whole addresses in it. New settings get a line in `logs/Changes.kt`.
- Files that `logs/Journal.kt` wrote must still be read. New fields need a default.
- What a program prints has a file of its own, apart from the log of its website. What is in it is up to the program.
- Counting and logging must never delay or break an answer, and everything in it that grows with visitors has a limit.
- The admin page and `ldh`, in `LazyDroidHost/ldh-cli`, use the API, and so do other people's programs. Within `v1`, only add to it, and keep `../docs/API.md` in line.
- Everything in the API needs a key. The read-only one can only send a `GET`, so a `GET` must never change anything, and one that could show a secret needs the main key. The API must not change the settings of the admin page, end the app, or give out secrets. It can put the websites to sleep and wake them up, because the admin page stays open meanwhile. `AdminApiTest.kt` checks that.
- The admin page looks like the app on an unfolded phone: the same sections, cards, symbols and words. The colors in `src/main/assets/admin/style.css` and the symbols in `symbols.js` are copies from `../design/`. Change both together: `AdminServerTest.kt` compares them. The font `titles.woff2` is a part of the one in `../design/`, only with the letters of European languages.
- The admin page is plain HTML, CSS and JavaScript without a build step. No cookies, no code or fonts from elsewhere, no inline scripts or styles, and text from outside never becomes HTML.

## Work Guidance
- Text in the app is English, written directly in the Kotlin code. `src/main/res/values/strings.xml` only has what Android itself shows.
- The look comes from `../design/`, which LDH Companion shares: colors for dark and light, symbols, headers, cards and charts. What both apps could use goes there, and only what knows this app stays in `ui/`.
- Everything about the websites is grey while they're asleep. Pass that on to the header, the tiles and the rings. Charts of the past keep their colors.
- A website has its color by its place in the list, everywhere.
- A website's Overview has no settings. It shows how things are, with actions such as "Check now". Switches and fields go under Settings, which may repeat what the Overview shows.

## Verification
- From the repository root: `./gradlew testDebugUnitTest lintDebug assembleDebug`.
- Logic that doesn't need a phone gets a unit test in `src/test/`.
- Changes to the service, the tunnel, permissions or screens are also tried on Android 9 (API 28) and Android 16 (API 36), on emulators or phones.
- Without `src/main/jniLibs/`, the app builds but has no tunnel and no git servers. See `../CONTRIBUTING.md`.

## Feature Map
- **Several websites** — adds, removes and orders websites, and keeps the parts of each together. Start: `site/HostedSites.kt`. Files: `Settings.kt`, `ui/HomeScreen.kt`, `ui/OrderScreen.kt`, `ui/SiteScreen.kt`.
- **Web server** — serves the live version of one website by the rules of the package format, with the headers it asks for. Start: `web/WebServer.kt`. Files: `web/HttpServer.kt`, `web/PlainFrontend.kt`, `web/RequestGuard.kt`, `web/SiteFiles.kt`, `web/HeaderRules.kt`, `web/MimeTypes.kt`, `src/main/assets/welcome/`.
- **Install releases** — finds, downloads, checks, unpacks and activates a release, or refuses it. Start: `deploy/Deployer.kt`. Files: `deploy/`, `site/SiteStore.kt`.
- **Git servers** — logins for private repositories and other servers than GitHub, shared by websites, and a branch as the source of versions. Start: `git/GitServers.kt`. Files: `git/`, `deploy/ReleaseSource.kt`, `deploy/Repo.kt`, `ui/GitCard.kt`, `ui/RepoForm.kt`, `Settings.kt`, `admin/AdminApi.kt`, `src/main/assets/admin/sites.js`, `../git/`, `../docs/GIT.md`.
- **Unsigned web apps** — runs them only where the user allows it. Start: `deploy/Deployer.kt` (`refuseStranger`). Files: `site/HostedSites.kt`, `ui/SiteCard.kt`, `../docs/WEB-APPS.md`.
- **Web apps with a program** — checks the package and its signature, installs Runners, starts programs again when they end, and hands requests on to them. Start: `program/ProgramHost.kt`. Files: `program/`, `web/ProxyServer.kt`, `deploy/Deployer.kt`, `ui/ProgramCard.kt`, `update/ApkInstaller.kt`, `build.gradle.kts`, `../docs/WEB-APPS.md`.
- **Updates of Runners** — by themselves where Android allows it, otherwise with one button for all. Start: `program/UpdateRound.kt`. Files: `program/Runners.kt`, `update/ApkInstaller.kt`, `ui/ProgramCard.kt`, `service/HostService.kt`, `admin/AdminApi.kt`, `src/main/assets/admin/settings.js`.
- **Names and data of websites** — a name of its own, an ID that stays, and what becomes of the data with another or a renamed repository. Start: `Settings.kt` (`SiteSettings`). Files: `site/HostedSites.kt`, `deploy/Deployer.kt`, `deploy/GitHubReleases.kt`, `ui/SiteCard.kt`, `ui/SiteScreen.kt`, `src/main/assets/admin/sites.js`.
- **Settings of web apps** — what a web app wants to know, the form for it, and the encrypted answers. Start: `program/ProgramSettings.kt`. Files: `site/HostedSites.kt`, `ui/AppSettingsCard.kt`, `admin/AdminApi.kt`, `SecretBox.kt`, `src/main/assets/admin/app.js`.
- **Safe updates of web apps** — tries a new version out, and goes back to the old one with its data. Start: `deploy/Deployer.kt`. Files: `program/ProgramHost.kt`, `program/RunnerStarter.kt`, `site/SiteStore.kt`, `../runner/`.
- **Versions and rollback** — keeps three versions on the phone and switches between them. Start: `site/SiteStore.kt`. Files: `deploy/Deployer.kt`, `ui/SiteCard.kt`.
- **HTTPS on the local network** — certificates, own or shared, and encrypted ports for each website and the admin page. Start: `web/HttpServer.kt`. Files: `tls/`, `web/RequestGuard.kt`, `web/Caller.kt`, `service/HostService.kt`, `ui/HttpsCard.kt`, `Settings.kt`, `src/main/assets/admin/sites.js`, `../docs/HTTPS.md`.
- **Public address** — runs cloudflared, follows its log, and reconnects after network changes. Start: `tunnel/CloudflaredTunnel.kt`. Files: `tunnel/`, `ui/DomainCard.kt`, `ui/SiteScreen.kt`.
- **Way to the phone** — shows whether everyone, the local network or only this phone can open the websites, and reminds of a local network without HTTPS. Start: `ui/ConnectScreen.kt`. Files: `ui/DomainCard.kt`, `ui/AdminCard.kt`, `ui/HealthCards.kt` (`PlainAdminCard`), `ui/HomeScreen.kt`, `ui/SiteScreen.kt`.
- **Look** — auto, dark or light, chosen under Settings. Start: `ui/MainActivity.kt`. Files: `HostApp.kt`, `ui/HomeScreen.kt`, `../design/`, `src/main/res/values-night/`.
- **Own-domain steps** — where to get the token, and how to add the route. Start: `ui/DomainGuide.kt`. Files: `ui/DomainCard.kt`, `../docs/OWN-DOMAIN.md`.
- **Keep running** — foreground service with its notification and locks, awake or asleep, the regular checks, the start with the phone, and the battery question. Start: `service/HostService.kt`. Files: `service/Watchdog.kt`, `service/BootReceiver.kt`, `ui/HealthCards.kt`, `src/main/AndroidManifest.xml`.
- **App updates** — finds new versions of the app itself, downloads and checks them, and hands them to Android. Start: `update/AppUpdater.kt`. Files: `update/`, `ui/AppCards.kt`, `service/AppNotice.kt`, `service/BootReceiver.kt`.
- **Backup** — the settings as a file, and back. Start: `Backup.kt`. Files: `ui/BackupCard.kt`, `site/HostedSites.kt`.
- **Admin page and API** — manages the phone from a browser or a program, on its own port, with a key for everything and one that can only read. Start: `admin/AdminApi.kt`. Files: `admin/`, `src/main/assets/admin/` (`app.js` is the frame, then one file for each kind of page), `ui/AdminCard.kt`, `service/HostService.kt`, `../docs/API.md`.
- **Statistics** — counts visits, keeps them by hour, day and month, and measures what the app and each website need. Start: `stats/Statistics.kt`. Files: `stats/`, `web/WebServer.kt`, `service/HostService.kt`, `ui/StatsView.kt`, `../design/`, `../docs/STATISTICS.md`.
- **Logs** — writes down what happens to the app and each website, with every request, and why the app ended. Start: `logs/Logs.kt`. Files: `logs/`, `HostApp.kt`, `service/HostService.kt`, `ui/LogView.kt`, `src/main/assets/admin/log.js`, `../docs/LOGS.md`.
- **Last problems** — remembers what went wrong, and for how long. Start: `ProblemLog.kt`. Files: `HostApp.kt`, `ui/HealthCards.kt`.
- **Private screens** — keeps forms and cards with secrets out of screenshots, recordings and recent apps. Start: `ui/PrivateScreen.kt`. Files: `ui/AdminCard.kt`, `ui/AppSettingsCard.kt`, `ui/DomainCard.kt`, `ui/GitCard.kt`, `ui/HttpsCard.kt`.
- **Settings** — what the user chose, with the token encrypted. Start: `Settings.kt`. Files: `SecretBox.kt`, `ui/HomeScreen.kt`, `ui/SiteScreen.kt`.
- **Screens** — four sections with a menu at the bottom, or at the side on wide screens, and one screen per website with tabs. Start: `ui/AppScreen.kt`. Files: `ui/HomeScreen.kt`, `ui/SiteScreen.kt`, `ui/`, `../design/`.

## Child DOX Index
- (none)
