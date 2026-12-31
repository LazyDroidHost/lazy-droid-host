# API

What the [admin page](ADMIN.md) and `ldh` use, for your own programs. It answers at the address of the admin page, below
`/api/v1/`.

```sh
curl -H "Authorization: Bearer ldh-7k3m-..." http://192.168.1.50:8089/api/v1/status
```

- **Every request needs a key**, as `Authorization: Bearer <key>`. Without it, the answer is 401.
- For a program that only watches the phone, use the [read-only key](ADMIN.md#a-key-that-can-only-read). It works for each `GET`, except
  `sites/<id>/output`. Everything else is refused with 403. `connection.readOnly` in `status` says whether a request came with it.
- Requests and answers are JSON. Times are in milliseconds since 1970, by the phone's clock.
- An error has a status from 400 on, and `{"error": "What went wrong."}`, written for people.
- Within `v1`, answers only get new fields. Ignore the ones you don't know.

| Request | What it does |
| --- | --- |
| `GET status` | Everything at once: whether the websites are awake, app, phone, domain, settings, websites and last problems |
| `POST stop`, `POST start` | Puts all websites to sleep, and [wakes them up](#asleep-and-awake). The answer is that of `status` |
| `GET sites` | All websites |
| `POST sites` | Adds one, and installs its newest release. Needs `repo`; takes all fields of `PATCH` |
| `GET sites/<id>` | One website |
| `PATCH sites/<id>` | Changes the fields you send. A new `repo` is installed right away |
| `DELETE sites/<id>` | Removes it with all its versions |
| `POST sites/<id>/check` | Looks for a new release |
| `POST sites/<id>/install` | Looks for a new release and installs it |
| `POST sites/<id>/versions/<version id>/activate` | Goes live with a version that is on the phone |
| `PATCH sites/<id>/app-settings` | Fills in what its [web app](WEB-APPS.md#its-settings) wants to know |
| `GET settings`, `PATCH settings` | `startWithPhone`, `appUpdates`, `ownDomain`, `statistics`, `appLogDays`, `siteLogDays`, and to write only: `tunnelToken`, which [needs HTTPS](#refused-with-403) |
| `GET stats?range=7d` | What the websites did, and what the app needed for it. `range` is `24h`, `7d`, `30d` or `12m` |
| `GET sites/<id>/stats?range=7d` | The same for one website |
| `DELETE stats`, `DELETE sites/<id>/stats` | Deletes these numbers |
| `GET log`, `GET sites/<id>/log` | What happened to the app, or to a website with each of its requests |
| `GET sites/<id>/output`, `DELETE sites/<id>/output` | What the program of a [web app](WEB-APPS.md) has printed. The same form as a log |
| `DELETE log`, `DELETE sites/<id>/log` | Deletes that log |
| `POST app/check`, `POST app/install` | Looks for a new version of the app, and installs it |
| `POST runners/update` | Updates all [Runners](WEB-APPS.md#what-a-runner-is) that are out of date. The answer is that of `runnerUpdates` in `status` |
| `GET backup`, `PUT backup` | The websites and settings as a file. `PUT` replaces all websites |

## Asleep and awake

`awake` in `status` says whether the websites are on. After `POST stop`, it's false: nobody can open the websites, temporary
addresses are gone, and web apps have ended. This API, its page and the tunnel for your own domain stay, so `POST start` brings
everything back. Temporary addresses are new ones then.

- Both answer once it's done. Asking for what is already the case does no harm.
- It stays like that after a restart of the phone or an update of the app.
- While the websites are asleep, the phone doesn't look for new releases by itself. `check` and `install` still work.

## A website

```json
{
  "id": "main",
  "name": "blog",
  "displayName": null,
  "position": 1,
  "repo": "me/blog",
  "gitServer": null,
  "branch": null,
  "movedTo": null,
  "earlierRepos": [],
  "port": 8090,
  "updates": "automatic",
  "singlePageApp": false,
  "localNetwork": false,
  "temporaryAddress": false,
  "https": false,
  "httpsPort": null,
  "certificate": null,
  "allowUnsigned": false,
  "unsigned": null,
  "live": "v1.2.0",
  "available": null,
  "versions": [
    { "id": "v1.2.0-3b493402", "tag": "v1.2.0", "repo": "me/blog", "installedAt": 1798434609278, "live": true, "bytes": 812345, "warning": null }
  ],
  "addresses": [{ "kind": "domain", "url": "https://blog.example.com" }],
  "activity": "idle",
  "percent": null,
  "checkedAt": 1798434665612,
  "problems": [],
  "last24h": { "requests": 208, "visitors": 48, "views": 105, "bytes": 4784000 },
  "diskBytes": 812345,
  "program": null,
  "appSettings": null
}
```

- `PATCH` takes `repo`, `gitServer`, `branch`, `port`, `updates` (`automatic`, `ask` or `off`), `singlePageApp`, `localNetwork`,
  `temporaryAddress`, `position`, `runner`, `https`, `httpsPort`, `certificate`, `allowUnsigned`, `displayName` and `keepData`. A request
  with a mistake changes nothing.
- `id` never changes. `displayName` is what the user calls the website, or null, with up to 60 characters. `name` is the one to show: the
  `displayName`, or else the name of the repository. An empty `displayName` or null goes back to that.
- `movedTo` is the new name of the repository, if somebody has renamed it on GitHub, or null. To use it, send it as `repo`, together with
  `"keepData": true`.
- `earlierRepos` are the repositories that this website had before, in small letters, and whose web apps still have data of their own on the phone. It's
  empty for a website without a program.
- `keepData` only goes together with `repo`, and is for [web apps](WEB-APPS.md#another-repository). With true, it's still the same web app, and goes on
  with its data and settings. It then has to be signed with the same key. With false, it starts empty. Without `keepData`, it never gets the data
  of the one before. But one that is in `earlierRepos` then finds its own data again. **Ask the user** before you send true: whoever has that repository can then read all of it.
- `repo` is `owner/repo` for GitHub's releases. For a website from a [git server](GIT.md), the name of that comes first, as in
  `git.example.com/me/blog`. `gitServer` is then the ID of one of the `gitServers` in `status`, and `branch` the one with the files.
- To change that, send `repo` as the address for `git clone`: the phone finds its git server. Or send `owner/repo` with `gitServer`, which can also be
  its name. `null` goes back to GitHub's releases. Without `branch`, it's `ldh`. The same works for `POST sites`.
- With `https`, the [local network needs HTTPS](HTTPS.md), at `httpsPort`. `certificate` is the ID of one of the `certificates` in
  `status`. In a `PATCH`, its name works too.
- With `allowUnsigned`, the phone also installs [web apps without a signature](WEB-APPS.md#without-a-signature) from this repository. A
  new `repo` switches it off again, unless the same request switches it on. `unsigned` is the tag of a release that waits because of
  that, or null.
- `position` is the website's place in the list, from 1. The ones between its old and its new place move by one.
- `kind` is `domain`, `temporary` or `local`.
- `activity` is `idle`, `checking`, `downloading` or `unpacking`.
- `warning` says what in a version can't be used although it works, such as a line in its [`_headers`](SITE-PACKAGE.md#headers-of-your-own), or null.

**For a [web app with a program](WEB-APPS.md)**, `program` says how that is doing:

```json
{ "state": "running", "runner": 1, "runnerVersion": 3, "canChooseRunner": false, "signer": "d09c808561bd6c86...", "trial": false }
```

- `state` is `off`, `needs-runner`, `needs-settings`, `starting`, `running` or `resting`. The last one means that it ended, and starts again after
  a while. `problems` says why.
- With `needs-runner`, somebody has to install the Runner with the number `runner` on the phone. If that is null, all of them are
  taken. While `canChooseRunner` is true, `PATCH` with `{"runner": 2}` lets the web app share one that is already there.
- `trial` is true while a new version [has to prove itself](WEB-APPS.md#if-an-update-doesnt-work). If it fails, the version before it
  comes back.
- `signer` is the fingerprint of the key that the version is signed with, or null if it isn't signed.
- `runnerVersion` is the version of that Runner, or null if it isn't on the phone.
- `runners` in `status` lists the Runners on the phone, as `{"number": 1, "version": 3, "sites": ["main"]}`.
- `runnerUpdates` in `status` says if they are up to date, as
  `{"newest": 3, "outdated": [1, 2], "alone": true, "updating": null, "problem": null}`. `alone` says whether that works without anybody at the phone, and
  `updating` is the number of the one that is being updated right now. `problem` says why one is still old, for example because Android wants to ask
  somebody at the phone after all. `POST runners/update` updates all in `outdated`, one after the other, and answers with
  the same.

**If a web app wants to know something from the user**, `appSettings` has its [settings](WEB-APPS.md#settings). Otherwise it's null.

```json
{
  "version": "v1.2.0",
  "waiting": false,
  "settings": [
    {
      "name": "SMTP_PASSWORD", "label": "Password of the mail server", "help": null, "type": "text", "choices": [],
      "required": false, "secret": true, "generated": false, "default": null, "filled": true, "value": null
    }
  ]
}
```

- `PATCH sites/<id>/app-settings` with `{"SMTP_PORT": 25, "SMTP_PASSWORD": null}` changes some of them, and starts the web app
  again. `null` goes back to the default, or lets the phone make up a new secret. The answer is the website.
- `value` is what the program gets. **It's always null for a secret.** `filled` says whether there is one that isn't the default.
- With `waiting`, this version is on the phone, but only goes live once all that is `required` is filled in.

## Certificates

`certificates` in `status` lists those for [HTTPS](HTTPS.md) on the local network. **Only the app itself can add, replace or remove
them**, so that a key never travels.

```json
{
  "id": "5f0c2a7e", "name": "*.home.example.com", "kind": "pem", "names": ["*.home.example.com"], "expiresAt": 1802649600000,
  "fingerprint": "E1:50:1F:...", "sites": ["main"], "admin": true
}
```

- `kind` is `self-signed`, `pem` or `pkcs12`. `names` are the names and addresses that it's valid for.
- `sites` and `admin` say who has chosen it.
- `fingerprint` is SHA-256, as browsers show it. It's null if the phone can't read the certificate anymore.

## Git servers

`gitServers` in `status` lists those that [websites can come from](GIT.md). **Only the app itself can add, change or remove them**, so that
a login never travels.

```json
{
  "id": "96831672", "name": "git.example.com", "address": "ssh://git@git.example.com", "host": "git.example.com",
  "login": "ssh-key", "publicKey": "ssh-ed25519 AAAA... LazyDroidHost on Pixel 4a", "ready": true, "sites": ["main"]
}
```

- `login` is `ssh-key`, `password` or `none`. `publicKey` is what the git server has to know, and null for the others.
- `ready` is false if the password or key isn't on the phone, as after restoring a backup.

## Statistics

What the numbers mean is in [Statistics](STATISTICS.md).

```json
{
  "site": null,
  "range": "7d",
  "collecting": true,
  "total": {
    "requests": 13400, "visitors": 1535, "views": 10100, "bytes": 176000000, "bots": 820, "errors": 181,
    "medianMs": 0.9, "slowMs": 5.2, "cpuMs": 40200
  },
  "series": [{ "time": 1797955200000, "requests": 1900, "visitors": 276, "views": 1400, "bytes": 25000000, "errors": 20, "cpuMs": 5700 }],
  "pages": [{ "name": "/", "count": 5200 }],
  "missing": [], "referrers": [], "countries": [], "statuses": [{ "name": "200", "count": 9800 }],
  "sites": [{ "id": "main", "name": "blog", "total": {} }],
  "load": [{ "time": 1797955200000, "cpuPercent": 1.4, "memoryBytes": 168000000, "mostMemoryBytes": 201000000, "diskBytes": 47600000 }]
}
```

- `series` and `load` have one entry for each hour, day or month, by the phone's time zone, from the oldest to the newest.
  The numbers in `load` are null while the websites were off. `diskBytes` is also null for the time before the app counted it.
- `visitors` can't be added up: whoever came on two days is in both, but only once in `total`.
- `pages` and the other lists have the 20 most common entries. Across several websites, the same page can be from any of them.
- `sites` and `load` are empty for a single website. In `sites`, `total` has the same fields as above.
- `cpuMs` is processor time, as far as it can be told apart by website.

**What the app needs right now** is in `status`, as `usage`, or null if the phone doesn't say:

```json
{
  "cpuPercent": 2.6, "memoryBytes": 162000000, "diskBytes": 47600000, "cores": 8,
  "phoneMemoryBytes": 8000000000, "phoneFreeMemoryBytes": 3100000000,
  "phoneDiskBytes": 256000000000, "phoneFreeDiskBytes": 91000000000,
  "parts": [
    { "kind": "site", "site": "main", "cpuPercent": 0.4, "memoryBytes": null, "diskBytes": 812345 },
    { "kind": "shared", "site": null, "cpuPercent": 2.2, "memoryBytes": 162000000, "diskBytes": 46787655 }
  ]
}
```

`cpuPercent` counts for all cores together. `kind` is `site`, `domain` for the tunnel of your own domain, `admin` for this
API and its page, or `shared`. What can't be measured for one part is null there, and in `shared`.

## Logs

What is in them is in [Logs](LOGS.md).

```json
{
  "entries": [
    { "time": 1798448712000, "kind": "request", "text": "", "error": true, "n": 4711,
      "request": { "method": "GET", "path": "/old-page", "status": 404, "bytes": 1100, "ms": 1.2, "country": "PH", "bot": false } },
    { "time": 1798448700000, "kind": "website", "text": "v1.3.0 was installed, and is live now.", "error": false, "n": 4710, "request": null }
  ],
  "more": true
}
```

- The newest entry comes first. `n` counts up in each log, so it also says which entry is newer.
- `kind` is `request`, `output`, `website`, `app`, `server`, `tunnel`, `network`, `update`, `settings` or `admin`. There can be more later.
- `status` is 0 if the visitor left before there was an answer.

| Option | What you get |
| --- | --- |
| `limit=100` | So many entries at most, up to 1000. `more` says if there are older ones |
| `before=4710` | Only entries with a lower `n`: the next page |
| `after=4711` | Only entries with a higher `n`: what is new since then |
| `errors=true` | Only what went wrong, and requests with a status from 400 on |
| `bots=false` | Without requests by bots |

## Things that take a while

`check`, `install` and `activate` answer 202 right away and go on in the background. To wait for a check or an install, ask
for the website until `activity` is `idle` and `checkedAt` has changed. Then `problems` says whether it worked.

While the app updates itself, nobody answers for a few seconds.

## Refused with 403

- Everything but reading, with the [read-only key](ADMIN.md#a-key-that-can-only-read), and `sites/<id>/output`.
- A `tunnelToken` over plain HTTP, also `null` to remove it, and also from `http://127.0.0.1` on the phone itself. Send it over [HTTPS](HTTPS.md) on the local
  network. Through the tunnel, it's refused with [409](#refused-with-409) instead.

The whole request is refused then, and changes nothing.

## Refused with 409

- `ownDomain: false`, a `tunnelToken`, or a backup without your own domain, if the request came through the tunnel. It would
  cut off whoever sent it.
- `app/install`, if somebody has to be at the phone for it, or if there is no newer version.
- `runners/update`, if somebody has to be at the phone for it, or if there is nothing to update.
- `check` and `install` for a website without a repository.
- `https`, if the website has no certificate yet. Send `certificate` in the same request.
- `runner` for a web app that already has another one, because its data is in there.
