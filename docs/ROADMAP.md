# Roadmap

Versions are in order, without dates.

## v1.0: websites and web apps

**Released.** Enter `owner/repo` and a tunnel token, and the site is online. Publish a release, and the phone updates itself.

| What | More about it |
| --- | --- |
| Installs releases: checked, with three versions kept and one-tap rollback | [Site package format](SITE-PACKAGE.md) |
| Several websites, each with its own repository, versions, port and address | [Setup guide](GETTING-STARTED.md) |
| Takes them from private repositories too, on GitHub, GitLab or a git server of your own | [Git servers](GIT.md) |
| Public through a Cloudflare Tunnel, on your own domain or a temporary address | [Your own domain](OWN-DOMAIN.md) |
| Runs unattended: starts with the phone, survives changes of the network, updates itself | [Setup guide](GETTING-STARTED.md#6-leave-the-phone-alone) |
| Web apps in Go and Rust, signed, each in a Runner of its own. Bad updates undo themselves | [Web apps](WEB-APPS.md) |
| Managed from a browser, the command line, or another Android device | [Admin guide](ADMIN.md) |
| Statistics and logs, without saying who visited | [Statistics](STATISTICS.md), [logs](LOGS.md) |
| HTTPS on the local network | [HTTPS](HTTPS.md) |

**How it was tested:** the [demo site](https://github.com/LazyDroidHost/demo-static-generic) ran on a spare phone with Android 9, and

- passed all of the demo's checks through the tunnel
- installed 3 new releases without being touched
- refused a deliberately broken release, and stayed online
- came back by itself after a restart of the phone, once it was unlocked
- went on over mobile data when the Wi-Fi was gone, and then back to Wi-Fi
- updated itself from a test version to a newer one

The git servers were tested with GitLab and a Gitea of our own.

**In real use:** since the end of December 2026, a phone with LazyDroidHost serves [lazyway.io](https://lazyway.io), the website of its maker.

**What wasn't tested:** a run over many weeks. If the app needs more and more memory on your phone, please open an
[issue](https://github.com/LazyDroidHost/lazy-droid-host/issues).

**Not in v1.0:** building on the phone, Google Play.

## v1.1: headers

**Released.** Websites can bring [headers of their own](SITE-PACKAGE.md#headers-of-your-own), and all of them get stricter ones.

## v1.2: a key that can only read

**Released.** A [second key](ADMIN.md#a-key-that-can-only-read) for programs that watch the phone, such as a dashboard.

## v1.3: Runners that update together, and names

**Released.** [Runners](WEB-APPS.md#what-a-runner-is) show their version, and are updated after the app: by themselves from Android 12 on, otherwise with one button for all. Websites can have a
name of their own, and web apps can keep their data when their [repository](WEB-APPS.md#another-repository) changes.

## Later, if people ask

- A reusable GitHub Action that builds the site package
- Node.js, then Python
