# 漫圈广场入口与交付复盘（2026-12-11）

## 范围与结论

回看 12-10 的社区接入、1.6.16 Actions 构建，以及 12-11 用户截图后的入口调整。确认的共因是验收停在了中间层：接口能返回漫画、分页测试通过、APK 构建成功，分别被当成了入口可发现、测试确实执行和扩展商店已更新的证据。

这次没有发现需要恢复旧提交的线上回滚。返工主要是入口设计重做、分页签名及测试同步修改、KSP 配置纠正和交付状态澄清。

## 已确认的事件

| 证据 | 问题与返工 | 本次处理 |
|---|---|---|
| `6c1cf3c` 将广场放入搜索筛选；12-11 用户截图和“广场在哪”的反馈 | 默认浏览仍是旧首页。来源复选框只在结果返回后隐藏条目，没有减少上游请求 | 默认浏览接入 `hot`，最近更新接入 `latest`；空搜索选择热门、精选、漫评、漫单，有词搜索仍走全站；移除来源复选框 |
| [Actions 48673261762](https://github.com/napstablook666/mangayun-mihon-extension/actions/runs/48673261762) 对 `6c1cf3c` 构建成功；当时最新正式 Release 仍为 v1.6.15 | `main` push 只上传 1.6.16 artifact，按 workflow 条件跳过索引及正式 Release。构建完成没有让扩展商店更新。截图未记录安装版本，不能仅靠截图断言具体版本 | 本次使用新 tag v1.6.17 发布，并从正式 Release 下载 APK 和索引核对 |
| 12-10 Gradle 曾出现 `NO-SOURCE`，后又因测试 source set 没有 `@Source` 而 KSP 失败 | 任务图和 `BUILD SUCCESSFUL` 不足以证明测试被发现；测试目录与生产代码生成配置没有一起确认 | 已配置 Kotlin 测试目录并限定 KSP；CI 新增 JUnit 报告检查，要求社区测试实际存在、全部执行且通过 |
| 12-11 将 `MangaYun` 改为具体类后 KSP 报错；`SourceProcessor.kt` 的 `validateConcreteSource` 明确限制 custom base URL 与构造参数 | 为方便入口改动而改变 source 形态，越过了已有生成器契约 | 恢复抽象 source，保留现有 source 身份、自定义地址和收藏链接 |
| 去除来源筛选时，分页器参数、调用和测试多次同步修改 | 不先冻结最终入口和请求语义，会让实现与测试反复跟随中间方案变化 | 将最终入口契约写入 `site-contracts.md`；使用现有编译、分页测试和 Spotless 验证同一候选 |

## 落实的预防措施

1. `AGENTS.md` 增加默认入口验收规则。开工先明确入口、空输入与关键词路由，以及控件实际影响；验收从用户报告的路径开始。
2. `.github/scripts/check-community-tests.py` 在现有 Release workflow 中检查社区 JUnit 报告。缺报告、空 suite、失败、错误或跳过均阻止进入 APK 构建；离线用例验证旧的无测试情形被拦截，正常报告可通过。
3. `docs/development/release-checklist.md` 区分 `main` artifact 和 tag Release，记录 tag、commit、run URL 与 asset 名；保留设备安装版本及原始路径验收要求。
4. 环境预检、代码引用、生成物分离和共享文件提交规则已有规定，本次继续使用，不再复制成新 Skill 或第二套规则。

## 本次验收范围

- 本地只运行非 APK 检查：社区分页单元测试、Spotless、发布脚本测试和报告检查；APK lint、组装、签名及索引生成由 GitHub Actions 执行。
- API 卡片到详情和章节的历史烟测见 `site-contracts.md`，不重复宣称它验证了新入口的设备界面。
- 当前环境未开放 Device hub 的 agent access，也没有可用的本地 Android SDK 设备工具。正式发布后仍需在目标 Mihon 中确认安装版本、默认浏览、最近更新、空搜索分类、有词全站搜索及打开章节；发布结果与设备验收分别报告。
