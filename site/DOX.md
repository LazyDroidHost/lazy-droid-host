# site

## Purpose
The project's website, https://lazydroidhost.lazyway.io: one page that explains the app to visitors.

## Ownership
Owns everything under `site/`. The logo's source is `../brand/lazydroidhost-logo.svg`.

## Local Contracts
- Plain HTML and CSS without a build step. Everything in this folder is published as it is, this file included.
- A push to `main` that touches this folder updates the live website, through `../.github/workflows/pages.yml`.
- Promise only what a released version does, or mark it as planned. Keep the page in line with `../README.md` and `../docs/ROADMAP.md`.
- The page has a light and a dark theme. Colors are variables at the top of `style.css`; the app's `Theme.kt` uses the dark ones.

## Verification
- Open `index.html` in a browser, in both themes and at phone width.
- After publishing, look at the changed part on the live page.

## Feature Map
- **Landing page** — what the app does, how to prepare a site, and the roadmap in short. Start: `index.html`. Files: `style.css`, `logo.svg`, `og.png`.

## Child DOX Index
- (none)
