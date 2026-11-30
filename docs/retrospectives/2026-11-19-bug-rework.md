# Bug、返工与回滚复盘（2026-11-19）

## 范围与口径

请求中的 `[N]` 未填。本次按最近 30 天统计，时间窗为 2026-10-20 至 2026-11-19（UTC+08:00）。证据来自该窗口 Git 历史（17 个提交）、归档 Trellis 任务、项目范围 `trellis mem` 会话摘录，以及当前发布脚本。提交数不等于故障数；只把有日志/任务/代码证据的链路列为确认。没有将未跟踪工作区被移除当成业务回滚，也没有把本次复盘会话计入事件。

## 结论

最明显的共同根因是**发布链路缺少跨产物一致性闸门**：源码修复、扩展版本、APK 文件名、APK 内 manifest、仓库索引和 Release 标签分别生成，发布前没有自动证明它们描述同一个版本。其次是**外部协议契约变化后验证不够端到端**，以及**项目知识只留在被忽略的 AI 工作区**，导致规则无法随仓库交接。

本窗口未找到已确认的业务回滚或 revert 提交。看到的是多次 CI/发布脚本修补、一次版本纠正和一次 Android 端复验；它们不能都算独立 bug。

## 事件时间线

| 日期 | 证据 | 事件与分类 | 影响 / 判断 |
|---|---|---|---|
| 10-31 | `b93c3b0`; `10-31-mangayun-spa-adapt` PRD、源码/站点验证记录 | MangaYun SPA 更换接口形态；补热门/最新、`/m/` key、DTO、代理封面与 Referer。外部契约漂移，不直接算内部回归 | 多处跨层适配；验证主要来自线上接口与构建，后续实机仍发现 403，说明检查边界未覆盖最终交付物 |
| 10-31 | `c372ea7`, `c127c3c`, `7463a51` | 发布 workflow 建成后连续修复 Release notes 生成和过期 release/tag 清理失败 | 同一发布通路在约 11 分钟内有两次 CI 修复；自动化分支/空输出行为未在发布前覆盖 |
| 10-31 | `ef2fb89`; `10-31-fix-mangayun-detail-403` 任务与 source contract | Hamreus 图片需要 `https://www.manhuagui.com/` Referer | 站点/CDN 差异此前未成为强制契约测试；规则已写入当时本地 spec，但后来随工作区取消跟踪而离开 Git |
| 11-10 | `f6ef63e`; 会话 `01a1c2f6-758c-7419-b7be-1dce69dd42ce` | 服务端 API 签名协议变化；旧算法导致 POST 403。会话记录新签名实现后 API 和 Gradle 检查通过 | 外部协议变化造成真实故障；不是 10 月图片 Referer 的同一根因。初次诊断的请求脚本曾生成空 nonce，制造了需排除的假阳性 |
| 11-10 | 同一会话；`6ae1413` | 新签名 APK 首次仍报告 1.6.11，用户手机装的不是新代码；随后将 versionCode 从 11 提至 12，构建、发布，再经手机确认成功 | **确认的发布返工**：错误版本产物进入新标签/Release，排查阶段先误以为代码仍有问题，后来才定位客户端安装版本 |
| 11-14 | `8b27588`, `823d438` | 将 `.trellis/`、`.agents/` 等 AI 工作区及独立参考文档加入 ignore/停止跟踪 | 这是刻意的仓库整理，不是业务回滚；副作用是被 Git 跟踪的 source contracts、归档任务、经验记录同时消失，知识没有替代的仓库内落点 |
| 11-14 | `87c9f9c`, `2e26dcb` | 新增扩展仓库索引并调整 README 语言入口 | 有明确功能产出；新增 JSON 发布产物，但当时没有可见的独立离线验证测试 |

## 根因与重复成本

1. **产物身份没有单一、自动验证的发布契约（已确认，高置信）**。`f6ef63e` 修改签名实现，`6ae1413` 再单独提升版本；历史会话明确记录新 tag 下 APK 仍叫 `tachiyomi-zh.mangayun-v1.6.11.apk`，手机报告也安装了 1.6.11。后续靠人工读 Release asset 和手机版本排查才发现。缺少的应是 tag、生成的 source-info、APK 文件名及 manifest package/versionCode/versionName 的一致性校验。
2. **验证停在源码/接口/构建层，没有以最终 APK 和设备安装版本闭环（已确认，中高置信）**。构建成功证明“代码可编译”，不证明“Release 上传的是正确版本”或“手机正在运行它”。应把最终 APK manifest 和 Release asset 纳入 CI；运行时复验仍需记录客户端版本。
3. **对外部协议边界的回归覆盖偏弱（已确认，高置信）**。SPA 响应 wrapper、详情 key、不同图片 host 的 Referer、签名与 proof-of-work 均由站点端控制。两类 403（图片 Referer 与 API 签名）性质不同，不该混为一个 bug；但共同暴露了 API/DTO 与图片域名规则没有对应的离线样例/契约测试。
4. **自动化错误分支没有小型可重复测试（已确认，中高置信）**。同一 workflow 在 10-31 的发布操作附近连续两个 fix 提交。源码显示 notes 用 `grep` 命中类别、空变量和 tag 历史计算，难以离线验证；本次将分类移入 Python helper 并添加空类别/无历史用例。
5. **知识载体生命周期与 Git 策略冲突（已确认，高置信）**。11-14 的忽略规则一次性让 33 个 AI 工作区文件停止跟踪，其中有已验证 source contracts 和历史 PRD。忽略本地 AI 状态本身合理，问题是没有在 `docs/` 建立受版本控制的项目事实与检查规则副本。

## 数量与证据边界

- 窗口共 17 个 Git 提交：5 个 `fix:`、7 个 `chore:`、2 个 `release:`、1 个 `feat:`、1 个 `ci:`、1 个 `docs:`。类别按提交标题机械统计，不能当作 5 个独立线上事故。
- 可确认的端到端返工至少 1 条：11-10 签名修复后的 APK 版本不匹配，后续补版本并重新发布/验证。
- CI 发布逻辑同日 2 次直接修复；另有多次发布准备/归档操作。它们反映发布通路成熟度，不代表 2 次线上回滚。
- `git log` 未见 revert 标题或 revert 提交；会话检索未找到发布回滚记录。结论是“**无已验证回滚证据**”，不宣称所有远程操作都已被穷尽审计。
- 当前工作树可见的最终 `v1.6.12` APK 名称为 `tachiyomi-zh.mangayun-v1.6.12.apk`，但这只是当前本地产物，不代替旧 Release 的完整资产快照。错误 APK 的历史证据来自当时 session 的报告与终端记录。
- 11-10 的签名细节是会话记录和已提交实现证据；此复盘没有重新从当前上游抓取其协议，不将它标为今日仍然有效的服务端契约。

## 已实施与待做的预防

| 优先级 | 改进 | 状态 / 验收 |
|---|---|---|
| P0 | 发布前校验 tag == source-info versionName，APK 文件名与模块匹配，`aapt dump badging` 中 package/versionCode/versionName 与 source-info 完全一致；不匹配不得生成 repo index 或更新 Release | 本次修改 `.github/scripts/generate-repo.py` 和 workflow；离线模拟匹配与不匹配用例 |
| P0 | 把 release note 分类放进 Python helper，覆盖 Conventional Commit scope、空类别、无历史/空提交；checkout 拉完整 tags | 本次修改；离线单测与 shell/YAML 检查 |
| P1 | 建立 `docs/development/release-checklist.md` 和站点契约规则；Trellis 本地 spec 链到 Git 跟踪文档，不改变 AI 目录 ignore 策略 | 本次新增文档与本地索引链接 |
| P1 | MangaYun API/DTO/Referer/签名至少用 mockWebServer 或等价 fixture 覆盖关键 request/response 和主机映射 | 当前仓库无此类自动化测试；后续单独建任务，避免本次泛化改造 |
| P2 | 每次发布保留 Release tag、APK manifest 和设备扩展版本的三方核验记录 | 发布清单已要求；设备侧仍是人工验证，不伪称 CI 可验证 |

## 复现与检查

- `python -m unittest discover -s .github/scripts -p 'test_*.py'`
- `git diff --check`
- GitHub Actions 对实际 tag 执行 `lintRelease` / `assembleRelease`，并运行发布脚本测试。
- 错误版本的负向用例必须在 `repo.json`、`index.min.json` 写出前失败；工作流不会调用 GitHub Release API。
- 本地历史复盘只读；本次不推送 tag、不改动远端 Release，也未做当前在线 MangaYun API 探测。
