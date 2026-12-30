# Logs

The app writes down what happens, so you can find out later why something went wrong at night. There is one log for the
app, and one for each website.

| Where | Log of the app | Log of a website |
| --- | --- | --- |
| In the app | **Settings** > **Log of the app** | On the website's screen, under **Log** |
| On the [admin page](ADMIN.md) | **Logs** | Tap the website, then **Log** |
| With `ldh` | `ldh logs` | `ldh logs blog` |

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/log-dark.webp"><img src="../site/img/log-light.webp" alt="The log of a website: each request with its answer, time and size." width="250" height="551" loading="lazy"></picture>
</p>

## What's in them

**The log of the app** says when:

- the app or the server started and stopped, and **why it ended**
- the websites were offline, and for how long
- the phone changed its network, or had none
- a tunnel connected, lost its connection, or got another address
- a setting was changed, and whether that was on the phone or from elsewhere
- a new release or a new version of the app was found, installed or refused
- somebody tried a wrong key on the admin page

Why the app ended comes from Android, and only since Android 11. On older phones, the log says how long the websites were
offline.

**The log of a website** has each request, and what happened to that website, such as a new release:

```
2026-12-28 17:05:12  200  GET /  4.2 kB  2 ms  PH
2026-12-28 17:05:14  404  GET /old-page  1.1 kB  1 ms  PH
2026-12-28 17:06:02  200  GET /  4.2 kB  2 ms  US  bot
2026-12-28 17:10:40  v1.3.0 was installed, and is live now.
```

That is the time, the status, what was asked for, how much was sent, how long it took, the country if the visit came
through Cloudflare, and `bot` if the visitor says so. **200** means that all went well, **304** that the browser still had it, and **404** that
there is no such page.

**A [web app](WEB-APPS.md)** also has a log of what its program prints: under **Printed by the program**, or with
`ldh logs blog --output`. It's kept as long as the log of a website.

More than 600 requests or lines in one minute aren't listed one by one. The log then says how many are missing. The
[statistics](STATISTICS.md) count all requests.

## How long they are kept

| Log | At first | You can choose |
| --- | --- | --- |
| The app | 30 days | 1 to 365 days |
| Each website | 7 days | 0 to 365 days. With 0, or **Off**, there is none |

Change it in the app under **Settings** > **Logs**, on the admin page, or with `ldh settings website-log-days=30`. Each log has
up to 2 MB, which is about 15,000 requests. That of a busy website may not go back as far as you chose.

You can also save a log as a text file, or delete it. Removing a website deletes its log too.

## Privacy

- **The logs don't say who visited.** There are no internet addresses in them, also no scrambled ones.
- What follows a `?` in an address isn't logged, because it can be personal.
- **What a web app prints is up to that web app**, and so is everything else it stores.
- The tunnel token and the key of the admin page are never logged.
- Everything stays on your phone, and isn't in a [backup](GETTING-STARTED.md#move-to-another-phone).

Before you give a log to somebody, for example in an issue, look through it: it has the addresses and names of your websites.
