# HTTPS on your own network

Through a Cloudflare Tunnel, your websites always have HTTPS: nobody on the way can read or change anything. On your own
network they don't, until you switch it on. That's worth it for the [admin page](ADMIN.md), because its key would travel
in the open, and for a [web app](WEB-APPS.md) with a login.

**You don't need this if** visitors only come through the tunnel.

## Switch it on

Each website has its own switch, and so does the admin page:

1. **For a website**, open its **Settings**. **For the admin page**, open **Connect** > **Admin page**. Turn on
   **Local network** there if it's off.
2. Turn on **HTTPS**. If you have no certificate yet, the app asks for one.
3. Choose where the certificate comes from, and tap **Create** or **Save**.

A **certificate** proves to browsers that they talk to your phone, and not to somebody in between.

| Kind | When it fits |
| --- | --- |
| **Self-signed** | The quickest way. The phone makes it. Browsers don't know it and warn the first time |
| **Paste certificate and key** | You have one for a name of yours, for example from Let's Encrypt. Browsers don't warn |
| **PKCS#12 file** | The same as one file, ending in `.p12` or `.pfx`, with a password |

After that, the app shows the new address, for example `https://192.168.1.50:8490`.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/https-dark.webp"><img src="../site/img/https-light.webp" alt="HTTPS for the admin page is on. The app shows how long the certificate is valid, and its fingerprint." width="250" height="551" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/companion-trust-dark.webp"><img src="../site/img/companion-trust-light.webp" alt="LDH Companion asks whether this is your phone, and shows the fingerprint of the certificate to compare." width="250" height="551" loading="lazy"></picture>
</p>

*Left: the fingerprint in LazyDroidHost. Right: LDH Companion on another phone asks you to compare it.*

## What changes

| | Without HTTPS | With HTTPS |
| --- | --- | --- |
| Other devices on your network | `http://192.168.1.50:8090` | **Only** `https://192.168.1.50:8490` |
| Your own domain, temporary address | Work | Work as before |
| The phone itself | `http://127.0.0.1:8090` | The same |

- HTTPS has a port of its own. You can change it below the switch.
- An old address with `http` stops working on the network, so change your bookmarks.
- If the certificate is gone or its port is taken, **other devices can't connect** until you fix it. The app never goes
  back to an open connection by itself. The tunnels go on.

## One certificate for several websites

**A certificate can be shared.** When you switch on HTTPS for the next website, choose one that is already there. All of
them, and who uses them, are under **Connect** > **Certificates**.

Best for that is a **wildcard certificate**. It's for all names below one, such as `*.home.example.com`. Then
`https://blog.home.example.com:8490` and `https://phone.home.example.com:8489` both work without a warning. You need:

- your own domain, and names in your network that lead to the phone. Many routers can do that, or a DNS program such as
  Pi-hole.
- a wildcard certificate for them. Let's Encrypt has them for free, if you prove with a DNS entry that the domain is yours.
  The phone doesn't do this itself, so use a program such as [Certbot](https://certbot.eff.org) or
  [acme.sh](https://github.com/acmesh-official/acme.sh) on a computer.

`*.home.example.com` is only for one level. It doesn't fit `home.example.com` or `a.b.home.example.com`.

**A new one before the old one runs out:** under **Connect** > **Certificates**, tap the certificate, then **Replace**.
Everything that uses it has the new one at once. The app warns you two weeks before. It can't renew a certificate itself.

## The warning in the browser

With a self-signed certificate, the browser says that the connection isn't private. It is encrypted, but the browser can't
tell whose certificate it is. **You can:** the app shows the **fingerprint**, a long line of letters and numbers that is
different for each certificate.

1. In the browser's warning, look at the certificate, and find its SHA-256 fingerprint.
2. Compare it with the one in the app, below the switch **HTTPS**.
3. **Only if they are the same**, go on to the page. If not, somebody may be in between.

A self-signed certificate is only valid for the addresses that it was made for. If your router gives the phone another
address, browsers warn again. Most routers can keep the address the same, often under "reserved addresses" or "static DHCP".

[`ldh`](https://github.com/LazyDroidHost/ldh-cli) and [LDH Companion](https://github.com/LazyDroidHost/ldh-companion) show
the fingerprint when you connect the first time, and remember it. If it changes, they stop and tell you.

## Your own certificate

- **Paste** the certificate, together with the ones that follow it. For Let's Encrypt, that's all of `fullchain.pem`, and
  for the key, `privkey.pem`.
- The key can't have a password. To take it off: `openssl pkey -in with-password.pem -out key.pem`
- If the phone can't open a PKCS#12 file, it may be too new for it. Make it again with `-legacy`:
  `openssl pkcs12 -export -legacy -inkey key.pem -in fullchain.pem -out phone.p12`

## Where the key stays

- The key of a certificate is encrypted on the phone, and never leaves it. That's why certificates can only be added and
  replaced **in the app**. The admin page and `ldh` can only choose one of them.
- They aren't in a [backup](GETTING-STARTED.md#move-to-another-phone). On the new phone, add them again and choose them for
  your websites. Until then, other devices can't connect to those.

## If it doesn't work

| What you see | What to do |
| --- | --- |
| The old address doesn't open | With HTTPS on, use the one with `https` and its own port |
| "The local network can't connect: HTTPS has no certificate" | Choose one below the switch |
| The browser warns, although the certificate is from Let's Encrypt | Open the website by its name, and not by the numbers. Does the name fit the certificate? |
| `ldh` or LDH Companion says that the certificate is another one | Did somebody replace it on the phone? Then connect again, and compare the fingerprint |
