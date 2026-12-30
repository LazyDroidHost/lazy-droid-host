# Site package format

What a GitHub release needs, so LazyDroidHost can install a website from it.

A private repository, or one that isn't on GitHub? The same files can come from a branch: see
[Private repositories and other git servers](GIT.md).

This is about websites made of files. For a program, see [Web apps with a program](WEB-APPS.md). Not sure which one fits? See
[Bring your own website or web app](BRING-YOUR-OWN.md).

**In short:** build your site, zip the result with `index.html` at the top, and attach it to a release as `site.zip`.

## The release

- It is the repository's **latest** release: published, and not a draft or pre-release.
- It has a file named **`site.zip`**.

The fixed name means the newest version is always at
`https://github.com/<owner>/<repo>/releases/latest/download/site.zip`.

If the release exists but has no `site.zip` yet, the app keeps the current version and looks again at the
next check. Workflows that upload to an existing release need that time.

## A workflow to copy

Save it as `.github/workflows/release.yml`. It's for a site that is built with `npm run build` into the folder `dist`. For
another one, change the two marked lines. For plain HTML, leave out Node.js and the build.

```yaml
name: Release

on:
  push:
    tags: ["v*"]

permissions:
  contents: write

jobs:
  release:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v7
      - uses: actions/setup-node@v7
        with:
          node-version: 26
      - run: npm ci && npm run build            # your build
      - name: Pack it
        run: |
          cd dist                               # the folder with your index.html
          zip -q -X -r ../site.zip .
          cd ..
          sha256sum site.zip > SHA256SUMS.txt
      - name: Publish the release
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          flags=(--verify-tag --generate-notes)
          # v1.0.0 is a full release. Phones skip pre-releases such as v1.0.0-beta.1.
          case "$GITHUB_REF_NAME" in *-*) flags+=(--prerelease) ;; esac
          gh release create "$GITHUB_REF_NAME" site.zip SHA256SUMS.txt "${flags[@]}"
```

Then each tag is a release:

```sh
git tag v1.0.0
git push origin v1.0.0
```

The [demo site](https://github.com/LazyDroidHost/demo-static-generic) is a complete example, which also checks its zip.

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
