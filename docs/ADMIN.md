# Manage the phone from elsewhere

The app has an **admin page**: a website for you alone, to manage the phone from a browser on another device. The same
works from [another Android phone or tablet](#from-another-android-device), and from the command line, with a small program
called `ldh`. Both can manage several phones.

You can start and stop your websites, add, change and remove them, install releases, go back to an older version, see the [statistics](STATISTICS.md)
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

**Keep this key secret, and guard it like your home network.** Whoever has it can replace your websites, and install
[web apps](WEB-APPS.md), which are programs that run on your phone, inside your network. Over HTTPS on the local network, it can also
change the tunnel token of your own domain. So use [HTTPS](HTTPS.md) on the local network, and
[Cloudflare Access](#protect-it-with-cloudflare-access) over the internet. For a program that only watches, there is
[a key that can only read](#a-key-that-can-only-read).

The page looks and works like the app: tap a website for everything about it. While the websites are asleep, or the phone
doesn't answer, everything about them is grey. Under **Settings** > **Look**, you can choose dark or light for this browser.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/admin-page-dark.webp"><img src="../site/img/admin-page-light.webp" alt="The admin page in a browser: battery, processor, memory and storage of the phone, and its four websites." width="800" height="427" loading="lazy"></picture>
</p>

> **On the local network, the key isn't encrypted on its way, unless you turn on [HTTPS](HTTPS.md).** The switch is in the
> same card. Without it, use the local network only if you trust it, such as your own Wi-Fi at home. The admin page and the
> app, under **Websites**, remind you of that. Through your own domain, everything is encrypted.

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

**For `ldh` and LDH Companion**, which can't read emails, add a service token:

1. Under **Zero Trust** > **Access controls** > **Service credentials** > **Service Tokens**, select
   **Create Service Token**. Copy the client ID and the client secret, which is shown only once.
2. In the application, add a second policy with the action **Service Auth**, and include that service token.
3. Log in with `ldh login https://phone-admin.example.com`. It notices Access by itself, and asks for both and for the key.
   In LDH Companion, turn on **Cloudflare Access** in the form for the phone.

Service tokens run out, by default after a year.

## From another Android device

**LDH Companion** is an app for the phone or tablet in your hand. It shows how your phones are, their websites and logs,
and can change most things. How to install it is on its own page:
**[github.com/LazyDroidHost/ldh-companion](https://github.com/LazyDroidHost/ldh-companion#install)**.

Then connect, with the address of the admin page and the key. What it can't do is on the admin page and in `ldh`.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/companion-list-dark.webp"><img src="../site/img/companion-list-light.webp" alt="LDH Companion on another phone: how the phone at home is, and its websites." width="250" height="551" loading="lazy"></picture>
</p>

## A key that can only read

For a program that only watches the phone, such as a dashboard, make a second key: in the **Admin page** card, next to
**Read-only key**, tap **Create**. It's shown only once too.

- It can see what the admin page shows: how the phone is, the websites, statistics, logs and settings, and a backup. The logs have the
  addresses of the pages that visitors opened.
- **It can't change anything**, also not start or stop the websites.
- It can't see what the program of a [web app](WEB-APPS.md) printed. Some programs print a password or a link to log in there.
- It works with `ldh`, LDH Companion, the admin page and the [API](API.md). A change is refused with a message.
- **Remove** ends it at once. To replace it, create it again. The main key stays as it is, and a new main key doesn't change this one.

## Asleep, but still there

**Stop** puts all websites to sleep. Nobody can open them then, but the admin page stays open, so you can wake them up from
anywhere: with **Start** on the admin page, with `ldh start`, or on the phone. The tunnel for your own domain stays connected too.

- The notification stays, and says that the websites are asleep. The app needs a little battery for that.
- After a restart of the phone, the websites are still asleep, and the admin page is open again. That needs
  **Start with the phone**, under **Settings**.
- **To end everything**, turn off **Admin page** and tap **Stop**.

## The command line

`ldh` is one file for macOS, Linux and Windows. It has its own page, with the download, how to install it, and all commands:
**[github.com/LazyDroidHost/ldh-cli](https://github.com/LazyDroidHost/ldh-cli#install)**.

Then connect, with the address of the admin page:

```sh
ldh login http://192.168.1.50:8089
ldh status
```

If HTTPS is on, use the address with `https`. With a certificate that the phone made itself, `ldh` and LDH Companion show its
fingerprint the first time, and you compare it with the one in the app.

To write your own program, see the [API](API.md).

## What it can't do

- **End the app.** Nobody could reach it to start it again. **Stop** only puts the websites to sleep.
- **Change the admin page**: its keys, port, local network or HTTPS. That's only in the app, so nobody who finds a key can open
  further doors with it.
- **Add or replace a certificate** for [HTTPS](HTTPS.md). Its key would have to travel. You can only choose one for a website.
- **Switch off your own domain, or change its token, while you're connected through it.** You would cut yourself off.
  The answer is an error with the number `409`.
- **Change or remove the tunnel token without HTTPS.** Others on the network could read it on its way. Turn on [HTTPS](HTTPS.md) and use the address
  with `https` on the local network, or enter the token in the app on the phone. Every address with `http` gets the error `403`,
  also `http://127.0.0.1` on the phone itself.
- **Install a Runner** for a [web app](WEB-APPS.md#what-a-runner-is). Android asks whoever is at the phone.
- **Update the app or its Runners on Android 11 or older**, or before you allowed it to install apps. Somebody then has to tap
  **Update** on the phone.

## If it doesn't work

| What you see | What to do |
| --- | --- |
| The page doesn't open | Is **Admin page** on, and does the app show its notification? From another device, **Local network** has to be on, or a route set up |
| It doesn't open on the same Wi-Fi | Guest networks often keep devices apart. Use another network, or your own domain |
| The browser says the connection isn't private | That's normal with a certificate that the phone made itself. [Compare the fingerprint](HTTPS.md#the-warning-in-the-browser) first |
| The address with `http` stopped working | HTTPS is on. Use the address with `https` that the app shows |
| "The key is missing or wrong" | Somebody created a new key. Create another one in the app |
| "The read-only key can't change anything" | Log in with the main key, the one from switching on the admin page |
| "Cloudflare Access is in front of the phone" | `ldh` and LDH Companion need a service token, see [above](#protect-it-with-cloudflare-access) |

**Did a key get into the wrong hands?** Tap **New key** in the app, or **Remove** for the read-only key. The old one stops working at once.
