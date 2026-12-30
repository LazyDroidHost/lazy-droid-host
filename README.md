<p align="center"><img src="site/logo.svg" alt="" width="120"></p>

<h1 align="center">LazyDroidHost</h1>

<p align="center"><strong>Your website, from the phone in your drawer.</strong></p>

Publish a GitHub release, and an old Android phone updates your website. LazyDroidHost serves websites and small web apps,
puts them online through a built-in Cloudflare Tunnel, and installs each new release by itself.
**No root, no open ports, no server to rent.**

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="site/img/websites-dark.webp"><img src="site/img/websites-light.webp" alt="The Websites screen of LazyDroidHost: awake, with four websites online and the visitors of each." width="210" height="463" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="site/img/statistics-dark.webp"><img src="site/img/statistics-light.webp" alt="The Statistics screen: visitors, page views, requests and data sent in the last 24 hours, with a chart." width="210" height="463" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="site/img/connect-dark.webp"><img src="site/img/connect-light.webp" alt="The Connect screen: this phone, Cloudflare and everyone are connected, with the address of each website below." width="210" height="463" loading="lazy"></picture>
</p>

<p align="center">
  <a href="docs/GETTING-STARTED.md"><strong>Setup guide</strong></a> ·
  <a href="https://github.com/LazyDroidHost/lazy-droid-host/releases/latest"><strong>Download</strong></a> ·
  <a href="https://lazydroidhost.lazyway.io"><strong>Website</strong></a>
</p>

> **It runs [lazyway.io](https://lazyway.io)**, the website of its maker. It's still young, though: if something goes wrong, please [tell us](https://github.com/LazyDroidHost/lazy-droid-host/issues).

## The release is the deploy

1. **You publish a release.** GitHub builds your site and attaches it as `site.zip`.
2. **The phone checks it.** It notices the release, compares the SHA-256, and unpacks it.
3. **It switches over.** Visitors get the new version. If anything is wrong with it, the old one stays online.

## Why you'll like it

- 🏠 **Your old phone gets a job.** Android 9 or newer is enough. No SIM card needed
- 🌍 **Online in minutes.** With a temporary address to try it out, or on your own domain. It works on mobile data too
- ↩️ **Back in one tap.** The last three versions stay on the phone
- 📚 **As many sites as you like.** Each has its own repository, versions and address
- 🔑 **Private repositories too.** On GitHub, GitLab or [your own git server](docs/GIT.md), with a key or a token
- 🧩 **Web apps, not only pages.** [Go and Rust](docs/WEB-APPS.md) programs with a database, each kept apart from the rest
- 📊 **See who visits.** [Statistics](docs/STATISTICS.md) and [logs](docs/LOGS.md) stay on the phone, and don't say who it was
- 🔒 **[HTTPS](docs/HTTPS.md) at home as well**, not only through the tunnel
- 🛡️ **Safer from the start.** Every website gets security headers, and you can [set your own](docs/SITE-PACKAGE.md#headers-of-your-own)
- 🔋 **Made to be left alone.** It starts with the phone, reconnects by itself, and keeps itself up to date

## Manage it from the sofa

Switch on the [admin page](docs/ADMIN.md), and look after the phone from your computer's browser. For another Android phone,
there is [LDH Companion](https://github.com/LazyDroidHost/ldh-companion), and for the command line
[`ldh`](https://github.com/LazyDroidHost/ldh-cli). A dashboard can watch the phone with a
[key that can only read](docs/ADMIN.md#a-key-that-can-only-read).

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="site/img/admin-page-dark.webp"><img src="site/img/admin-page-light.webp" alt="The admin page in a browser: battery, processor, memory and storage of the phone, and its four websites." width="800" height="427" loading="lazy"></picture>
</p>

## Is it for you?

**Yes**, for personal pages, demos, docs and homelab pages. **No**, for a shop: if the phone is off, so is the site.

Then look at [Homedroid](https://github.com/sudiptacmd/homedroid), a full home server on a phone,
[PocketHost](https://github.com/PrivyXe/PocketHost), which serves a ZIP from the phone, or
[GitHub Pages](https://pages.github.com), with no phone involved.

## Bring your own

You have a website or web app already? [This guide](docs/BRING-YOUR-OWN.md) says in a minute if it fits. It also has a text for your
AI agent, which then does the rest: the changes, the packing, and the workflow for your releases.

## Try it

You need a spare Android phone and about fifteen minutes. The [setup guide](docs/GETTING-STARTED.md) starts with a demo, so you
don't need a website yet.

**Good to know:** the app isn't registered with Google. During 2027, Android starts to ask for
[one more step](docs/GETTING-STARTED.md#apps-from-unverified-developers) before it installs such apps.

## Guides

| To use it | To build for it |
| --- | --- |
| [Setup guide](docs/GETTING-STARTED.md) | [Bring your own website or web app](docs/BRING-YOUR-OWN.md) |
| [Your own domain](docs/OWN-DOMAIN.md) | [What goes into `site.zip`](docs/SITE-PACKAGE.md) |
| [Manage it from elsewhere](docs/ADMIN.md) | [Web apps in Go or Rust](docs/WEB-APPS.md) |
| [Private repositories and other git servers](docs/GIT.md) | [API](docs/API.md) |
| [HTTPS on your own network](docs/HTTPS.md) | [Design, and why](docs/DESIGN.md) |
| [Statistics](docs/STATISTICS.md) | [Contributing](CONTRIBUTING.md) |
| [Logs](docs/LOGS.md) | |

What comes next is on the [roadmap](docs/ROADMAP.md).

LazyDroidHost grew out of [LazyDroidSMS](https://github.com/LazyDroidSMS/lazy-droid-sms), which turns a spare phone into an SMS
gateway.

## License

The app includes [cloudflared](https://github.com/cloudflare/cloudflared) by Cloudflare, under the
[Apache License 2.0](https://github.com/cloudflare/cloudflared/blob/master/LICENSE), and
[go-git](https://github.com/go-git/go-git), under the same license.
Its titles are in the font [Space Grotesk](https://github.com/floriankarsten/space-grotesk), under the
[SIL Open Font License](design/SPACE-GROTESK-LICENSE.txt).

[BSD 3-Clause](LICENSE) © Joseph Baking
