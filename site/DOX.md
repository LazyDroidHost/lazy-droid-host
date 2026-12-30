# site

## Purpose
The project's website, https://lazydroidhost.lazyway.io: one page that explains the app to visitors.

## Ownership
Owns everything under `site/`, also the pictures of the apps that `../README.md` and `../docs/` show. The logo's source is `../brand/lazydroidhost-logo.svg`.

## Local Contracts
- Plain HTML and CSS without a build step. Everything in this folder is published as it is, this file included.
- A push to `main` that touches this folder updates the live website, through `../.github/workflows/pages.yml`.
- Promise only what a released version does, or mark it as planned. Keep the page in line with `../README.md` and `../docs/ROADMAP.md`.
- The page has a light and a dark theme. Colors are variables at the top of `style.css`; the app's `Theme.kt` uses the dark ones.

- Pictures of the apps are in `img/`, each as `<name>-light.webp` and `<name>-dark.webp`, 568 pixels wide with a thin edge. Show both
  with `<picture>`; the script in `index.html` switches them with the theme button.
- Take them with released apps on an emulator, never from somebody's phone. Only invented data, with addresses such as
  `192.168.1.50` and `example.com`. When a screen changes a lot, take its picture again.
- The text for AI agents is the one in `../docs/BRING-YOUR-OWN.md`. Keep both the same.
- The notice about unverified developers is here in short and in `../docs/GETTING-STARTED.md` in full. Keep both the same.

## Verification
- Open `index.html` in a browser, in both themes and at phone width.
- After publishing, look at the changed part on the live page.

## Feature Map
- **Landing page** — what the app does, pictures of it, how to start, what fits and a text for AI agents, links to the guides, and the roadmap in short. Start: `index.html`. Files: `style.css`, `logo.svg`, `og.png` (the preview when somebody shares the link, 1200 x 630 pixels), `img/`.

## Child DOX Index
- (none)
