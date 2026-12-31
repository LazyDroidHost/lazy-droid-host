# Design

The decisions behind LazyDroidHost, and the reasons. It's for people who want to change the app, or who want to know why
it works the way it does.

## The idea

**A GitHub release is the deployment.** The build happens in GitHub Actions, and the phone installs the
finished result. That gives us:

- **No build tools on the phone.** It downloads a zip and serves it.
- **No inbound deploy requests.** The phone asks GitHub; nothing asks the phone. There is no deploy token
  to leak. The [admin page](#admin-page) is a convenience, and off at first.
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
| Git program | Gets a branch from any git server, built from `git/` and shipped in the APK. Runs only for a moment |
| Tunnel | cloudflared, built from source and shipped in the APK. One child process for your own domain, and one for each temporary address |
| Deployer | Finds, downloads, checks and unpacks releases, and switches versions |
| Service | Foreground service with wake and Wi-Fi locks; starts at boot |
| Updater | Updates the app itself from this repository's releases |
| Admin page | A web page and an API to manage the phone from elsewhere, on a port of its own, `8089`. [`ldh`](https://github.com/LazyDroidHost/ldh-cli) is its client for the command line, in a repository of its own |
| Runners | Small apps next to this one, in which the programs of web apps run |
| Backup | Saves the settings to a file, and restores them |

The tunnel, service, updater and backup code started as a copy from
[LazyDroidSMS](https://github.com/LazyDroidSMS/lazy-droid-sms), where it already ran. A shared library would only pay off once
it's clear which parts are really common.

Until the first site is installed, the web server shows a welcome page that ships with the app.

## Finding new releases

GitHub's API allows 60 requests per hour without a login, counted per IP address. On mobile data many
phones share one address, so polling the API is not reliable.

The app instead requests `https://github.com/<owner>/<repo>/releases/latest` without following the
redirect. The redirect's address ends in the newest tag. Only when the tag is new does it call the API,
for the file's SHA-256. If the API refuses, `SHA256SUMS.txt` has the same information.

The default is one check every 15 minutes, plus a **Check now** button.

## Private repositories and other git servers

- **A branch, not releases.** Every git server has branches, and they need nothing but git. Releases work differently on each of them, need
  another API and another kind of login, and a deploy key can't read them.
- **The newest commit is the version.** The app remembers the commit's number, and shows the commit message if it looks like a version. A
  commit never changes, so one that was refused is never fetched again.
- **A small program of its own speaks git.** It's in [`git/`](../git/), written in Go with go-git, and built like cloudflared. The app starts it
  for each check, and hands it the order and the login on its input. So neither git nor a big Java library has to be in the app, and what a
  server sends is read outside of it. It only gets the newest commit, not the history.
- **What comes out is a package,** a `site.zip` or an `ldh-app.zip`. From there on, everything is the same as for a release: the limits, the
  signatures, the way back. The git program has the same limits already: it stops at 500 MB while it gets the branch, and
  at 500 MB or 20,000 files while it packs it, because a small branch can have the same big file many times.
- **Servers in the settings, secrets apart.** The passwords and keys are encrypted with a key from the Android Keystore. The API, the logs and the
  backups only have the rest, and only the app's own screens take a login. A website keeps the ID of its git server, so a new login works for all
  of them.
- **Trusted once, then pinned.** Nobody vouches for an SSH server or a certificate that was made at home. So the user compares its fingerprint, and
  from then on only that one is accepted, even if the server later shows another certificate that everybody trusts. The keys
  of GitHub and GitLab are built in. Without a fingerprint, the certificate has to be for the address in the settings, also if that is an
  IP address. A password never follows a redirect to another server.
- **The branch isn't part of the name.** A web app keeps its data when somebody moves it from a test branch to the real one.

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

## Headers of websites

- **They come with the website,** in its file `_headers`. So they're checked, updated and rolled back together with the pages they're about. Nobody
  has to type a security policy on a phone, and there is no switch to forget.
- **The format is that of Cloudflare and Netlify.** Many websites have the file already. Where the two differ, Cloudflare's rules count.
- **The defaults must not break an ordinary website.** That is why they don't say where scripts may come from, or who may use the
  camera: what a website needs, only its maker knows.
- **`upgrade-insecure-requests` follows the visitor.** Over HTTPS it's on, because browsers block most of what comes without it anyway. Without HTTPS
  it's never sent, also if the website asks for it: the same website is often open both ways, through the tunnel and in the local network.
- **A mistake costs a line, not the release.** The file may have been fine on another server. But the user has to hear about it, or they would
  rely on a protection that isn't there.
- **Only a file that exists can be cached for long.** Otherwise browsers would remember for a year that something is missing, although the next
  version has it.
- **Web apps are left alone.** A program can send its own headers, and only it knows them.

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

## Limits of the web servers

Anybody can open a public website, also somebody who wants to fill the phone's memory. So each web server has limits, the same for
websites, web apps and the admin page:

| Limit | What happens |
| --- | --- |
| 128 connections at the same time, and another 128 over HTTPS | One more is closed right away |
| 64 KB for the first line and all headers of a request | The error `431`, or the connection just ends if it already had a request |
| 45 seconds without a request | The connection ends |
| 60 seconds for a web app to begin its answer | The error `504` |

- **The 60 seconds start again with every piece of the request.** A slow upload isn't the web app's fault. Once the answer has begun, it
  can take as long as it likes, so streams and WebSockets stay open.
- **The limits are in front of Ktor**, which has none for connections and headers. A small part of the app takes each connection, reads
  the headers, and hands on only what is within the limits.
- **No limit for each visitor's address.** This is a personal phone, not a big server. And through the tunnel, every connection comes from the
  phone itself, so counting by address would treat all those visitors as one.

## Public access

- **Your own domain:** one Cloudflare Tunnel token for all websites, and for each website a hostname that points to
  its port. The app learns the hostnames from Cloudflare, so nobody has to type them, and warns if one points to a
  port that no website uses. The token is stored encrypted with a key from the Android Keystore.
- **Try it out:** a temporary `trycloudflare.com` address with no account, switched on for each website by itself.
  Each needs a tunnel of its own, because Cloudflare gives out one address per tunnel. LazyDroidSMS dropped these because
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
- **Not tested:** a run over many weeks. If the app needs more and more memory on your phone, please open an
  [issue](https://github.com/LazyDroidHost/lazy-droid-host/issues).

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
  ends. On the local network, anybody could make them up. Other apps on the phone [still can](#https-on-the-local-network).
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
- **One main key, which can do everything.** The app makes it up, with 120 random bits, and only keeps its SHA-256. That's too much to guess, so
  there is no lock after wrong tries, which strangers could use to lock the owner out.
- **A second key that can only read.** A dashboard asks every minute, often from a server that others use too, and shouldn't be able to
  replace a website. One rule covers all of the API: this key can only send a `GET`, and no `GET` changes anything. What programs
  print is left out, because a first password in there would be a way in. There are no finer rights: nobody would get them right.
- **No cookies.** Browsers send a cookie to every port of an address. So the websites on this phone would get the one of the
  admin page, and their scripts could use it. The page sends the key as a header instead, and keeps it in the
  browser's storage, which belongs to one port only.
- **The page can only run its own script**, and only talk to its own server. The browser enforces that
  (Content Security Policy).
- **Stop puts the websites to sleep, and leaves the admin page open.** Otherwise nobody could start them again from
  elsewhere. The service goes on for the page, with its notification and locks, and keeps the tunnel for the own domain. Without
  an admin page, a stop ends the service. What the user chose survives a restart of the phone, an update, and Android ending the app.
- **What the key can't do:** change the admin page itself, end the app, or cut the tunnel it came through. It can change the
  tunnel token only over HTTPS on the local network. Otherwise, that takes the app on the phone itself.
- **The main key is as powerful as being in the home network.** In the wrong hands, it can stop or replace websites, and add web
  apps, even unsigned ones: programs that run on the phone. So treat it with the same care as the home network. A new key is one
  tap away, and works at once.
- **The tunnel token needs HTTPS**, because on plain HTTP, others on the network can read the key and use it. The API refuses a
  change without it, also from `127.0.0.1`, and the admin page only shows the button with it.
- **Everything else works over plain HTTP, with a reminder.** The admin page, the app under **Websites**, and the **Local network**
  switches say what isn't encrypted.
- **Cloudflare Access is a suggestion, not a condition.** The page recommends it as long as requests come through
  Cloudflare without it. It goes by the headers of the request. Anyone can fake those, so they never allow anything.

## HTTPS on the local network

How to use it is in [HTTPS on your own network](HTTPS.md).

- **Certificates are a list, and each website and the admin page chooses one.** So everything can have its own, or share a wildcard.
  Replacing one keeps its place in the list, so nobody has to choose again.
- **With HTTPS on, plain HTTP only listens on the phone itself**, for the tunnels. A missing certificate or a taken port closes the
  local network, and the app says so. It never falls back to an open connection: nobody would notice.
- **Android's own TLS does the encryption**, in front of the web server, which stays the same for everybody. Decrypted requests go to
  a second port of the same server, on the phone itself. So the server knows for sure who came that way.
- **Headers from Cloudflare only count on the port for the tunnel.** Otherwise somebody on the local network could pretend to come
  through the tunnel, or from another address.
- **"Came from the tunnel" only means: from this phone, without encryption.** In the code, that's `isTunnel`. The tunnel arrives at
  `127.0.0.1`, the address that a phone has for itself, and every other app on the phone can open that port too. It can then make up
  Cloudflare's headers. So they're good for statistics and for the visitor's address, but never let anybody in.
- **Only the app adds certificates.** Through the API, a key would travel over the network, maybe over an open connection.
  Keys are encrypted on the phone with one from Android's Keystore, and never in a backup.
- **`ldh` and LDH Companion remember the fingerprint** of a certificate that their device doesn't trust, after somebody has
  compared it. They send nothing before that, not even the address of a page.
- **No Let's Encrypt on the phone.** A name that only works at home can only be proven through DNS, and each provider is different.

## Web apps with a program

How to use and make them is in [Web apps with a program](WEB-APPS.md).

**Starting a downloaded program.** Since Android 10, an app can't start a file that it has downloaded. But it can start Android's
own linker, `/system/bin/linker64`, which starts every program anyway, and tell it which one. Termux does the same. We tested
it with Go and Rust on Android 9, 10, 16 and 17. On Android 9, the linker can't be told, but files can be started.

**Runners.** A program has the rights of the app that starts it, including access to the tunnel token. So programs run in
other apps, which Android keeps apart from the main one:

- They are one app under five names, `io.github.lazydroidhost.runner1` to `runner5`. Android tells apps apart by name, so
  each has its own files. One app for all web apps would leave these open to each other.
- They may only use the network, have no screen, and do nothing by themselves. The main app holds on to them, and they end with it.
- They let nobody in but the main app, which they recognize by its name **and** its signature. The signature alone isn't enough:
  a web app that was taken over has that of its Runner.
- They travel inside of the main app, 58 kB each. Nothing has to be downloaded, and they always fit the app.
- Their version only changes when they do. Before Android 12, each update needs a tap, so an old Runner has to go on working with a
  new app. Only updates of its web app wait for the tap if they need something that the old Runner can't do.
- They come with the app, so their updates follow that of the app: by themselves where Android allows it, whatever the user chose for new versions of the app.
  Otherwise with one button for all of them. Always one after the other, so that not all web apps are gone at once, and Android's questions don't cover each other.

| We didn't take | Because |
| --- | --- |
| Each web app as an APK of its own | Every update needs a tap before Android 12, and everybody would need a signing key for Android and a registration with Google |
| Android's `isolatedProcess` | It has neither network nor storage |

**The way of a request.** The main app opens the port of the web app, as for a website, and hands each request on to the
program on `127.0.0.1`. That way statistics, logs, local network and tunnels work the same. The port of the program changes with every
start. Other apps on the phone could find it, so it's no secret and no protection.

**What Runners don't keep apart is the network.** Android separates apps by their files and rights, but all of them share
`127.0.0.1`. So another Runner, or any other app on the phone, can open the program's port directly. That goes around everything the main
app does: HTTPS, a local network that is switched off (`localNetwork = false`), the limits, the logs, and also Cloudflare Access. We can't close
that port, because the program has to listen somewhere. So a private web app needs a login of its own, and behind Cloudflare
Access it should [check Cloudflare's signed pass](WEB-APPS.md#what-a-runner-is) itself.

**cloudflared has such a port too.** Each cloudflared opens a small server for measurements ("metrics") on `127.0.0.1`, on the first free
port from `20241` to `20245`, or on any other if all are taken. It has no login, so other apps on the phone can read it: how the
tunnel is doing, its temporary address, and which hostname leads to which port. It isn't open to the local network.

**Signatures.** Programs need more trust than files: a checksum only says that the download is complete.

- The phone remembers the key of the first version, and refuses any other one. Nobody has to look up keys, and it's how Android
  itself does it. Only entering the repository again accepts a new key.
- A website never turns into a program by itself, and never the other way around.
- **Unsigned web apps** need a switch, for each website, and only for its current repository. The key of a signed version is
  remembered even through unsigned ones, so another key is refused as before.
- The repository and the tag are signed too. Otherwise an old package could be offered as a new one.
- ECDSA on the curve P-256, because Android 9 doesn't know Ed25519.
- What it doesn't prevent: somebody with the repository can make an older, genuine version the latest one.

**Data** belongs to the website, under an ID that only this phone knows. The settings say which repository gets which data (`SiteSettings.dataOf`). It isn't
tied to the name of the repository, because that can change:

- If a website gets another repository, **the user says** if it's still the same web app. Only they can know, and a wrong guess would show the data and
  passwords to a stranger. Whoever doesn't say anything, such as an older program with the API, starts empty.
- A web app that takes over the data has to be signed with the same key. Another key needs a second yes: entering the repository again.
- A repository from which nothing was installed, for example because it was refused, leaves no trace (`SiteSettings.dataBefore`). Otherwise it would later
  look as if that data were its own.
- When a repository was renamed on GitHub, its old address leads to the new one. The phone offers the new name, but never takes it by itself.
- Websites from up to version 1.2 have their data under the name of the repository. It stays there, because moving it could go wrong, and an older Runner
  can't do it.
- A backup never decides who gets data that is already on the phone.

**Settings** come from the user, described by the package. The program gets them as environment variables, which every language can
read. All of them are encrypted with a key in Android's Keystore, not only the secrets, because people also type a password into the
wrong field. They go with the data.

**Safe updates.** A program can change its database so that the version before can't read it anymore. So going back needs the old
data too:

- The Runner copies the data while no program runs. A copy of a database in use could be broken.
- What is going on is written down before each step: which version is on trial, and that its data has to be put back. So the phone can
  go off at any moment. Each copy has a new name, so an old one is never mistaken for it.
- Putting it back means moving the copy, which can't be done halfway.
- A trial takes a minute. Longer would find more, but also lose more of what visitors have stored in the meantime.
- One crash can be bad luck, so there is a second try. A program that never answers gets none, because visitors are waiting.
- Links in the data are copied as links, and never followed when something is deleted. They could lead to the data of another web app.

**WebSockets** are handed on byte by byte. LazyDroidHost doesn't look into them, so statistics only count that there was one.

| Other languages | Plan |
| --- | --- |
| Node.js | Not planned. It needs a maintained Node.js build for Android; the best-known one, nodejs-mobile, last released in October 2024 |
| Python | Not planned. Python has official Android builds, but they have to be embedded in an app |
| Java | Not planned. Android can't run normal JAR files, and a full JDK needs a Linux environment |

## Android versions

- **Minimum: Android 9** (API 28), like LazyDroidSMS.
- **Target: Android 16** (API 36). From target 37, apps need an extra permission for the local network.
- **Not on Google Play.** A foreground service like this is hard to get approved there, and the runner breaks
  its rule against downloaded code.
- **Developer verification.** In January 2027, Google starts to check with a few app stores who has made an app, and adds other
  ways to install over several months, without a date for each country. Decided on 2026-12-30: the app, its Runners and the
  companion aren't registered. People allow apps from unverified developers once for each phone. The
  [setup guide](GETTING-STARTED.md#apps-from-unverified-developers) says how. Not known yet: whether Android then still installs
  updates without a tap.
