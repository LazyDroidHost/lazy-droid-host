# Use your own domain

Puts your site at an address like `https://www.example.com`, through a Cloudflare Tunnel. It takes about ten
minutes, and you only do it once. The app shows the same steps in short.

**You need** a [Cloudflare account](https://dash.cloudflare.com/sign-up), and a domain that is
[set up in it](https://developers.cloudflare.com/fundamentals/manage-domains/add-site/). The free plan is enough.

No domain yet? Choose **Temporary address** in the app to try it out without an account.

## Step 1: get a token

The token is what lets this phone connect to your Cloudflare account. **Keep it secret.** Anyone who has it can
receive your site's visitors.

1. In Cloudflare, open [**Networking** > **Tunnels**](https://dash.cloudflare.com/?to=/:account/tunnels).
2. Select **Create Tunnel**, enter any name, for example `phone`, and select **Create Tunnel** again.
3. Pick any operating system. Cloudflare shows an install command with a long text that starts with `eyJ`. That
   text is the token.
4. Copy the command, but **don't run it anywhere**. The phone takes the place of that computer.
5. In the app, choose **My own domain**, paste the whole command, and tap **Save**. The app picks out the token.
6. Start the web server in the app, if it isn't running. After up to half a minute, the app says **Connected**.

**Is the tunnel there already?** Select it, and copy the token from the **Tunnel token** card on its **Overview** tab.
Use one tunnel per phone: if two devices share one, visitors land on either of them.

## Step 2: choose the address

The phone is now connected, but Cloudflare doesn't know yet which address belongs to it. This is called a route.

1. In Cloudflare, open [**Networking** > **Tunnels**](https://dash.cloudflare.com/?to=/:account/tunnels) and select
   your tunnel.
2. On the **Routes** tab, select **Add route**, then **Published application**.
3. Choose your **domain**, and enter a **subdomain** such as `www`. Leave the path empty.
4. As the **Service URL**, enter `http://localhost:8090`. If you changed the port in the app, use that one.
5. Select **Add route**.

The address shows up in the app by itself.

## If it doesn't work

| What you see | What to do |
| --- | --- |
| "Cloudflare doesn't accept the token" | The tunnel was deleted, or its token was replaced. Copy the token again |
| "Cloudflare sends visitors to ..., which isn't this app" | On the tunnel's **Routes** tab, change the service URL to the one the app shows. It starts with `http`, not `https` |
| Cloudflare can't add the route | There is already a DNS record with that name. Delete it under **DNS**, or pick another subdomain |
| The app says "Connected", but the browser shows a Cloudflare error | Check that the web server in the app is running |
| It never connects | The network may block port 7844, which the tunnel needs. Try mobile data |

Cloudflare moves things around now and then. If the names here don't match, see
[Cloudflare's own guide](https://developers.cloudflare.com/tunnel/get-started/), and please open an
[issue](https://github.com/LazyDroidHost/lazy-droid-hosting/issues).
