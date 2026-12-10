---
name: ichor-docs
description: Keep the website, the docs, the ten languages, the store listings, the changelog and the screenshots in sync after a release. Use when the user says "docs", "update the website", "sync the translations", "store listing", "changelog", "screenshots", or "/ichor-docs".
---

# Ichor: site, docs, i18n, store and screenshots after a release

Repo `cyrinux/ichor`, the main checkout (first entry of `git worktree list`). The English pages in `docs/` are
the hand-edited source of truth; everything else is **generated or synced from them** and
committed. This skill runs the generators, fixes what they flag, and ships one PR - it is what
`/ichor-release` does not cover once the tag is out.

## Arguments

- empty → everything below, for the newest release
- `site` → the website and `docs/` only
- `store` → the Google Play / App Store listings only
- `changelog` → the in-app changelog and the announcement notes only
- `screenshots` → refresh the website and store screenshots
- `roadmap` → the funded-features list
- `--dry-run` → print what would change, write and push nothing

## Surfaces and their generators

| Surface | Source | Command |
|---|---|---|
| Website `docs/<lang>/` | `docs/*.html` + `docs-i18n/<lang>.json` | `just site` (build), `just site --sync` (add missing keys), `just site --check` (fail on missing/empty/unused) |
| Reference pages `docs/plugins/`, `docs/runbooks/` | `docs/plugins.md`, `docs/runbooks.md` | `just site-reference` |
| Android strings | `app/src/main/res/values/strings.xml` → 9 `values-*` | `just i18n-check` |
| iOS strings | `ios/**/Localizable.xcstrings` | `just i18n-check` (same catalogs) |
| Unused strings | any Android key no code/resource reads | `just i18n-check` (delete it in every language) |
| Play listing + notes | `fastlane/metadata/android/<locale>/` and `changelogs/<versionCode>.txt` | `just play-listing-check`; `scripts/play-notes.py` |
| In-app changelog | conventional commits since the last tag | `just changelog` (`scripts/changelog.py`) |
| Announcement | the newest changelog entry | `scripts/discord-notes.py` (release.yml posts it) |
| Screenshots | the offline demo on an emulator/simulator | run the **Screenshots** workflow by hand, unzip the artifact at the root |
| Funded features | `docs/roadmap.json` rows | hand-edit; each row carries all ten languages |

The ten languages everywhere: `en`, `fr`, `es`, `uk`, `de`, `it`, `zh-Hans`, `ja`, `pt-BR`,
`ru` (Android `zh-rCN`, Play `zh-CN`, iOS catalogs may differ).

## Steps

1. **Build, don't hand-edit generated files.** `docs/<lang>/`, `docs/plugins/` and
   `docs/runbooks/` are `.gitignore`d and rebuilt by `pages.yml` on push; never commit them by
   hand. Edit `docs/*.html` (English) and `docs-i18n/<lang>.json`.
2. **A new or changed English string**: `just site --sync` adds it as `null` in every
   `docs-i18n/<lang>.json`; fill the translations, then `just site --check`.
3. **A new or changed UI string**: add it to the English `strings.xml` / the `.xcstrings`, then
   translate it in **every** language; `just i18n-check` fails on a missing translation, a
   placeholder (`%1$s`, `%@`, `%lld`) that differs from English, a plural category a language
   needs (`ru` needs `few` and `many`, `zh` only `other`), or an Android key nothing reads.
4. **Store**: `scripts/play-notes.py` renders the newest changelog entry as the Play notes (a
   hand-written file wins and is kept); the listing texts, icon, feature graphic and screenshots
   live under `fastlane/metadata/android/<locale>/`. Check with `just play-listing-check`, and
   see `fastlane/PLAY_CONSOLE.md` (and `fastlane/APP_STORE_CONNECT.md`) for the maintainer side.
5. **Changelog/announce**: after a release, regenerate with `just changelog` and preview the
   announcement with `scripts/discord-notes.py --markdown` (GitHub body) and without `--markdown`
   (Discord payload). No CYR ids, no competitor or real cluster names.
6. **Screenshots** (only when a screen moved): run the **Screenshots** workflow by hand
   (`store: true` for the Play listing's ten languages, which is half an hour - never on a PR),
   download the `screenshots` / `screenshots-ios` / `store-screenshots` artifact, **unzip it at
   the repo root** so it lands in `docs/screenshots/` and the store's `phoneScreenshots/`, then
   `scripts/play-assets.sh` for the store.
7. **Funded features**: a shipped row's `status` becomes `shipped` in `docs/roadmap.json`; the
   planning round (`/ichor-prep`) flags roadmap drift - apply it.

## Ship

Commit `docs: …` (no CYR id in the title; a `docs` commit alone releases nothing), signed off
(`-s`), one change per PR. Note in the body which generators ran and their output; never commit
a generated directory that `.gitignore` excludes. Report what changed, in which languages, and
what CI (`just i18n-check`, `pages.yml`) is expected to say.
