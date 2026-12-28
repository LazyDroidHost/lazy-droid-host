# API

What the [admin page](ADMIN.md) and `ldh` use, for your own programs. It answers at the address of the admin page, below
`/api/v1/`.

```sh
curl -H "Authorization: Bearer ldh-7k3m-..." http://192.168.1.50:8089/api/v1/status
```

- **Every request needs the key**, as `Authorization: Bearer <key>`. Without it, the answer is 401.
- Requests and answers are JSON. Times are in milliseconds since 1970, by the phone's clock.
- An error has a status from 400 on, and `{"error": "What went wrong."}`, written for people.
- Within `v1`, answers only get new fields. Ignore the ones you don't know.

| Request | What it does |
| --- | --- |
| `GET status` | Everything at once: app, phone, domain, settings, websites and last problems |
| `GET sites` | All websites |
| `POST sites` | Adds one, and installs its newest release. Needs `repo`; takes all fields of `PATCH` |
| `GET sites/<id>` | One website |
| `PATCH sites/<id>` | Changes the fields you send. A new `repo` is installed right away |
| `DELETE sites/<id>` | Removes it with all its versions |
| `POST sites/<id>/check` | Looks for a new release |
| `POST sites/<id>/install` | Looks for a new release and installs it |
| `POST sites/<id>/versions/<version id>/activate` | Goes live with a version that is on the phone |
| `GET settings`, `PATCH settings` | `startWithPhone`, `appUpdates`, `ownDomain`, and to write only: `tunnelToken` |
| `POST app/check`, `POST app/install` | Looks for a new version of the app, and installs it |
| `GET backup`, `PUT backup` | The websites and settings as a file. `PUT` replaces all websites |

## A website

```json
{
  "id": "main",
  "name": "blog",
  "repo": "me/blog",
  "port": 8090,
  "updates": "automatic",
  "singlePageApp": false,
  "localNetwork": false,
  "temporaryAddress": false,
  "live": "v1.2.0",
  "available": null,
  "versions": [
    { "id": "v1.2.0-3b493402", "tag": "v1.2.0", "repo": "me/blog", "installedAt": 1798434609278, "live": true }
  ],
  "addresses": [{ "kind": "domain", "url": "https://blog.example.com" }],
  "activity": "idle",
  "percent": null,
  "checkedAt": 1798434665612,
  "problems": []
}
```

- `PATCH` takes `repo`, `port`, `updates` (`automatic`, `ask` or `off`), `singlePageApp`, `localNetwork` and
  `temporaryAddress`. A request with a mistake changes nothing.
- `kind` is `domain`, `temporary` or `local`.
- `activity` is `idle`, `checking`, `downloading` or `unpacking`.

## Things that take a while

`check`, `install` and `activate` answer 202 right away and go on in the background. To wait for a check or an install, ask
for the website until `activity` is `idle` and `checkedAt` has changed. Then `problems` says whether it worked.

While the app updates itself, nobody answers for a few seconds.

## Refused with 409

- `ownDomain: false`, a `tunnelToken`, or a backup without your own domain, if the request came through the tunnel. It would
  cut off whoever sent it.
- `app/install`, if somebody has to be at the phone for it, or if there is no newer version.
- `check` and `install` for a website without a repository.
