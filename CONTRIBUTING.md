# Contributing

Bug reports, fixes and ideas are welcome. Open an
[issue](https://github.com/LazyDroidHost/lazy-droid-host/issues) before you start on something big, because
the [roadmap](docs/ROADMAP.md) is still moving.

## Build

You need **JDK 25** and the **Android SDK**. Android Studio installs both.

```sh
./gradlew assembleDebug                      # APK in app/build/outputs/apk/debug/
./gradlew testDebugUnitTest lintDebug        # unit tests and Android's own checks
```

The public address needs cloudflared, and private repositories need the small program in `git/`. CI builds both from source. Without them, the app
still builds, and says that the phone isn't supported. To include them, install **Go** and the **Android NDK**, then:

```sh
ANDROID_NDK_HOME=/path/to/ndk scripts/build-cloudflared.sh    # version: scripts/cloudflared-version.txt
ANDROID_NDK_HOME=/path/to/ndk scripts/build-git.sh            # for private repositories, from git/
```

No Android SDK? Push a branch and open a pull request. CI builds it and attaches the APK to the run, as
`lazydroidhost-debug-apk`.

The command line client has its own repository, [ldh](https://github.com/LazyDroidHost/ldh-cli).

The **Runners** in `runner/`, in which [web apps](docs/WEB-APPS.md) run, are built along with the app and travel inside of it. All five
are the same app under different names. **Count up `runner` in `gradle/libs.versions.toml` when you change anything in `runner/`**, or phones
keep the old one.

The look of the app is in `design/`. **[LDH Companion](https://github.com/LazyDroidHost/ldh-companion) has a copy of
that folder.** After a change is merged here, run `scripts/copy-design.sh <folder of ldh-companion>`, and open a pull
request there too.

Debug builds install as a separate app, "LazyDroidHost Debug", next to a release build.

To test the web server, start it in the app and forward its port to your computer. The
[demo site](https://github.com/LazyDroidHost/demo-static-generic) has checks for it:

```sh
adb forward tcp:8090 tcp:8090
npm run check-host -- http://127.0.0.1:8090    # in the demo's folder, with the demo installed
```

**Docs and website:** plain words and short sentences, for people without a technical background. The words for buttons are those of
the app. The website is `site/index.html`, without a build step. A push to `main` that changes `site/` publishes it.

## Guidelines

- **Android 9 (API 28) is the minimum.** Guard newer APIs with `Build.VERSION.SDK_INT` checks.
- **Few dependencies.** Prefer the Android SDK and what is already in use.
- **Ask for a permission only together with the feature that needs it.**
- **No secrets in plain text**, in the app's storage or its logs.
- Add unit tests for logic that doesn't need a phone.

## Releases (maintainers)

Push a version tag. The release workflow builds a signed APK, checks which key signed it, and publishes it
with its checksum.

| Tag | Published as |
| --- | --- |
| `v1.1.0-beta.1`, `v1.1.0-rc.1` | Pre-release |
| `v1.1.0` | Full release |

**Installed apps find the release by themselves**, by its tag and by the name of its APK. Don't change
`lazydroidhost-<tag>.apk`, and don't publish a tag that isn't meant for everybody on that channel: test versions get
every newer version, full versions only full ones.

To test the signing without publishing, start the workflow by hand:
`gh workflow run release.yml`.

### The signing key

Android installs an update only if it has the same signature as the installed app, so every release uses one
key. The app and its Runners also recognize each other by it. If it's lost, everybody has to uninstall and start over. It's kept outside the repository, and these
repository secrets hold a copy for the workflow:

| Secret | Content |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | The keystore file, as base64 |
| `SIGNING_KEYSTORE_PASSWORD` | Its password |
| `SIGNING_KEY_ALIAS` | `lazydroidhost` |
| `SIGNING_KEY_PASSWORD` | The same password |

The certificate's SHA-256 fingerprint is public. The workflow compares every build with it:

```text
CE:71:04:84:3A:32:96:D9:91:B6:3D:25:74:B6:12:93:D3:24:C9:0C:3A:57:49:18:A5:54:12:A9:90:3E:EB:36
```

To check an APK yourself: `apksigner verify --print-certs lazydroidhost-<version>.apk`.

## License

By contributing, you agree that your contributions are licensed under the project's
[BSD 3-Clause License](LICENSE).
