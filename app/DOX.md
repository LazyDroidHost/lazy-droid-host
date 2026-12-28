# app

## Purpose
The Android app. It serves a static website from the phone, installs new versions from GitHub releases, and puts the site online through a Cloudflare Tunnel.

## Ownership
Owns everything under `app/`. The package format it follows is owned by `../docs/SITE-PACKAGE.md`, and the script that builds cloudflared by the root.

Paths below are relative to `src/main/java/io/github/lazydroidhost/app/`, unless they start with `src/`.

## Local Contracts
- Never change the application ID `io.github.lazydroidhost.app` or the signing key: installed apps could no longer update.
- The live website must survive every failure. A version's folder never changes after the install, and switching versions is one step.
- `HostApp.kt` holds the app-wide objects and connects them. The tunnel follows the web server: no server, no tunnel.
- `HostService` runs starts and stops strictly one after the other. Don't open or close ports anywhere else.
- The tunnel token is stored only through `SecretBox.kt`. It never goes into logs, program arguments, or the saved state of a screen.
- Text from cloudflared's log is a contract with one version of cloudflared. When `../scripts/cloudflared-version.txt` changes, check `tunnel/TunnelLog.kt` and its tests against the new log lines.
- Don't restart a tunnel that is connected: a temporary address would change.
- Anything that has to survive a restart of the phone goes through `SettingsStore`, `SiteStore` or `ProblemLog`. Memory is lost whenever Android ends the app.

## Work Guidance
- Text in the app is English, written directly in the Kotlin code. `src/main/res/values/strings.xml` only has what Android itself shows.
- The app is always dark. Colors come from `ui/Theme.kt`.

## Verification
- From the repository root: `./gradlew testDebugUnitTest lintDebug assembleDebug`.
- Logic that doesn't need a phone gets a unit test in `src/test/`.
- Changes to the service, the tunnel, permissions or screens are also tried on Android 9 (API 28) and Android 16 (API 36), on emulators or phones.
- Without `src/main/jniLibs/`, the app builds but has no tunnel. See `../CONTRIBUTING.md`.

## Feature Map
- **Web server** — serves the live version by the rules of the package format. Start: `web/WebServer.kt`. Files: `web/SiteFiles.kt`, `web/MimeTypes.kt`, `src/main/assets/welcome/`.
- **Install releases** — finds, downloads, checks, unpacks and activates a release, or refuses it. Start: `deploy/Deployer.kt`. Files: `deploy/`, `site/SiteStore.kt`.
- **Versions and rollback** — keeps three versions on the phone and switches between them. Start: `site/SiteStore.kt`. Files: `deploy/Deployer.kt`, `ui/SiteCard.kt`.
- **Public address** — runs cloudflared, follows its log, and reconnects after network changes. Start: `tunnel/CloudflaredTunnel.kt`. Files: `tunnel/`, `ui/PublicCard.kt`.
- **Own-domain steps** — where to get the token, and how to add the route. Start: `ui/DomainGuide.kt`. Files: `ui/PublicCard.kt`, `../docs/OWN-DOMAIN.md`.
- **Keep running** — foreground service with its notification and locks, the regular checks, the start with the phone, and the battery question. Start: `service/HostService.kt`. Files: `service/BootReceiver.kt`, `ui/HealthCards.kt`, `src/main/AndroidManifest.xml`.
- **Last problems** — remembers what went wrong, and for how long. Start: `ProblemLog.kt`. Files: `HostApp.kt`, `ui/HealthCards.kt`.
- **Settings** — what the user chose, with the token encrypted. Start: `Settings.kt`. Files: `SecretBox.kt`, `ui/StatusScreen.kt`.
- **Main screen** — the one screen, made of cards. Start: `ui/StatusScreen.kt`. Files: `ui/`.

## Child DOX Index
- (none)
