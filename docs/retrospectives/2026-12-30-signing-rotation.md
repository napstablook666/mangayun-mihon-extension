# 云漫签名轮换 403 复盘（2026-12-30）

## 范围与结论

回顾 12-30 云漫详情页 `HTTP 403 / 访问已被安全策略拦截` 的诊断、修复与 v1.6.18 发布。共因有三类：把契约文档的旧快照当作线上现状；跨语言端口的校验只存在于本地；提交与编辑环节的手工动作没有先核对目标。线上无需回滚，修复已随 v1.6.18 发布并通过 CI。

## 已确认的事件

| 证据 | 问题与返工 | 本次处理 |
|---|---|---|
| 用户报 403；`site-contracts.md` 里的 2026-11-10 签名说明仍是最新快照 | 快照只写明签名元组，没记录 salt 会轮换；按旧盐重算仍然 403 | 从线上 `assets/index-*.js` 还原签名构建器，确认 salt 已变为调用端常量，样本实测新盐 + 同源头返回 200 |
| 403 统一文案 `访问已被安全策略拦截` | 同一文案下有两个独立闸门：签名盐轮换和新增的同源 `Origin`/`Referer` 校验；只测一种组合会反复撞同一堵墙 | 差分探针（旧盐/新盐 × 有/无同源头，一次只变一个变量）区分出 `签名校验未通过` 与来源拦截；探针表写入契约 |
| release workflow 只跑 Gradle 与 Python 测试，不构建 Rust port | 盐与 fixture 若只改 Kotlin 侧不会被任何 CI 步骤发现，只能人肉对齐 | 新增 `.github/scripts/test_mangayun_signing_parity.py`：比对 Kotlin/Rust 的 salt、feat、上限并重放全部 1172 条 `cases.jsonl`；负向验证（改 `port.rs` salt、改一条 fixture）都会失败 |
| 本机无 Android SDK，Gradle 报 `SDK location not found` | 直接交 CI 会把首次编译错误留到 Actions；也不能本地拼 release APK | 用 Gradle 缓存的 `kotlin-compiler-embeddable` 直编 core + 新 JUnit 测试并用 `JUnitCore` 执行（4 条通过）；用 ktlint 1.8.0 以 spotless 同款 `intellij_idea` 风格检查改动文件；APK 仍只在 Actions 构建 |
| 编辑 `site-contracts.md` 用字符串替换补空行导致标题前缺空行；随后 `git commit --amend` 打在最近的 release chore 提交而非目标 fix 提交，并留下一条 stash | 盲改文本与盲改历史都会把改动挂到错误位置 | 改用带锚点的读改工具核对上下文；改历史用 `git reset --soft <base>` 重做提交并在提交前 `git log -1 --oneline` 确认目标；不再对不确定的 HEAD 用 `--amend` |
| 推送 `main` 与 `v1.6.18` 同时触发 3 个 run（`build-noymanga.yml`、release workflow 的 checks 与 release） | 只看列表第一条会误判发布状态 | 发布确认按 workflow 名对齐 `gh run list`，核对 release job 全绿、`releases/latest` 指向与资产回读校验 |

## 落实的预防措施

1. 新增 `.github/scripts/test_mangayun_signing_parity.py`，由现有 checks job 的 `.github/scripts` 单测发现执行；覆盖常量一致性与 1172 条 fixture 重放，本地负向验证确认能拦住盐漂移与 fixture 漂移。
2. `AGENTS.md` 增加「站点协议轮换」段落：线上 bundle 优先于契约快照、403 先差分探针、salt 三处同步，并点名 CI 不构建 Rust 与对应校验脚本。
3. `docs/development/site-contracts.md` 记录 2026-12-30 探针表、轮换结论与校验脚本；`docs/development/release-checklist.md` 增加签名/协议常量同步与校验条目。
4. 提交纪律（锚点读改、改历史前确认目标）只写入本复盘，不新增 Skill 或第二套规则文件。

## 本次验收范围

- 本地：`cargo test`（6 条）、`kotlinc` 直编断言 227 条、`JUnitCore` 运行 `MangaYunSigningTest` 4 条、ktlint 检查改动文件、`.github/scripts` 单测全套含新增 parity 测试。
- CI：v1.6.18 的 preview、main、tag 三个 run 全绿；release job 完成签名构建、暂存校验、草稿回读、提升 latest 与线上稳定链接校验；`repo.json` 中 MangaYun `1.6.18`/versionCode `106018`，APK 与图标 URL 均 200。
- 设备：尚未在 Mihon 上安装官方 APK 确认详情、章节与图片加载；若此前装过 `mangayun-403-preview` 调试签名包需先卸载一次。

## 发布记录

- 本次发布 tag：`v1.6.19`，目标 commit `8a45122`（`main`）。
- Tag 触发 run `52754357010`（Release extension repository）成功；并行 `main` run `52754328004`、NoyManga preview run `52754356993` 均成功。
- Release 资产：`tachiyomi-zh.mangayun-v1.6.19.apk`、`tachiyomi-zh.noymanga-v1.6.1.apk`、`source.zip`、`repo.json`、`index.min.json`，均已上传。
- `releases/latest` 指向 `v1.6.19`；`repo.json` 中 MangaYun `1.6.19` / `106019`，NoyManga `1.6.1` / `106001`；APK 与 PNG 图标 URL 均 200，`latest/download/repo.json` 与 `index.min.json` 均 200。
