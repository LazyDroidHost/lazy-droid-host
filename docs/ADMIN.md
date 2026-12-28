# Manage the phone from elsewhere

The app has an **admin page**: a website for you alone, to manage the phone from a browser on another device. The same
works from the command line, with a small program called `ldh`.

You can add, change and remove websites, install releases, go back to an older version, see the [statistics](STATISTICS.md)
and [logs](LOGS.md), change settings, save a backup, and update the app.

## Switch it on

It's off until you want it. In the app, under **Connect**:

1. Turn on **Admin page**. The app shows a **key**, for example `ldh-7k3m-…`. It's the password.
2. Tap **Copy**, or write it down. **It's shown only once.** If you lose it, tap **New key**. The old one then stops working.
3. Choose how to get there:

| From | How |
| --- | --- |
| The phone itself | Open `http://127.0.0.1:8089` in its browser |
| Your own network | Turn on **Local network** in the same card. The app shows the address, for example `http://192.168.1.50:8089` |
| Anywhere | Through your own domain, see [below](#from-anywhere) |

Open the address and enter the key. Capitals, spaces and dashes don't matter.

> **On the local network, the key isn't encrypted on its way.** Use that only on a network you trust, such as your own
> Wi-Fi at home. Through your own domain, everything is encrypted.

## From anywhere

You need the tunnel for [your own domain](OWN-DOMAIN.md). Then give the admin page an address, as for a website:

1. In Cloudflare, open your tunnel, and on the **Routes** tab, select **Add route**, then **Published application**.
2. Choose your domain, and a subdomain of its own, for example `phone-admin`.
3. As the **Service URL**, enter `http://localhost:8089`, and select **Add route**.

The address shows up in the app. **Local network** can stay off.

### Protect it with Cloudflare Access

Now anyone on the internet can open the login page. The key is far too long to guess, so they don't get in. It's still
better if they don't even see it, for example if one day the app has a security hole. **Cloudflare Access** checks who
somebody is before a request reaches your phone. It's free for up to 50 people.

1. In the [Cloudflare dashboard](https://dash.cloudflare.com/), open **Zero Trust** > **Access controls** >
   **Applications**, and select **Create new application**, then **Self-hosted and private**.
2. Select **Add public hostname**, and enter the address of your admin page.
3. Under **Access policies**, create a policy with the action **Allow**, and include your own email address.
4. Select **Create**.

Before it shows the page, Cloudflare now asks for your email address and sends you a code. After that, the page asks for the key as before.

**For `ldh`**, which can't read emails, add a service token:

1. Under **Zero Trust** > **Access controls** > **Service credentials** > **Service Tokens**, select
   **Create Service Token**. Copy the client ID and the client secret, which is shown only once.
2. In the application, add a second policy with the action **Service Auth**, and include that service token.
3. Log in with `ldh login --access https://phone-admin.example.com`. It asks for both, and for the key.

Service tokens run out, by default after a year.

## The command line

`ldh` is one file for macOS, Linux and Windows. Download it from the
[Releases page](https://github.com/LazyDroidHost/lazy-droid-hosting/releases):

| Computer | File |
| --- | --- |
| Mac with an Apple chip | `ldh-macos-arm64` |
| Mac with an Intel chip | `ldh-macos-amd64` |
| Linux | `ldh-linux-amd64`, or `ldh-linux-arm64` for a Raspberry Pi and the like |
| Windows | `ldh-windows-amd64.exe` |

On macOS and Linux, allow it to run, and put it where your shell finds it:

```sh
chmod +x ldh-macos-arm64
sudo mv ldh-macos-arm64 /usr/local/bin/ldh
```

If macOS says that it can't check the program, run `xattr -d com.apple.quarantine /usr/local/bin/ldh` once.

Then connect, with the address of the admin page:

```sh
ldh login http://192.168.1.50:8089
ldh status
```

| Command | What it does |
| --- | --- |
| `ldh status` | Shows the phone and its websites |
| `ldh show blog` | Shows one website, with its versions |
| `ldh add me/blog` | Adds a website and installs its newest release |
| `ldh install blog` | Installs the newest release now, and waits for it |
| `ldh check blog` | Only looks for a new release |
| `ldh rollback blog` | Goes back to the version before, or to the one you name |
| `ldh set blog port=8095 local-network=on` | Changes settings of a website |
| `ldh set blog position=1` | Moves a website to the top of the list |
| `ldh remove blog` | Removes a website from the phone |
| `ldh stats`, `ldh stats blog` | Shows visits, errors, and what the app needs. Add `--range 7d`, `30d` or `12m` for more than 24 hours |
| `ldh clear-stats blog` | Deletes these numbers, for one website or without a name for all |
| `ldh logs`, `ldh logs blog` | Shows the log of the app, or of a website. Add `--errors`, `--no-bots`, `--lines 500`, or `--follow` to watch what happens |
| `ldh clear-log blog` | Deletes this log, or without a name that of the app |
| `ldh logs blog --output` | Shows what the program of a [web app](WEB-APPS.md) has printed |
| `ldh set blog runner=1` | Lets a new web app share a Runner with others |
| `ldh app-settings blog` | Shows what a [web app](WEB-APPS.md#its-settings) wants to know, and your answers |
| `ldh app-settings blog SMTP_PORT=25 SMTP_PASSWORD` | Changes them. For a secret, give only its name, and `ldh` asks for it |
| `ldh settings app-updates=automatic` | Shows or changes the settings of the app |
| `ldh token` | Enters a new tunnel token |
| `ldh backup phone.json`, `ldh restore phone.json` | Saves and restores the websites and settings |
| `ldh update` | Updates the app |
| `ldh new-key`, `ldh pack`, `ldh sign` | For [making a web app](WEB-APPS.md#making-one). They need no phone |

A website is its repository, name, port or ID. `ldh help` has the rest. Add `--json` for programs.

`ldh login` saves the key in a file that only your user can read. In a script, set `LDH_URL` and `LDH_KEY` instead, and
for Cloudflare Access `LDH_ACCESS_ID` and `LDH_ACCESS_SECRET`. For example, a release workflow can end with
`ldh install blog`, so nobody waits 15 minutes for the phone to notice.

To write your own program, see the [API](API.md).

## What it can't do

- **Start or stop the app.** After a stop, nobody could reach it to start it again.
- **Change the admin page**: its key, port or local network. That's only in the app, so nobody who finds a key can open
  further doors with it.
- **Switch off your own domain, or change its token, while you're connected through it.** You would cut yourself off.
- **Install a Runner** for a [web app](WEB-APPS.md#what-a-runner-is). Android asks whoever is at the phone.
- **Update the app on Android 11 or older**, or before you allowed it to install apps. Somebody then has to tap
  **Update** on the phone.

## If it doesn't work

| What you see | What to do |
| --- | --- |
| The page doesn't open | Is the app awake, and **Admin page** on? From another device, **Local network** has to be on, or a route set up |
| It doesn't open on the same Wi-Fi | Guest networks often keep devices apart. Use another network, or your own domain |
| "The key is missing or wrong" | Somebody created a new key. Create another one in the app |
| "Cloudflare Access is in front of the phone" | `ldh` needs a service token, see [above](#protect-it-with-cloudflare-access) |

**Did a key get into the wrong hands?** Tap **New key** in the app. The old one stops working at once.
