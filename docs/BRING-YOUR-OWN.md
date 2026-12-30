# Bring your own website or web app

What fits on the phone, which way to go, and how to check it before you publish. It's written for people and for
[AI agents](#let-an-ai-agent-do-it).

**The phone never builds anything.** It installs finished files from a GitHub release. So bringing your project means: build it
on GitHub, pack the result into one zip, and attach that to each release.

**The repository is private, or not on GitHub?** Then the finished files go into a branch instead of a release. Follow this guide all the
same, and for publishing [Private repositories and other git servers](GIT.md).

## Does it fit?

| What you have | Does it fit? | Your way |
| --- | --- | --- |
| HTML, CSS and JavaScript, or a site generator such as Astro, Hugo or Jekyll | **Yes** | [Website](#a-website) |
| React, Vue, Svelte and the like, if the build ends in plain files | **Yes** | [Website](#a-website) |
| Next.js, Nuxt, SvelteKit and the like | **Only as a static export**, without a server of their own | [Website](#a-website) |
| A server in Go or Rust, with SQLite or files for its data | **Yes** | [Web app](#a-web-app) |
| A server in Go or Rust that needs PostgreSQL, MySQL or Redis | **Not as it is.** Change it to SQLite, or use a database on another computer | [Web app](#a-web-app) |
| A server in Node.js, Python, PHP, Ruby, Java or .NET | **No.** The server has to be written again in Go or Rust. Its pages can often stay | |
| A Docker image | **No.** What counts is the program inside: look it up in this table | |

Also good to know before you start:

- **Releases only work from public repositories on GitHub.** Everything else goes through [a branch](GIT.md).
- **One repository, one website or web app.** For several from one repository, publish each from a repository of its own.
- **Only HTTP, on one port.** Mail servers, game servers and the like don't work through it. WebSockets do.
- **If the phone is off, so is the site.**

## A website

Your release needs a `site.zip` with `index.html` at the top.

1. **Build** your site as you always do. Note the folder that the result is in, such as `dist`, `build`, `out` or `public`.
2. **Check the links.** The site gets an address of its own, so it's served from `/`, not from a folder such as `/my-project/`. If
   it was on GitHub Pages before, take out a setting such as `base`, `basePath` or `homepage`.
3. **Does it load its pages by itself in the browser?** That's a single-page app, for example with React Router. After
   installing it, turn on **Single-page app** in the website's **Settings** on the phone.
4. **Add the workflow** from [Site package format](SITE-PACKAGE.md#a-workflow-to-copy), and change the build step.
5. **Check it** [before the first release](#check-it-before-you-publish).

**From Netlify or Cloudflare Pages?** A file `_headers` [works here too](SITE-PACKAGE.md#headers-of-your-own). `_redirects` doesn't.

**An API on another server** goes on working, if that server allows requests from the new address (CORS). Never put a secret into
a website: everybody can read all of its files.

A complete example: [demo-static-generic](https://github.com/LazyDroidHost/demo-static-generic), made with Astro.

## A web app

Your release needs an `ldh-app.zip` with the program and an `ldh.json`, and its signature. An existing server in Go or Rust
usually needs these changes:

| Look for | Change it to |
| --- | --- |
| A fixed port or address | Listen on `HOST` and `PORT` from the environment. The port is another one at every start |
| Certificates and HTTPS in the program | Take them out. LazyDroidHost and Cloudflare do that. The program gets plain HTTP, and `X-Forwarded-Proto` says what the visitor used |
| Data in the folder of the program, or in `/var`, `/etc` or `/tmp` | Everything that has to stay goes into the folder `LDH_DATA`. For temporary files, use `TMPDIR` |
| Pages and pictures next to the program | Build them into the program (`embed` in Go, `rust-embed` in Rust), or find them through `LDH_APP`. An update replaces that folder |
| A config file or a `.env` | [Settings](WEB-APPS.md#settings) in `ldh.json`: the user fills them in on the phone, and the program gets them as environment variables |
| Passwords or keys in the repository | A setting: `secret` for a password that people type, `generate` for a key that only the program needs. **Then choose new ones:** the old ones stay in the history of the repository, and everybody can read that |
| Other programs that it starts, such as `ffmpeg` or `git` | Do it in the program itself. Android doesn't let it start programs from the package |
| Nothing when it has to stop | On `SIGTERM`, close the database and end within 10 seconds |
| No page that says if all is well | A [health page](WEB-APPS.md#a-health-page), so a bad update undoes itself |

**Data that you have already** doesn't come along by itself: the web app starts with an empty `LDH_DATA`, and nobody can copy files into
it. If you need the old data, build an import into the web app, for example a page where you upload the old database.

Then follow [Making one](WEB-APPS.md#making-one): build, pack, sign and publish, with a
[workflow to copy](WEB-APPS.md#a-workflow-to-copy).

A complete example: [demo-webapp-generic](https://github.com/LazyDroidHost/demo-webapp-generic), a small Go program with a
database.

## Check it before you publish

You don't need a phone for this.

**A website:** unpack the zip and look at it.

```sh
unzip -l site.zip                 # index.html is at the top, not in a folder
unzip -q site.zip -d check
cd check && python3 -m http.server 8000
```

Open `http://localhost:8000`, click around, and look for missing pictures and pages.

**A web app:** start it the way the phone does: in an empty data folder, with a port, and with a value for each setting that it needs.
In Go:

```sh
go build -o server .
mkdir -p data && cd data
HOST=127.0.0.1 PORT=8080 LDH_DATA="$PWD" LDH_APP="$PWD/.." PASSWORD=test ../server
```

Use it, stop it with Ctrl+C, start it again with another port, and see if everything is still there. If it doesn't find its pages, it
looks for them in the folder that it starts in: see the table above.

Then let [`ldh`](https://github.com/LazyDroidHost/ldh-cli#install) check the package. For this, Go can build for new phones without
the Android NDK, a big download that GitHub's machines already have:

```sh
mkdir -p build/bin/arm64-v8a && cp ldh.json build/
CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -o build/bin/arm64-v8a/server .
ldh pack build
```

`ldh` then notes that the program is built with `CGO_ENABLED=0`. That's fine for this check, but don't publish this package: let the workflow
build the real one. The program for old phones (`armeabi-v7a`) can't be built this way.

**For the first test on a phone,** publish a full release and add the website. Under **Addresses**, open the one that is **Only on
this phone**, and try everything there before you put it on the internet.

## Let an AI agent do it

Copy this into your coding agent, in the folder of your project:

```text
Make this project installable by LazyDroidHost, which runs websites and web apps on an Android phone. Read this guide, and then the one that it sends you to for this kind of project:
https://raw.githubusercontent.com/LazyDroidHost/lazy-droid-host/main/docs/BRING-YOUR-OWN.md

1. Tell me whether the project fits as a website, as a Go or Rust web app, or not without writing the server again. Say what would change, and wait for my answer.
2. Make the changes, and add the workflow that builds and publishes each release.
3. Check the result as the guide says. Tell me what you checked and what you couldn't.

Don't push, tag or publish anything unless I ask. Never print or commit a signing key.
```

**For agents:** the links here lead to files next to this one. As plain text, they are at
[SITE-PACKAGE.md](https://raw.githubusercontent.com/LazyDroidHost/lazy-droid-host/main/docs/SITE-PACKAGE.md) for a website, and
[WEB-APPS.md](https://raw.githubusercontent.com/LazyDroidHost/lazy-droid-host/main/docs/WEB-APPS.md) for a web app. If the repository is
private or not on GitHub, [GIT.md](https://raw.githubusercontent.com/LazyDroidHost/lazy-droid-host/main/docs/GIT.md) replaces their part about
publishing.
