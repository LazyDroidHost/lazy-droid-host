# Use your own domain

Puts your websites at addresses like `https://www.example.com`, through a Cloudflare Tunnel. It takes about ten
minutes. The app shows the same steps in short. If the app isn't on your phone yet, start with the
[setup guide](GETTING-STARTED.md).

**All websites on the phone share one tunnel.** You do step 1 once, and step 2 for each website.

**You need** a [Cloudflare account](https://dash.cloudflare.com/sign-up), and a domain that is
[set up in it](https://developers.cloudflare.com/fundamentals/manage-domains/add-site/). The free plan is enough.

No domain yet? Turn on **Temporary address** in a website's **Settings** to try it out without an account.

## Step 1: get a token

The token is what lets this phone connect to your Cloudflare account. **Keep it secret.** Anyone who has it can
receive your site's visitors.

1. In Cloudflare, open [**Networking** > **Tunnels**](https://dash.cloudflare.com/?to=/:account/tunnels).
2. Select **Create Tunnel**, enter any name, for example `phone`, and select **Create Tunnel** again.
3. Pick any operating system. Cloudflare shows an install command with a long text that starts with `eyJ`. That
   text is the token.
4. Copy the command, but **don't run it anywhere**. The phone takes the place of that computer.
5. In the app, under **Connect**, turn on **My own domain**, paste the whole command, and tap **Save**. The app picks out the token.
6. Tap **Start**, if the app isn't awake yet. After up to half a minute, the app says **Connected**.

**Is the tunnel there already?** Select it, and copy the token from the **Tunnel token** card on its **Overview** tab.
Use one tunnel per phone: if two devices share one, visitors land on either of them.

## Step 2: choose the address of each website

The phone is now connected, but Cloudflare doesn't know yet which address belongs to which website. That is called a
route. Each website has its own port, and the route leads there.

1. In Cloudflare, open [**Networking** > **Tunnels**](https://dash.cloudflare.com/?to=/:account/tunnels) and select
   your tunnel.
2. On the **Routes** tab, select **Add route**, then **Published application**.
3. Choose your **domain**, and enter a **subdomain** such as `www`. Leave the path empty.
4. As the **Service URL**, enter `http://localhost:` and the port of the website. The first one has `8090`. Open the
   website's **Settings** in the app to copy the whole URL.
5. Select **Add route**.

The address shows up in the app by itself. For the next website, add another route to the same tunnel:

| Address | Service URL |
| --- | --- |
| `www.example.com` | `http://localhost:8090` |
| `blog.example.com` | `http://localhost:8091` |

<p align="center">
  <picture><source media="(prefers-color-scheme: dark)" srcset="../site/img/connect-dark.webp"><img src="../site/img/connect-light.webp" alt="The Connect screen: this phone, Cloudflare and everyone are connected, with the address of each website below." width="250" height="551" loading="lazy"></picture>
</p>

## If it doesn't work

| What you see | What to do |
| --- | --- |
| "Cloudflare doesn't accept the token" | The tunnel was deleted, or its token was replaced. Copy the token again |
| An address "→ port ..., which no website here uses" | On the tunnel's **Routes** tab, change the service URL to the port of the right website. This also happens after you change a port in the app |
| "No address yet", although you added a route | The service URL has to start with `http`, not `https`, and lead to `localhost` |
| Cloudflare can't add the route | There is already a DNS record with that name. Delete it under **DNS**, or pick another subdomain |
| The app says "Connected", but the browser shows a Cloudflare error | The websites may be asleep: tap **Start** in the app. If they're awake, open the website on the phone itself, to see if it answers there |
| It never connects | The network may block port 7844, which the tunnel needs. Try mobile data |

Cloudflare moves things around now and then. If the names here don't match, see
[Cloudflare's own guide](https://developers.cloudflare.com/tunnel/get-started/), and please open an
[issue](https://github.com/LazyDroidHost/lazy-droid-host/issues).
