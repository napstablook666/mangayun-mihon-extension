# MangaYun Integration Contracts

## Scope and freshness

This document is the Git-tracked home for MangaYun-specific integration facts. The richer local Trellis spec at `.trellis/spec/backend/mangayun-source-contracts.md` is a convenience copy and may be absent from a clean checkout. Last implementation review: 2026-11-19. API/signature details below describe checked-in client behavior and historical observations; they are not a claim that the upstream site was re-verified on that date.

When MangaYun changes, record the observation date, sanitized request/response fixture, and which behavior was rechecked. Confirm a harmless request before changing signing rules. Do not store cookies, account tokens, or personal data in fixtures.

## Community feed contract (observed 2026-12-10)

- Extension browsing behavior from 1.6.17: the default/popular entry uses `tab=hot`, and latest uses `tab=latest`. An empty search selects `hot|featured|review|list`; a non-blank query always uses the existing all-site `/api/search`, regardless of that selection. The old result-only source checkboxes are removed.
- `GET /api/community/feed?tab={hot|latest|featured|review|list}&mangaTitle={optional}&cursor={optional}&limit={optional}` returns `{ "ok": Boolean, "items": [...], "nextCursor": String? }`.
- A post may contain `mangaCards`; card identity is the pair `(siteId, detailUrl)`. Cards also expose `title`, optional `siteName`, `coverUrl`, `vibeTag`, and `oneLiner`. Posts without cards are valid and must not end pagination while `nextCursor` is present.
- The extension uses the public GET endpoint with the source's normal headers. This is separate from the signed POST API and was rechecked against the public `hot` feed on 2026-12-10; keep `nextCursor` opaque and URL-encode query parameters through `HttpUrl`.
- Community cards are converted to the existing MangaYun key `[siteId, detailUrl]`, so details and chapter images continue through `/api/details` and `/api/chapter-images` without a second community-specific path.
- Live API smoke on 2026-12-10 selected the `hipmh` card for `一人之下` from the public `hot` feed. Using the unchanged client signing/canonicalization, `/api/details` returned that title and 825 chapters; passing the first chapter's URL unchanged to `/api/chapter-images` returned 17 image URLs (first host `hip-cf-1.s3imgs.top`). This verifies the upstream API chain; installation and reading in Mihon remain a device check against the GitHub Actions APK.
- Sanitized `hot` response fixture for the fields consumed by the extension:
  ```json
  {"ok":true,"items":[{"id":"post","mangaCards":[{"siteId":"site","siteName":"来源","title":"漫画","detailUrl":"https://example.com/comic#mid=id","coverUrl":"https://example.com/cover.webp","vibeTag":"标签","oneLiner":"推荐语"}]}],"nextCursor":"opaque-cursor"}
  ```

## API and payload boundary

The current browse/search/detail paths use the community GET endpoint above and these endpoints:

- `POST /api/search` with `{ "keyword": String }`
- `POST /api/details` with `{ "siteId": String, "detailUrl": String }`
- `POST /api/chapter-images` with `{ "siteId": String, "chapterUrl": String }`
- `GET /api/image?url={sourceUrl}&siteId={siteId}` for the image proxy; this request is unsigned.

`GET /api/sites?v=3` and `GET /api/home-sections` remain historical client API helpers; the default browse and filter UI no longer call them from 1.6.17.

Response and key contracts observed during the 2026-10-31 SPA adaptation:

- Home sections are nested under `data`: `{ "data": { "popular": [...], "recent": [...] } }`.
- Search returns `{ "data": [{ "siteId": String, "siteName": String?, "results": [...], "error": String? }] }`. Keep successful groups when another group reports an error. Result items may include `extra: Map<String, String>`.
- Details are nested under `data`; fields include `title`, optional author/status/categories/description/cover/source URL, and chapters.
- Chapter items contain `name`, `url`, `order`, and optional `updatedAt`. Pass chapter `url` through unchanged to `/api/chapter-images`; it may be opaque rather than a web URL.
- Manga detail URLs use `/m/{base64url(JSON.stringify([siteId, detailUrl]))}`. Continue decoding saved legacy `base64url("siteId\\nurl")` keys.
- `/api/image` cover URLs must not be wrapped again. The historical `/api/home-sections` response is a single page; since 1.6.17, the extension's popular/latest entry points use the cursor-paginated community feed instead.

## Image host behavior

- Proxy covers through `/api/image` unless the source host is `hamreus.com`, `cdndm5.com`, `ccavbox.com`, `bgm.tv`, or `tuku.cc`.
- `*.cdndm5.com` image requests use `Referer: https://www.dm5.com/`.
- `*.hamreus.com` chapter images use `Referer: https://www.manhuagui.com/` (recorded in fix `ef2fb89`, 2026-10-31).
- Other image hosts use the image host root as Referer.

These are host-specific contracts. Test each special host plus the default path; a successful APK build does not validate image CDN authorization.

## Signed API implementation snapshot

As implemented on 2026-11-10 in `src/zh/mangayun/src/eu/kanade/tachiyomi/extension/zh/mangayun/MangaYunApi.kt`, POST requests send `Content-Type: application/json` and `x-ym-ts`, `x-ym-nonce`, `x-ym-pow`, `x-ym-feat`, `x-ym-sign`. The client derives a five-minute challenge, solves a bounded proof-of-work (4096 attempts), hashes a non-empty body, then hashes the path/body hash/timestamp/nonce/feature/proof/challenge tuple. Exact constants and canonicalization live in source; do not duplicate the secret-like salt or claim this snapshot is the current upstream protocol here.

A 403 should be triaged at the failing boundary before changing code: API signing/proof, DTO/request payload, image host/Referer, or installed APK version. Keep sanitized status/body/host/headers and never include cookies or account tokens. Historical session `01a1c2f6-758c-7419-b7be-1dce69dd42ce` recorded that an initial hand-built signing probe used an empty nonce; reproduce client nonce/timestamp/proof generation before attributing a failure to server behavior.

## Signing rotation (observed 2026-12-30)

Live probes against `https://mangayun.com` on 2026-12-30, replayed from the site's own `assets/index-*.js` bundle, separated two independent gates behind the `HTTP 403 / 访问已被安全策略拦截` family of errors:

| Probe | Result |
| --- | --- |
| old client salt + valid proof/signature, no `Origin`/`Referer` | 403 `访问已被安全策略拦截` |
| old client salt + `Origin: https://mangayun.com` | 403 `访问已被安全策略拦截（签名校验未通过）` |
| rotated salt + no `Origin`/`Referer` | 403 `访问已被安全策略拦截` |
| rotated salt + `Origin` **or** `Referer` | 200 on `/api/details`, `/api/chapter-images`, `/api/search` |

- The challenge salt is server-rotated; the current value matches the browser bundle's obfuscated builder. Only the salt changed — epoch window (300 000 ms), 12-unit path prefix, `00`-prefix proof target, 4096 attempt cap, body hashing, and the `path|bodyHash|ts|nonce|feat|proof|challenge` tuple are unchanged.
- Same-origin `Origin`/`Referer` is now required on the signed API, independent of signature validity. `x-ym-vid` is sent by the web client but was not required in these probes.
- `GET /api/community/feed` stayed reachable without signature or origin headers.
- Evidence: 223 regenerated `ymPowChallenge` fixtures in `rust/core-rs/cases.jsonl` (all 1172 fixtures replayed against the Rust port), plus `MangaYunSigningTest` pinning the same vectors on the JVM side. Re-probe before assuming this snapshot still holds.
- The release workflow does not build the Rust port. `.github/scripts/test_mangayun_signing_parity.py` runs with the other repository script tests: it compares the Kotlin and Rust signing constants and replays every `cases.jsonl` fixture, so a one-sided salt rotation or stale fixture fails CI. Rotate the Kotlin core, `rust/core-rs/src/port.rs`, and `cases.jsonl` together, then re-pin `MangaYunSigningTest`.

## Required regression checks

- Verify home-section `data` wrapper; mixed search groups with one error; opaque chapter URL pass-through; invalid manga key behavior.
- Verify new and legacy manga keys decode to the same source ID and detail URL.
- Verify cover proxy passthrough and proxy exclusion hosts.
- Verify DM5, Hamreus, and default Referer mappings.
- For signing changes, use a deterministic local fixture for canonicalization plus a harmless upstream check; do not infer live compatibility from source inspection alone.
- APKs are built only by `.github/workflows/release-mangayun.yml` in GitHub Actions. Never run local APK assembly. Local checks may compile Kotlin or run unit tests without packaging an APK; verify the task graph before using a new Gradle test command.

## Evidence and maintenance

The local spec `.trellis/spec/backend/mangayun-source-contracts.md` records the implementation-level payload matrix and examples. Update this tracked document first whenever a future agent-workspace cleanup might otherwise erase project-specific findings. Keep screenshots, response fixtures, or logs sanitized and label historical observations separately from a current upstream check.
