# runner

## Purpose
The Runners: small apps in which web apps run, so that Android keeps them apart from LazyDroidHost, from the rest of the phone, and from each other.

## Ownership
Owns everything under `runner/`, with the interface in `src/main/aidl/` that `../app/` also uses. When to run what is decided in `../app/src/main/java/io/github/lazydroidhost/app/program/`.

## Local Contracts
- All Runners are the same app under different names. Never change the names `io.github.lazydroidhost.runner1` to `runner5` or the signing key: the data of web apps is in there.
- Count up `runner` in `../gradle/libs.versions.toml` with every change in this folder. Otherwise phones keep the old one. Without a change here, leave it: an update of a Runner restarts its web app.
- An older Runner has to work with a newer app, because the user may not update it. Only add methods at the end of `IRunner.aidl`, and never change one.
- Only the app with the right name **and** the same signature may use it. Every call checks that, not only the first one.
- A Runner may only use the network. Think twice before it gets another permission: every web app gets it too.
- An update of a web app never touches its data. Only `remove` deletes it.
- Since Android 10, an app can't start a file from its own storage. Android's loader, `/system/bin/linker64`, still can, so programs start through it. Android 9 has no such way, and starts them directly. Keep both.
- No libraries. Each Runner has to stay tiny, because the app carries all of them.

## Verification
- From the repository root: `./gradlew :runner:lintRunner1Debug :app:assembleDebug :app:assembleRelease`.
- There are no unit tests: try changes on emulators with Android 9 (API 28), 10 (API 29) and the newest one, which start programs in different ways. Check start, stop, crash, update, removal, and that a web app can't read the files of another Runner.

## Feature Map
- **Run a program** — takes the files of a web app, starts and ends its program, and hands on what it prints. Start: `src/main/java/io/github/lazydroidhost/runner/RunnerService.kt`. Files: `src/main/aidl/`.
- **Several Runners** — one app under five names, carried inside of the main app. Start: `build.gradle.kts`. Files: `src/main/AndroidManifest.xml`, `../app/build.gradle.kts`, `../gradle/libs.versions.toml`.

## Child DOX Index
- (none)
