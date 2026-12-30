# Statistics

The app counts who visits your websites, and how much of the phone it needs for them. It does this by itself while the
server runs. Look at it in the app under **Statistics**, on the [admin page](ADMIN.md), or with `ldh stats`.

You can look at the last 24 hours, 7 days, 30 days or 12 months, for all websites together or for one of them.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/statistics-dark.webp"><img src="../site/img/statistics-light.webp" alt="The Statistics screen: visitors, page views, requests and data sent in the last 24 hours, with a chart." width="250" height="551" loading="lazy"></picture>
</p>

## Visits

| Number | What it means |
| --- | --- |
| **Visitors** | Different internet addresses that opened a page. Whoever comes back on another day still counts once |
| **Page views** | Pages that people opened, without pictures, styles and the like |
| **Requests** | Everything that was asked for, also by bots |
| **Data sent** | The files that went out. What the visitor's browser still had doesn't count |
| **Typical answer** | Half of the answers were faster than this. It's the time until the whole file was handed over |
| **Slow answer** | Only 1 in 20 answers took longer. Live connections of web apps, which stay open for news, don't count here |
| **Errors** | Answers with a status from 400 on, for example 404 for a page that doesn't exist |
| **Not found** | Which pages people asked for that don't exist. Often it's a broken link |
| **Links from** | The websites that led people here, if their browser says so |
| **Countries** | Only for visits through Cloudflare, which knows them |

**It's an estimate, as everywhere:**

- People who share an internet connection count as one visitor. Somebody on mobile data can count more than once.
- **Bots** count apart if they say what they are. Some pretend to be a browser, and look like people.
- For many visitors, the count is off by about 2%.

## What the phone needs

| | The whole app | Each website |
| --- | --- | --- |
| **Processor** | Exact | What can be told apart |
| **Memory** | Exact | Only for its temporary address, and for the program of a web app |
| **Storage** | Exact | Exact, for all its versions |

One program serves all websites, and Android only says how much that program needs. So the app measures the work for each
website itself. What can't be told apart, such as cleaning up memory, is under **Shared by all**. The tunnel of your own
domain is a program of its own, for all websites together.

The processor counts for all cores together: with 8 cores, 12.5% is one busy core.

**Over time** shows all three for the chosen range. Storage starts with version 1.0.0: the app didn't write it down before.

For single visits instead of numbers, see the [logs](LOGS.md).

## Privacy

- **Everything stays on your phone.** Nothing is sent to anybody. Only you see it, in the app or with your key.
- **No addresses are stored.** The app scrambles each address with a secret that it made up when it was installed, and only
  remembers what it needs to count different ones. Nobody can get an address, or even the scrambled form, back out of that.
- **No cookies**, and nothing is added to your websites.
- What follows a `?` in an address isn't stored, because it can be personal. Of the website that had the link, only the
  name is kept.

Depending on where you live, you may still have to mention this in your privacy notice.

## Switch it off, or start again

- **Off:** under **Settings**, turn off **Statistics**. The numbers from before stay.
- **From zero:** at the end of **Statistics**, tap **Start from zero**. On the screen of one website, it's only for that one.
- Removing a website also deletes its numbers.

The statistics aren't in a [backup](GETTING-STARTED.md#move-to-another-phone). Each hour is kept for two days, each day for
two months, and each month for a year. If Android ends the app by force, up to 5 minutes can be missing.
