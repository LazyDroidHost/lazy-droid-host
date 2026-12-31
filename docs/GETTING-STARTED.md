# Setup guide

From an empty phone to your first website online. It takes about fifteen minutes.

**You need:**

- An Android phone with **Android 9 or newer**. An old one is fine. It doesn't need root or a SIM card.
- Wi-Fi or mobile data, and a charger.

You don't need your own website yet. This guide starts with a demo.

## 1. Install the app

1. On the phone, open the [newest release](https://github.com/LazyDroidHost/lazy-droid-host/releases/latest).
2. Under **Assets**, tap the file that ends in **`.apk`**. An APK is the installer of an Android app.
3. Open the downloaded file. Android asks whether your browser may install apps: allow it, go back, and tap
   **Install**.

The app isn't on Google Play, so Google Play Protect may show a warning about an unknown app. If you want to go on, tap
**More details**, then **Install anyway**. During 2027, Android starts to ask for
[one more step, once for each phone](#apps-from-unverified-developers).

## 2. Start it

1. Open **LazyDroidHost** and tap **Start**.
2. Allow notifications. A permanent one shows that the app is awake.
3. If a card says **Battery saving is on**, tap **Allow**. Without this, Android may cut the websites off after a while
   with the screen off.

Some brands, such as Xiaomi, Huawei, Oppo and Samsung, have battery settings of their own on top.
[dontkillmyapp.com](https://dontkillmyapp.com) shows where to find them for your phone. If there is a setting called
**Autostart** or similar, allow it for LazyDroidHost. Without it, the websites may come back late after an update or a
restart.

## 3. Install a website

A website comes from a **repository** on GitHub, which is the place where its files are kept. Its name has two parts, like
`owner/repo`. Start with the demo:

1. On the card **New website**, tap **Set up**.
2. Under **Repository**, enter `LazyDroidHost/demo-static-generic` and tap **Install**.
3. The app goes to **Overview**. After a few seconds, the version shows up under **On this phone**, marked **Live**.

Under **Addresses**, tap the address. The phone now shows the website that it serves itself.

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/add-dark.webp"><img src="../site/img/add-light.webp" alt="A new website: the name of the repository is filled in, and the button Install is below it." width="250" height="551" loading="lazy"></picture>
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/websites-dark.webp"><img src="../site/img/websites-light.webp" alt="The Websites screen of LazyDroidHost: awake, with four websites online and the visitors of each." width="250" height="551" loading="lazy"></picture>
</p>

## 4. Put it online

**To try it out**, tap the website's card, then **Settings**, and turn on **Temporary address**. After up to half a minute, an
address appears that ends in `trycloudflare.com`. Open it on another device. Anyone who has the address can see the
website. The address changes with every start.

**For good**, use an address on your own domain: [Use your own domain](OWN-DOMAIN.md).

**Only at home?** Turn on **Local network** instead. Devices on the same Wi-Fi can then open the address that appears
below it. To encrypt these connections too, see [HTTPS on your own network](HTTPS.md).

## 5. Use your own website

The phone doesn't build websites. It installs finished ones from GitHub **releases**, which are versions that you publish.
Each release needs a file named `site.zip` with the website in it.

- **Starting from zero?** With a GitHub account, open the
  [demo](https://github.com/LazyDroidHost/demo-static-generic) and select **Fork** to get your own copy. On its
  **Actions** tab, allow the workflows, which are the steps that build the website. Its
  [README](https://github.com/LazyDroidHost/demo-static-generic#readme) says how to publish a release and what to
  change for your own pages.
- **You have a website or web app already?** [Bring your own](BRING-YOUR-OWN.md) says if it fits and what to change. An AI
  agent can do it for you: there is a text to copy.
- **Your repository is private, or not on GitHub?** That works too, with a key or a password: see
  [Private repositories and other git servers](GIT.md).

Then enter your repository in the app: on the website's **Settings**, tap **Change**. From now on, publish a new release, and
the phone installs it within about 15 minutes.

**More than one website?** Tap **Add a website**. Each one gets its own port, which is its door number on the phone.
**Change order** lets you drag them into the order you like.

**A name of your own?** A website is called like its repository. For another name, open its **Settings**, and enter one under **Name**. Only you see it.
The **ID** below it stays the same, whatever the website or its repository is called. So it's the safest way to say which website you mean, for example in
a script with [`ldh`](ADMIN.md#the-command-line).

**A web app instead of a website?** You add it the same way. [Web apps with a program](WEB-APPS.md#on-the-phone) says what else
the phone asks you.

## 6. Leave the phone alone

- **Keep it plugged in**, somewhere cool. A battery that is always full ages faster and can swell, so look at the phone
  now and then. If it can limit charging to 80%, turn that on.
- **After a restart**, the websites come back by themselves. If the phone has a screen lock, unlock it once first.
- **The notification comes back** when you swipe it away, as long as the websites are online. To end both, tap **Stop**. If the
  [admin page](ADMIN.md) is on, the notification stays for it.
- **To check on it**, open the app. It shows the last problems, also those that solved themselves. While the websites are
  asleep, everything about them is grey.
- **To see who visits**, and how much of the phone the websites need, open [**Statistics**](STATISTICS.md).
- **To find out what happened**, for example last night, read the [**logs**](LOGS.md).
- **To manage it from your computer**, switch on the [admin page](ADMIN.md) under **Connect**. For another Android phone,
  there is [LDH Companion](https://github.com/LazyDroidHost/ldh-companion).
- **Dark or light?** The app follows the phone. Under **Settings** > **Look**, you can choose one.

## Update the app

The app looks for new versions of itself and shows a notification. Tap **Update** at the top of **Websites**. The first
time, Android asks you to allow the app to install apps. It only installs its own updates.

With Android 12 or newer, the phone can do this alone: under **Settings** > **This app**, select **Install automatically**. During an
update, the websites are offline for a few seconds, and temporary addresses change.

**Had you installed a test version**, such as `v1.0.0-rc.3`? It moves on to the next full version by itself. From then on, you only
get full versions.

## Apps from unverified developers

**During 2027, Android starts to ask for one more step.** Google is making Android check who has made an app, also if it
doesn't come from Google Play. LazyDroidHost isn't registered with Google. Once the check reaches your phone, Android only
installs and **updates** the app after you have allowed apps from unverified developers. You do that **once for each phone**, for
all such apps:

1. Turn on the phone's **Developer options**, and allow apps from unverified developers there.
2. Confirm that nobody is telling you to do this, and restart the phone.
3. **Come back after a day.** Confirm with your fingerprint, face or PIN, and allow it for 7 days or indefinitely. For updates,
   choose indefinitely.
4. Install the app. Android still warns you that the developer is unverified: tap **Install anyway**.

You can turn **Developer options** off again afterwards. Installing over USB with `adb` works without any of this.

The same goes for the [Runners](WEB-APPS.md#what-a-runner-is), which web apps need, and for
[LDH Companion](https://github.com/LazyDroidHost/ldh-companion). Whether **Install automatically** still works without a tap then,
we don't know yet.

Google starts with a few app stores in January 2027, and adds other ways to install over several months, without a date for
each country. If you want to be ready, do it before you need it, above all on a phone that is hard to get to. This is what
Google said in December 2026: see its
[questions and answers](https://developer.android.com/developer-verification/guides/faq#advanced-flow).

## Move to another phone

1. On the old phone, under **Settings** > **Backup**, tap **Save to a file**. Send the file to the new phone, for example by email. There
   are no passwords in it.
2. On the old phone, turn off **Admin page** under **Connect**, if it's on. Then tap **Stop**. Otherwise both phones use the
   tunnel for your own domain.
3. On the new phone, do steps 1 and 2 of this guide. Then tap **Restore** and choose the file. The websites that were on
   the new phone are replaced, and the ones from the backup are downloaded again.
4. If you use your own domain, enter the [token](OWN-DOMAIN.md#step-1-get-a-token) again. Your addresses stay the same.
5. If you use [HTTPS](HTTPS.md), add the certificates again, and choose them for your websites.
6. If you use [git servers](GIT.md), enter their logins again: the app marks them under **Settings** > **Git servers**.

It's worth saving a backup even if you don't plan to move. Phones break.

## If something is stuck

| What you see | What to do |
| --- | --- |
| Android doesn't install the app: "App not installed" | Check that the phone has Android 9 or newer, and some free space |
| Android says that the developer isn't verified, also during an update | Allow such apps once on this phone: [Apps from unverified developers](#apps-from-unverified-developers) |
| "... has no full release yet" | On GitHub, publish a release that isn't a draft or a pre-release |
| "... has no site.zip yet" | The release needs a file with exactly that name. If GitHub is still building it, wait a few minutes |
| Something about a git server, a branch or an SSH key | See [the guide for git servers](GIT.md#if-it-doesnt-work) |
| The temporary address doesn't open | Some networks and ad blockers block `trycloudflare.com`. Try it on mobile data |
| The temporary address is gone | It changes with every start. For one that stays, use [your own domain](OWN-DOMAIN.md) |
| The website goes offline at night | Look at the battery settings in step 2. The [log of the app](LOGS.md) says since when, and often why |
| The websites stay offline after an update or a restart | Open the app, and they come back. Then allow **Autostart** and turn battery saving off for the app, as in step 2 |
| "Port ... can't be opened" | Another app uses it. Change the port in the website's **Settings** |
| "Android didn't install it" during an update | Download the APK from the [newest release](https://github.com/LazyDroidHost/lazy-droid-host/releases/latest) and open it. Your settings stay |

Still stuck? Open an [issue](https://github.com/LazyDroidHost/lazy-droid-host/issues), with the version from **This
app** and what the app says.
