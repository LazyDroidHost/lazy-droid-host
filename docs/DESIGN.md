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
| Web server | Ktor with the CIO engine, inside the app. One for each website. The first listens on `127.0.0.1:8090`. Each can be opened to the local network by itself |
| Tunnel | cloudflared, built from source and shipped in the APK. One child process for your own domain, and one for each temporary address |
| Deployer | Finds, downloads, checks and unpacks releases, and switches versions |
| Service | Foreground service with wake and Wi-Fi locks; starts at boot |
| Updater | Updates the app itself from this repository's releases |
| Admin page | A web page and an API to manage the phone from elsewhere, on a port of its own, `8089`. `ldh` is its client for the command line |
| Backup | Saves the settings to a file, and restores them |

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

## Several websites

- **Each website has its own port and its own web server.** The first one gets 8090, the next one the first free port
  after it. One that can't open its port doesn't stop the others, and is tried again every minute.
- **Each has its own files** (`sites/<id>/<version>/`), its own checks and its own rollback. The website from before
  there could be several keeps the ID `main`, so nothing had to move.
- **A change to one website never interrupts another.** The service compares what runs with the settings, and only
  opens and closes what differs.
- **The order is only for people.** It's the order of the list in the settings, so it's also in a backup. Moving a website
  restarts nothing.
- **Looking and changing are apart.** A website's **Overview** shows what is online and has what one does with it: check,
  install, go back to a version. Everything that stays switched is under **Settings**.

Ports tell the websites apart, not hostnames or paths. The app then needs to know nothing about domains, and each
website also works without one. A path prefix would break links that start with `/`.

## Public access

- **Your own domain:** one Cloudflare Tunnel token for all websites, and for each website a hostname that points to
  its port. The app learns the hostnames from Cloudflare, so nobody has to type them, and warns if one points to a
  port that no website uses. The token is stored encrypted with a key from the Android Keystore.
- **Try it out:** a temporary `trycloudflare.com` address with no account, switched on for each website by itself.
  Each needs a tunnel of its own, because Cloudflare gives out one address per tunnel. SMS Gateway dropped these because
  exposing an SMS API by accident is dangerous. For a public website, being public is the purpose.
  Some ad and malware blocklists block these addresses, because they are also abused.

## Left alone in a drawer

- **After a restart of the phone** or an update of the app, the server starts again, but only if it was on before.
  On a phone with a screen lock, Android holds this back until the first unlock, because the app's storage is
  encrypted until then. Starting earlier would mean keeping the tunnel token outside of that encryption.
- **Not only by that signal:** some manufacturers keep apps from starting by themselves, and then nobody tells the app that
  the phone restarted or that it was updated. So it also looks after itself: when it's opened, every 15 minutes, and one to
  two minutes after it handed an update to Android. If the server should run but doesn't, it starts again. If Android
  forbids that, because battery saving is on, a notification says that the websites are offline.
- **Battery saving:** the app asks to be left out of it. Some manufacturers have settings of their own on top,
  which an app can't read.
- **The permanent notification** can be swiped away since Android 14, and an app can't prevent that. The service doesn't
  depend on it and goes on. The app puts it back right away, so it always shows that the phone is serving.
- **Last problems:** the app remembers the last ten, with when they started and how long they took. Interruptions
  under 30 seconds are left out, because every change of network causes one.

## Updates of the app

- **Finding them:** every six hours while the server runs, and when the app is opened. Test versions are pre-releases,
  which `releases/latest` leaves out. So a test version reads the repository's release feed (`releases.atom`), which has
  no hourly limit either. A full version only ever moves to the next full version.
- **Checking them:** the SHA-256 of the download, and then Android itself, which only accepts the same signing key and
  the same app.
- **Asking first is the default.** An update takes the websites offline for a few seconds and changes temporary
  addresses, and it needs Android's permission to install apps. "Install automatically" needs Android 12: before that,
  Android asks every time.
- **Each version is tried only once by itself.** If it fails, the old version goes on and the app shows why. A version
  that never starts can't be undone from here, because Android doesn't go back to older versions.

## Statistics

- **Visitors without a list of them.** The app turns each address into a number with HMAC-SHA256 and a salt, which is made
  once per install and encrypted with a key in Android's Keystore. The number goes into a HyperLogLog sketch, which only
  remembers how rare the rarest numbers were. So one person counts once over months, and neither the address nor the
  number is stored. The salt isn't in a backup: with it, somebody could try all addresses.
- **IPv6:** only the first half of the address counts, because devices change the second half all the time.
- **Cloudflare's headers** say who a visitor is. They only count if the request comes from the phone itself, where the tunnel
  ends. On the local network, anybody could make them up.
- **Processor time per website:** Android only knows the whole app. Each web server's coroutines carry a meter, which reads the
  thread's clock whenever one of them starts or stops working. On emulators under load, this found the right website for
  more than half of the app's time. The rest is Kotlin's and Android's own work, and shows as "shared".
- **Memory per website** isn't shown, because files go from storage to the network without staying in memory. Only the
  tunnel of a temporary address is a program of its own.
- **Small files:** one for each day and website, with its hours only for two days. After two months, days are added to their
  month. The newest numbers are written every five minutes, to spare the flash storage.
- **Lists have an end:** names that are rare fall out when a day has more than 300. Otherwise, whoever asks for made-up
  addresses could fill the phone.

## Logs

- **One for the app, one for each website.** What happens to a website is in both: many requests can push a release out of
  the website's own log.
- **No addresses of visitors**, not even as an option. Statistics and logs promise the same.
- **Text files that only grow.** Each line is one entry, and the name of a file is the number of its first one. So nothing is
  ever rewritten, and a program can ask for what is new since a number. Whole files are deleted once they are too old, or
  when the log gets bigger than 2 MB.
- **Requests never wait for the storage.** They are collected in memory and written once a minute. What happens to the
  app is written right away, because it may be about to end.
- **A flood has an end:** 600 requests a minute for each website, then only their number. Otherwise, anybody could wear out the
  flash storage.
- **Why the app ended:** Android remembers that since version 11, and the app asks at its next start. The app also touches a
  file every minute, so every phone knows how long the websites were gone.
- **What cloudflared says isn't in them.** Its lines about single visitors can have whole addresses in them. They stay under
  "Show log", in memory only.

## Backup

The backup is a readable JSON file with the websites, their ports and the settings. It leaves out:

- **The tunnel token, and the admin page.** Anyone who finds the file could read the token. And two phones on one tunnel take each other's
  visitors, which is exactly what happens if the old phone is still on.
- **The statistics and the logs.**
- **The websites' files.** The phone downloads the newest releases again. If the backup's website is here already, its
  versions stay.

A restore replaces the whole list of websites. The app checks the file first, because the IDs in it become names of
folders.

## Admin page

- **Off at first, and then only for the phone itself.** The local network and the tunnel each take a step of their own.
- **One key.** The app makes it up, with 120 random bits, and only keeps its SHA-256. That's too much to guess, so
  there is no lock after wrong tries, which strangers could use to lock the owner out.
- **No cookies.** Browsers send a cookie to every port of an address. So the websites on this phone would get the one of the
  admin page, and their scripts could use it. The page sends the key as a header instead, and keeps it in the
  browser's storage, which belongs to one port only.
- **The page can only run its own script**, and only talk to its own server. The browser enforces that
  (Content Security Policy).
- **What the key can't do:** change the admin page itself, stop the app, or cut the tunnel it came through. A key in
  the wrong hands can still replace websites, so a new key is one tap away, and works at once.
- **No HTTPS on the local network.** Browsers would warn about a certificate that the phone made itself, and people would
  learn to click such warnings away. The tunnel has real HTTPS.
- **Cloudflare Access is a suggestion, not a condition.** The page recommends it as long as requests come through
  Cloudflare without it. It goes by the headers of the request. Anyone can fake those, so they never allow anything.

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
