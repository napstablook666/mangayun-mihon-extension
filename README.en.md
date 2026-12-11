<p align="center">
  <img src="./src/zh/mangayun/res/mipmap-xxxhdpi/ic_launcher.png" alt="MangaYun icon" width="96">
</p>

<h1 align="center">MangaYun</h1>

<p align="center">One Mihon extension repository for MangaYun multi-site search and the independent NoyManga source.</p>

<p align="center">
  <a href="./README.en.md">English</a> | <a href="./README.md">简体中文</a>
</p>

<p align="center">
  <a href="https://github.com/napstablook666/mangayun-mihon-extension/releases"><img src="https://img.shields.io/github/v/release/napstablook666/mangayun-mihon-extension?style=for-the-badge&label=release" alt="GitHub release"></a>
  <a href="https://github.com/napstablook666/mangayun-mihon-extension/actions/workflows/release-mangayun.yml"><img src="https://img.shields.io/badge/JDK-21-3776AB?style=for-the-badge" alt="JDK 21"></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT-22C55E?style=for-the-badge" alt="MIT License"></a>
  <a href="https://linux.do/"><img src="https://img.shields.io/badge/LINUX.DO-社区-2EA44F?style=for-the-badge" alt="LINUX DO"></a>
</p>

Search once, browse results from a dozen Chinese manga sites without installing a separate source for each one. MangaYun wraps the YunMan cloud aggregation API into a standard Mihon extension — requests are HMAC-SHA256 signed, responses are JSON, and every manga and chapter gets a stable identifier that won't drift between refreshes.

This repository also publishes NoyManga as an independent source. Add the repository URL below to Mihon to install MangaYun, NoyManga, or both. Their versions advance independently, while every official release updates a repository snapshot containing both. See the [NoyManga guide](./docs/development/noymanga.md) for account settings and automatic check-in.

## Highlights

| Highlight | Why it matters |
|---|---|
| Multi-site search | One query returns aggregated results from multiple Chinese manga sources |
| Stable identifiers | Each manga and chapter uses the source site ID plus remote URL — keys stay consistent across refreshes |
| Signed JSON API | HMAC-SHA256 signed requests, no scraping, no HTML parsing |
| Independent manga source | NoyManga adds popular/latest browsing, search, chapter reading, and check-in on use |
| One repository | Both extensions use one Mihon repository URL and keep independent versions |
| Keiyoushi-based | Built on the standard Mihon extension framework, compatible with Mihon repositories |

## Screenshots

<p align="center">
  <img src="./docs/screenshots/search-bar.jpg" alt="Search in MangaYun" width="720">
</p>

<p align="center">
  <em>Search results aggregated from multiple Chinese manga sources.</em>
</p>

<p align="center">
  <img src="./docs/screenshots/search-results.jpg" alt="Aggregated search results" width="360">
  <img src="./docs/screenshots/manga-detail.jpg" alt="Manga detail and chapter list" width="360">
</p>

<p align="center">
  <em>Left: aggregated results from multiple sites. Right: manga details with chapter list.</em>
</p>

## Quick Install

### Via extension repository

Add the repository URL in Mihon → **Settings** → **Extensions** → **Add repository**:

```
https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/repo.json
```

Mihon also accepts the Keiyoushi-style `index.min.json` entry point, which resolves to the same store:

```
https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/index.min.json
```

Install **MangaYun**, **NoyManga**, or both from the extensions list. If MangaYun is already in your repositories, refresh that list; no second repository URL is needed.

### Development checks

Use JDK 21 and the Android SDK. Run non-APK checks locally:

```bash
./gradlew :src:zh:mangayun:testDebugUnitTest :src:zh:noymanga:testDebugUnitTest --no-daemon
```

GitHub Actions builds and signs APKs. The `noymanga-preview-apk` artifact is a development preview, not an official repository update.

MangaYun and NoyManga versions are managed independently in `src/zh/mangayun/build.gradle.kts` and `src/zh/noymanga/build.gradle.kts`.

## Using the extensions

- **MangaYun:** Install it from the extensions list, then search, browse aggregated results, and open manga chapters. Mihon saves reading progress locally.
- **NoyManga:** Enter your site account and password in the source settings, then browse popular, latest, or search. Automatic check-in is enabled by default, runs only when the source is used, and never runs in the background while the app is closed. See the [NoyManga guide](./docs/development/noymanga.md).

Official releases retain the established MangaYun signing certificate, so existing official MangaYun installations can update normally. If you installed a debug-signed NoyManga preview APK, uninstall that extension and install the official copy from this repository once.

## Automatic releases

Pushing a MangaYun `vX.Y.Z` tag or a NoyManga `noymanga-vX.Y.Z` tag triggers the same GitHub Actions publisher. Each official release contains both independently versioned APKs, the source archive, and an index for both extensions. Existing releases are retained for installation, updates, and rollback.

The publisher checks both APKs against their package/version metadata and the established official certificate, uploads a draft, verifies every asset, then promotes it to the latest release. It also checks the stable URLs after promotion and restores the previous latest release if verification fails. See the [release checklist](./docs/development/release-checklist.md).

## Contributing

PRs are welcome. Open an issue or submit a pull request for improvements.

> This project was largely generated with the assistance of AI (DeepSeek, GPT) and manually refined.

## Source code

MangaYun lives in `src/zh/mangayun/`, and NoyManga lives in `src/zh/noymanga/`. This project builds on the [Keiyoushi extensions-source](https://github.com/keiyoushi/extensions-source) framework.

## License

[MIT](LICENSE) © 2026 napstablook666

---

<p align="center">
  <a href="https://linux.do/"><img src="https://ld.xh.do/ld-badge.svg" width="200" alt="LINUX DO"></a>
</p>

<p align="center">
  <a href="https://linux.do/">LINUX DO</a> — 新的理想型社区 · Where possible begins.
</p>