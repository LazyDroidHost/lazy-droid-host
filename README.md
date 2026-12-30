<p align="center"><img src="site/logo.svg" alt="" width="120"></p>

<h1 align="center">LazyDroidHost</h1>

**Publish a GitHub release, and the Android phone in your drawer updates your website.** LazyDroidHost
serves websites and small web apps from a phone, puts them online through a built-in Cloudflare Tunnel, and installs each
new release by itself.

> **A release candidate for 1.0 is out.** It's still a [test build](https://github.com/LazyDroidHost/lazy-droid-host/releases), and
> hasn't run for weeks on end yet. The [setup guide](docs/GETTING-STARTED.md) shows how to try it.

## How it works

1. **Your repository** builds the site and attaches it to a release as `site.zip`.
2. **The phone** notices the new release, checks its SHA-256, unpacks it, and switches over. If anything
   is wrong with it, the old version stays online.
3. **Cloudflare Tunnel** gives it a public HTTPS address. The phone only connects out, so there are no
   ports to open, and it works on mobile data.

## What it does

- Several static sites, each from its own public GitHub repository
- Updates that are automatic, ask first, or stay on one version
- The last three versions kept on the phone, with one-tap rollback
- Your own domain through one Cloudflare Tunnel for all sites, or a temporary address for each to try it out
- Starts with the phone, and reconnects when the network changes
- [HTTPS on your own network](docs/HTTPS.md) for each site and the admin page, with one certificate each or a shared one
- An admin page in the browser and a program for the command line, to manage the phone from elsewhere
- Statistics for each site: visitors, pages, errors, and what the phone needs for it. They stay on the phone
- Logs of the app and of each site, which say what happened, but not who visited
- Updates of the app itself, and a backup of the settings for the next phone
- [Web apps in Go or Rust](docs/WEB-APPS.md), with a database. They run apart from everything else, and only with a signature, unless you allow others
- Android 9 or newer, no root

Node.js and Python may come later. See the [roadmap](docs/ROADMAP.md).

## Is it for you?

It's meant for small sites that can live with a phone's uptime: personal pages, demos, docs, homelab
pages. If the phone is off, so is the site.

If it isn't, look at these:

- [Homedroid](https://github.com/sudiptacmd/homedroid): a full home server on a phone, with many apps, and
  deployments built on the phone from a Git branch
- [PocketHost](https://github.com/PrivyXe/PocketHost): static sites from a ZIP on the phone, with
  Cloudflare Tunnel
- [GitHub Pages](https://pages.github.com): static sites with no phone involved

## Documentation

- [Setup guide](docs/GETTING-STARTED.md): from an empty phone to your first website
- [Use your own domain](docs/OWN-DOMAIN.md): the Cloudflare part, step by step
- [Manage the phone from elsewhere](docs/ADMIN.md): the admin page, the [companion app](https://github.com/LazyDroidHost/ldh-companion), the [`ldh`](https://github.com/LazyDroidHost/ldh-cli) command, and the [API](docs/API.md)
- [HTTPS on your own network](docs/HTTPS.md): encrypted connections without the tunnel
- [Statistics](docs/STATISTICS.md): what the numbers mean, and what is stored
- [Logs](docs/LOGS.md): what is written down, and for how long
- [Roadmap](docs/ROADMAP.md): what comes in which version, and when v1.0 is done
- [Design](docs/DESIGN.md): how the app is put together, and why
- [Site package format](docs/SITE-PACKAGE.md): what a release needs, so the app can install it
- [Web apps with a program](docs/WEB-APPS.md): how to run one, and how to make one in Go or Rust
- [Contributing](CONTRIBUTING.md): how to build the app, and how releases are signed

## Related

LazyDroidHost grew out of [SMS Gateway for Android](https://github.com/jpbaking/sms-gateway-android), which
already runs Cloudflare Tunnel inside an Android app.

## License

The app includes [cloudflared](https://github.com/cloudflare/cloudflared) by Cloudflare, under the
[Apache License 2.0](https://github.com/cloudflare/cloudflared/blob/master/LICENSE).
Its titles are in the font [Space Grotesk](https://github.com/floriankarsten/space-grotesk), under the
[SIL Open Font License](design/SPACE-GROTESK-LICENSE.txt).

[BSD 3-Clause](LICENSE) © Joseph Baking
