# design

Sub-root: an Android library with a build of its own, used by two apps in two repositories.

## Purpose
The look of LazyDroidHost and LDH Companion: colors, symbols, the droid, headers, cards, charts, and how numbers are written.

## Ownership
Owns everything under `design/`. **Its home is `LazyDroidHost/lazy-droid-host`.** The folder in `LazyDroidHost/ldh-companion` is an identical copy, made by `scripts/copy-design.sh` of the home. Never edit the copy.

Paths below are relative to `src/main/java/io/github/lazydroidhost/design/`, unless they start with `src/`.

## Local Contracts
- Knows nothing of either app: no phone, no website server, no API. An app hands over plain values, such as `Stats` and `Usage`.
- Both apps have to build with it, so the names in both `gradle/libs.versions.toml` have to exist in each of them. No dependencies beyond Compose and what both apps have.
- Both looks, dark and light, are always done together. Colors come from `Theme.kt` and nowhere else.
- Grey means that nothing is happening: asleep, or no answer. It's never used for something that works.
- `Palette.series` is for telling websites apart, in this order, also where a ring closes. The colors are checked for color blindness and for contrast with the cards. Check again before you change one. A website has the color of its place in the list, and all after the last color share one.
- `good`, `warn` and the error color are only for good and bad news, always with a symbol and a word.
- A chart only repeats what is also there as text. For a screen reader, it's silent or one sentence.
- The title font is only for words. Numbers use `NumberStyle` or the font of the device.

## Work Guidance
- Never put two groups of round buttons (`Choice`) right below each other: they look like one list. The first one is a `Picker` then.
- A new symbol is one line in `Symbol.kt`: a path on a square of 24, drawn as a line of 2 with round ends.
- Cards that stand in two columns go to the shorter side, and keep it while they grow. That is only for cards without an order. A list, such as the websites or the phones, gets `Modifier.inRows()` on each card, so it reads from left to right and then down. What belongs to the whole page, or above and below a list, gets `Modifier.wholeWidth()` or stands in `WholeWidth { }`.
- The admin page places its cards the same way: `arrange()` in `app/src/main/assets/admin/app.js` of the home. Change both together.
- Text is English, written directly in the code.

## Verification
- From the repository root: `./gradlew :design:testDebugUnitTest :design:lintDebug`.
- Look at a change in both apps, in dark and light, on a phone and on a wide screen (for example 1968 x 2184 pixels), with Android 9 and 16.

## Feature Map
- **Dark and light** — the colors, the title font, and what the user chose. Start: `Theme.kt`. Files: `src/main/res/font/`, `SPACE-GROTESK-LICENSE.txt` in this folder.
- **Header and droid** — the colored top of each screen, with the droid that shows where somebody is. Start: `Page.kt`. Files: `Droid.kt`.
- **Pages and menu** — cards in one or two columns, and the menu at the bottom or at the side. Start: `Page.kt`. Files: `Menu.kt`.
- **Small parts** — rows, switches, choices, lists to open, tiles and buttons. Start: `Parts.kt`. Files: `Symbol.kt`.
- **Charts** — rings, the donut, bars, curves, and columns over time. Start: `Charts.kt`.
- **Statistics cards** — the numbers of all websites or of one. Start: `Statistics.kt`. Files: `Charts.kt`, `Formats.kt`.
- **Numbers as text** — counts, sizes, times and countries. Start: `Formats.kt`.

## Child DOX Index
- (none)
