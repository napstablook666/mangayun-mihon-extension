# NoyManga source and automatic daily check-in

<!-- omt-plan v1 slug=noymanga-auto-checkin created=2026-12-11T03:32:52.419Z profile=normal -->

## Summary

新增独立的 NoyManga 中文漫画扩展，支持热门、最新、搜索、详情、章节和图片阅读。
在扩展设置中填写账号与密码；凭据由宿主的来源设置保存，不内置测试账号。
自动签到默认开启：使用来源时查询服务器今日状态，仅在尚未签到时提交。
签到查询最多每 15 分钟触发一次；并发访问共用同一签到流程，失败保留阅读能力并在后续访问时重试。
扩展闲置或应用关闭时不运行后台定时任务，次日使用来源时再次检查。
新增独立 GitHub Actions 构建入口，生成可下载 APK；本地只跑非 APK 检查。
本轮不调整现有 MangaYun 的发布索引、标签规则和保留策略。
主要风险是站点登录或图片接口变化；通过真实接口观察、脱敏样本及 HTTP 集成测试覆盖。
测试从真实插件入口验证签到触发，并覆盖列表分页、两种书籍模式、会话失效、账号切换、签到幂等和失败恢复。
计划与测试待用户确认后实施；发布到现有订阅仓库作为后续独立发布步骤。

## Objective

在当前仓库新增独立的 NoyManga Mihon/Komikku 来源，使用户配置账号后能够浏览、搜索和阅读漫画，并在使用来源时自动完成服务器判定的当日签到。

Tier: HEAVY — API/session state, host preferences and source mapping, and an independent CI build entry point are three coupled areas.

## Done when

- [ ] D1. Module API integration tests pass: `./gradlew :src:zh:noymanga:testDebugUnitTest --no-daemon` (run with JDK 21; inspect `--dry-run` first to exclude APK packaging).
- [ ] D2. The source and preferences compile and format checks pass: `./gradlew :src:zh:noymanga:compileDebugKotlin :src:zh:noymanga:spotlessCheck :src:zh:noymanga:testDebugUnitTest --no-daemon`.
- [ ] D3. Release-metadata regression checks pass unchanged: `PYTHONDONTWRITEBYTECODE=1 py -3 -m unittest discover -s .github/scripts -p 'test_*.py'`.
- [ ] D4. A dedicated Actions workflow contains the module's test, lint and release-APK build commands and artifact upload; its contract test passes with `PYTHONDONTWRITEBYTECODE=1 py -3 -m unittest discover -s .github/scripts -p 'test_noymanga_*.py'`.
- [ ] D5. Dated, sanitized live API observations exist at `docs/development/noymanga-api-evidence.json` and are explained in `docs/development/noymanga.md`: login business success and cookie presence (never values), nonempty popular/latest/search counts, book/chapters, a 39-page reader and image/webp response, today=true and sign_requests=0. The U3 repository-contract test fails if the evidence file is absent or these fields are inconsistent. No duplicate live sign will be submitted; the unsigned branch is verified by the U1/U2 HTTP integration tests.

## Research

### Independent module and host interface

- `settings.gradle.kts:54-63` discovers `src/<lang>/<module>` automatically. New module: `src/zh/noymanga/`; no settings change is needed.
- `gradle/build-logic/src/main/kotlin/ExtensionPlugin.kt:55-68,242-247` configures source/resources and provides core, common libraries and the source processor.
- `core/src/main/kotlin/keiyoushi/source/KeiSource.kt:66,139-144,152-205,354-359,440-446` provides client/header hooks, browse/search, manga-update and page interfaces.
- Use an abstract `@Source` class with DSL metadata. `compiler/src/main/kotlin/keiyoushi/processor/SourceProcessor.kt:263-287` places additional constructor restrictions on concrete classes; no generated file will be edited.
- Source-scoped preference storage comes from `core/src/main/kotlin/keiyoushi/utils/Preferences.kt:9-23` (`getPreferencesLazy`). The host `ConfigurableSource.setupPreferenceScreen` contract is implemented using the same AndroidX PreferenceScreen pattern as `core/src/main/kotlin/keiyoushi/source/MirrorPreferences.kt:26-34` and `CustomUrlPreferences.kt:33-45`. Required controls: username/email, masked 密码 and an enabled-by-default auto-check-in switch. No user-specific values are defaults.
- Test source-set and UnitTest KSP pattern: `src/zh/mangayun/build.gradle.kts:6-20` (reference only; pre-existing changes). Declare the host library on the test runtime as `testImplementation(libs.tachiyomi.lib.v16)` as well as common/JUnit dependencies. Keep API/session classes Android-free; set `android.testOptions.unitTests.isReturnDefaultValues = true` for inherited framework calls, following `core/build.gradle.kts:16-18,21-27`.
- Source-entry integration tests instantiate the actual adapter with a real NoyManga API/session, a loopback API base URL, in-memory credential/auto-check-in suppliers and a clock. Provide one protected construction hook for that real dependency; do not fake the API/session or bypass source methods. Android preference-screen creation and `applicationContext` stay out of that constructor/test path.

### Site API (observed 2026-12-11)

Evidence directory during research: `C:/Users/Toriel/AppData/Local/Temp/noymanga-probe`. Only sanitized consumption-shaped fixtures will be copied into tests/docs.

- `client-DvECx37Y-lines.js:509-513`: site API base is `/api`, with credential cookies and the `allow-adult` header. No signature or bearer token is required.
- `auth-yqAQNets-lines.js:4-8`: `POST /api/login` is URL-encoded `user`, `pass`. Live login returned status="ok" and a `NOY_SESSION` Set-Cookie. Do not record its value or the `SESSION` body field.
- Live unauthenticated `POST /api/b1/booklist` returned HTTP 200 with status="login". Business status, not HTTP status alone, determines authentication.
- `latest-CQ3W4LhA.js-lines.js:16-29`: `POST /api/b1/booklist` with page, sort (views/new/favorites/rating), finished; `info` contains books and `len` is the total, page size 20. Live popular and latest each returned 20 records.
- `search-CTjGB2to.js-lines.js:36-49`: `POST /api/v4/search/fetch` with value, mode="default", sort="", type="book", page, finished="". Response data/count; live query returned 15 results. Restrict to manga, excluding animation results.
- `manga-detail-5LPyznDO.js-lines.js:69,143-150`: `GET /api/v4/book/{bid}` returns book.info and chapters.categories/data. Chapter rows contain id, name, count, sort and created_at (Unix seconds). Flatten by category, preserve unique chapter IDs, return newest-first and include category as scanlator to distinguish volumes/chapters. Do not replace supplied chapter names.
- The site has Mode=0 single-book reader route `{bid}/0`, and Mode=1 chapter routes. Mode=0 must yield one complete-book chapter; Mode=1 uses the server chapter list. The source supports both without inferring chapters from a failed reader request. `manga-detail-5LPyznDO.js-lines.js:150-151` and `reader-Cgm8jLoV-lines.js:95,138-141` establish these routes.
- `GET /api/v4/book/detail/{bid}/{cid}` returns chapter.this.count or data.count. Live serial book 50534/chapter 417575 has 39 pages.
- `config-BU9uSYOi.js:1` and `reader-Cgm8jLoV-lines.js:138-141`: image host `https://img.noymanga.com`; cover `/{bid}/m1.webp`; serial images `/{bid}/{cid}/{page}.webp`, complete-book images `/{bid}/{page}.webp`, pages are 1-based. Live cover and first serial image returned HTTP 200 image/webp with site Referer.
- `index-DMYe3H6r-lines.js:3150,4258-4266`: URL-encoded `POST /api/v4/signin/record` (empty form) returns status, today and continuous; `POST /api/v4/signin/sign` (empty form) submits. Accepted success statuses are 200, "200", "ok". Live account reports status=200, today=true, continuous=1, so no sign POST was sent.

### State and failure handling

- A module-local session client and cookie jar isolate NoyManga credentials/cookies. Never send credentials to the image host. Clear session state and check-in throttle when credentials change.
- Serialize authenticated API/session/check-in work with a coroutine Mutex. A read with status="login" can clear session, log in and retry once; a second auth failure becomes a useful source error. Login failure must not enter a loop.
- Successful login requires both business success and the expected session cookie. HTTP success alone is insufficient.
- Auto-check-in is opportunistic, not an Android background scheduler. At most once per 15-minute window of source operations, query the server record; only today=false permits one sign submission. The server defines the day, so do not guess its timezone or cache a guessed local date.
- Never blindly retry sign on timeout or transport error. On a later source operation after the throttle interval, read record again before deciding to submit.
- A check-in failure must not poison successful browsing/reading or mark the day as signed. Cancellation must propagate. Disabled auto-check-in makes zero record/sign calls.
- Missing/invalid account credentials produce an actionable settings message. Unknown business errors produce an error, never an empty successful catalog.

### CI and publication

- `.github/workflows/release-mangayun.yml:25-47,62-82` and `.github/scripts/generate-repo.py:99-130` currently build/publish only MangaYun. The generator hardcodes its icon and repository name. Avoid changing those contracts in this task.
- Add `.github/workflows/build-noymanga.yml`, triggered by workflow_dispatch and in-scope pull requests/pushes. Use JDK 21, module tests, lintRelease, assembleRelease and upload-artifact. APK assembly happens only on Actions.
- `docs/development/release-checklist.md:7-15` requires exact artifact/version agreement for publication. No tag, release mutation or index replacement is planned here.
- Preserve all four pre-existing MangaYun modifications. The start record was created with `omt git start --plan noymanga-auto-checkin` before plan edits, recording those four paths.

## Roles

```text
ROLE         STATUS      TARGET                                                   ACCESS     MODE     CROSS
review       unverified  pi(driver)/magpie/auto/glm-5.3-flash thinking=max        edit       default  no
oracle       unverified  pi(driver)/magpie/auto/deepseek-v4.1-flash thinking=max  edit       default  no
qa           unverified  pi(driver)/magpie/auto/gpt-6-luna thinking=medium        edit       default  no
plan-review  unverified  pi(driver)/magpie/auto/deepseek-v4-flash thinking=high   read-only  default  no
ui           unverified  pi(driver)/magpie/auto/gpt-6-luna thinking=high          edit       default  no
```

Profile normal: plan.review=one; plan.testLayers=[integration]; build.review=every-round; build.qa=planned; build.oracle=always; build.failureProofs=off. Existing E1 explore completed and was consumed. Do not start additional explore work.

## Tests

Proposed for owner approval with this plan:

- integration U1: API1 — Exercise the real API client against a local HTTP test server: login form/cookie handling, popular/latest/search pagination, detail/category/oneshot mapping and 1-based image paths; reject login/error payloads rather than accepting HTTP 200. File: src/zh/noymanga/tests/eu/kanade/tachiyomi/extension/zh/noymanga/NoyMangaApiTest.kt. Reason: catches wire-field/case differences, incorrect page counts, mixed chapter routes and false-success authentication.
- integration U1: SESSION1 — Exercise real session/check-in orchestration with controlled HTTP responses and a clock: unsigned→one sign; already signed→zero signs; repeated/concurrent use→single flow; next window→fresh server record; disabled→zero calls; expired session→one relogin; credential change→new session; timeout/business failure→reading still succeeds and later record-based recovery. File: src/zh/noymanga/tests/eu/kanade/tachiyomi/extension/zh/noymanga/NoyMangaSessionTest.kt. Reason: catches duplicate daily submissions, account cache leakage, runaway retries and reading failures caused by check-in.
- integration U2: SOURCE1 — Invoke the actual adapter's getPopularManga and getPageList against a loopback HTTP server using the real API/session, not fake collaborators: unsigned usage submits once, subsequent browsing/reading makes no extra record/sign calls in the window, disabled makes zero calls, and a sign error leaves nonempty manga/pages. File: src/zh/noymanga/tests/eu/kanade/tachiyomi/extension/zh/noymanga/NoyMangaSourceTest.kt. Reason: catches an adapter that forgets to invoke auto-check-in, triggers duplicate work, or lets check-in failure block actual reading.
- integration U3: CI1 — Exercise the dedicated workflow and evidence contracts using repository files: required module commands and artifact path exist; the dated sanitized API evidence exists and has successful observed business results and zero sign submissions; no publication/index replacement is introduced. File: .github/scripts/test_noymanga_workflow.py. Reason: catches a source with no downloadable Actions APK, reuse of MangaYun output paths or a missing live acceptance record.

## Units

- [ ] U1. Implement the independent module API/session and approved HTTP integration tests
  - Role: main
  - Scope: src/zh/noymanga/build.gradle.kts; src/zh/noymanga/src/eu/kanade/tachiyomi/extension/zh/noymanga/NoyManga.kt (source adapter without the preference-screen UI); src/zh/noymanga/src/eu/kanade/tachiyomi/extension/zh/noymanga/NoyMangaApi.kt; src/zh/noymanga/src/eu/kanade/tachiyomi/extension/zh/noymanga/NoyMangaDto.kt; src/zh/noymanga/src/eu/kanade/tachiyomi/extension/zh/noymanga/NoyMangaSession.kt; src/zh/noymanga/tests/; src/zh/noymanga/res/
  - Done when: D1 passes through production API/session interfaces using real-shaped sanitized data, including repeat/concurrent daily check-in and failure recovery. API/session/DTO code has no android.* calls, applicationContext or preference access; dependencies/settings are supplied at its boundary. The module declares host/common/JUnit test runtime dependencies, test source directory and UnitTest KSP exclusion, and enables isReturnDefaultValues for inherited framework Android stubs. The abstract @Source adapter is present for main KSP registration; it implements browse/search/update/pages and URL import without constructing preference UI. Metadata: versionCode=1, libVersion=1.6, lang=zh, content warning MIXED, site base URL and site icon.
  - Verify: `./gradlew :src:zh:noymanga:testDebugUnitTest --no-daemon`
  - Depends on: none

- [ ] U2. Integrate the source entry points and account/check-in preferences
  - Role: ui
  - Scope: src/zh/noymanga/src/eu/kanade/tachiyomi/extension/zh/noymanga/NoyManga.kt; src/zh/noymanga/tests/eu/kanade/tachiyomi/extension/zh/noymanga/NoyMangaSourceTest.kt
  - Done when: D2 passes, including SOURCE1 through actual getPopularManga/getPageList calls to the real loopback-backed API/session. The first unsigned use submits once, repeated browse/read within the window causes no extra query/sign, disabled causes zero calls, and sign failure still returns manga/pages. Settings contain account, masked 密码 and auto-check-in enabled by default with usage-trigger wording and no embedded credentials. Source uses U1 production mapping and isolates image requests from credential fields.
  - Verify: `./gradlew :src:zh:noymanga:compileDebugKotlin :src:zh:noymanga:spotlessCheck :src:zh:noymanga:testDebugUnitTest --no-daemon`
  - Depends on: U1

- [ ] U3. Add the dedicated Actions build and user/developer instructions
  - Role: main
  - Scope: .github/workflows/build-noymanga.yml; .github/scripts/test_noymanga_workflow.py; docs/development/noymanga.md; docs/development/noymanga-api-evidence.json
  - Done when: D3-D5 pass, including CI1 validation of the exact dated evidence path and observed business-result fields; workflow builds only on Actions and uploads a NoyManga APK artifact; docs explain installation, account settings, usage-triggered check-in and the already-signed live account's unsigned-branch coverage by HTTP tests.
  - Verify: `PYTHONDONTWRITEBYTECODE=1 py -3 -m unittest discover -s .github/scripts -p 'test_*.py'`
  - Depends on: U2

Shared resource: repository Gradle/build state. U1→U2→U3 verification is serial. Children must not run concurrent Gradle checks. Evidence logs go under the directory printed by `omt paths --evidence`, in noymanga-auto-checkin/.

## Final verification

- [ ] F1. All module non-APK checks pass: `./gradlew :src:zh:noymanga:testDebugUnitTest :src:zh:noymanga:compileDebugKotlin :src:zh:noymanga:spotlessCheck --no-daemon`; Python checks pass as D3.
- [ ] F2. The oracle role approves the whole change.
- [ ] F3. The omt-ulw QA run reports verified for every planned command and its exact candidate.

## Log

- 2026-12-11T03:32:52.419Z plan created; no implementation unit started.
- 2026-12-11 preflight passed using process-local JDK 21 and kotlinc-shim PATH via pwsh; no project toolchain-file edits.
- 2026-12-11 E1 completed: independent module is auto-discovered; keep the MangaYun-specific release pipeline unchanged. Research: [Explore independent NoyManga module CI](t3-thread://v2/557c867d-fc1d-4f8c-8fdc-ca257e9e1c9e/thread:delegated-task:command%3Amcp%3A0daf358f-0272-4547-af8b-53e18122fcc4%3Adelegate-task%3Aomt%253Anoymanga-auto-checkin%253AE1%253Aexplore%253Ar1%253Aa1).
- 2026-12-11 live login, popular/latest/search, details, 39-page reader and two image responses succeeded. Check-in record already today=true; zero sign submissions.
- 2026-12-11 plan review round 1: REQUEST_CHANGES. Frozen findings and repairs for round 2:
  1. [P1] U2 lacked a check of actual source-entry-triggered check-in. Added SOURCE1 through getPopularManga/getPageList with real API/session and a loopback server; D2 and U2 now require it.
  2. [P2] U1 JVM test paths risked android.* not-mocked failures. API/session/DTO code must remain Android-free; module supplies host test runtime and inherited-stub defaults; adapter dependency construction bypasses preferences without mocking production API/session.
  3. [P2] Two U1 test lines had no distinct case IDs. Added API1/SESSION1 case IDs while preserving the required integration U1 grammar; SOURCE1 and CI1 identify the other cases.
  4. [P3] Preference-screen citation conflated helpers with the external host interface. Split getPreferencesLazy storage reference and MirrorPreferences/CustomUrlPreferences screen examples.
  5. [P3] D5 lacked an exact evidence location/check. Added docs/development/noymanga-api-evidence.json, U3 scope, and a repository-contract assertion for required observed fields.
- 2026-12-11 awaiting round-2 plan review and owner approval of plan/Tests; no implementation unit started.
