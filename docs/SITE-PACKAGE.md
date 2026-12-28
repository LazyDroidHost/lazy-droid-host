# Site package format

What a GitHub release needs, so LazyDroidHost can install it. This is a draft until v0.1 is out.

This is about websites made of files. For a program, see [Web apps with a program](WEB-APPS.md).

The [demo site](https://github.com/LazyDroidHost/demo-static-generic) has a workflow that produces it.

## The release

- It is the repository's **latest** release: published, and not a draft or pre-release.
- It has a file named **`site.zip`**.

The fixed name means the newest version is always at
`https://github.com/<owner>/<repo>/releases/latest/download/site.zip`.

If the release exists but has no `site.zip` yet, the app keeps the current version and looks again at the
next check. Workflows that upload to an existing release need that time.

## The zip

- `index.html` is at the top of the zip, not inside a folder.
- It has only files and folders. A zip with symbolic links, absolute paths, `..` in a path, or encryption
  is refused.
- File names are UTF-8, and no path is there twice.
- Limits: 500 MB zipped, 1 GB unpacked, 20,000 files.

A refused package never replaces the version that is online. The app shows the reason, and doesn't download the
same file again unless you tap **Check now**.

## The checksum

The app compares the download with a SHA-256 before it unpacks anything. It uses the one GitHub reports
for the file, or else the `site.zip` line in the release's `SHA256SUMS.txt`. Without either, it refuses the
package.

This catches damaged and swapped downloads. It doesn't protect you from somebody who can publish releases
in your repository. [Web apps with a program](WEB-APPS.md#4-sign-it) are signed for that reason.

## How files are served

| Request | Answer |
| --- | --- |
| `/` | `index.html` |
| `/guide/` | `guide/index.html` |
| `/guide` | Redirect to `/guide/` if that folder has an `index.html`, or else `guide.html` |
| Anything missing | `404.html` with status 404, or a plain 404 if the site has none |
| Anything missing, in single-page app mode | `index.html` with status 200 |
| Hidden files, such as `/.env` | 404, except below `/.well-known/` |

Sites are served from the root of their own hostname, so links that start with `/` work.
Files are sent with an `ETag` and `Cache-Control: no-cache`: browsers keep a copy, but ask on every visit whether
it is still current. Only `GET` and `HEAD` requests are answered.
