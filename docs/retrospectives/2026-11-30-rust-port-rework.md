# Bug、返工与重复修改复盘（2026-11-30）

## 范围与口径

时间窗：2026-11-19 至 2026-11-30。证据来自 Git 历史、本会话 rust-anything 迁移全程记录（record/gate/diff 调试链、审阅与 QA 子代理往返）、以及 2026-11-19 复盘的延续状态。11-19 复盘的发布链路根因（产物一致性闸门、notes 自动化、知识落点）已在 `01871fc` 落地并经 v1.6.13 发布验证，本文不重复计为未修复问题，只把新暴露的同族问题计入。

## 本窗口事件

| 日期 | 证据 | 事件 | 成本 |
|---|---|---|---|
| 11-30 | record 调试链（会话记录） | kotlinc 不在 PATH（.bat 无法被工具直接执行），自建 csc shim；Dto.kt 的 `@Serializable` 因 kotlinc lib 目录不在默认 classpath 编译失败，shim 注入 serialization jars | 3 轮调试才让 record 跑通 |
| 11-30 | record 调试链 | `MangaYunApi.kt` 顶层 `set` 引用编译报错——record root 放了整个扩展目录，record harness 拉进了带 OkHttp 的文件 | 1 轮，改为独立 recording root |
| 11-30 | lib.rs 两次被覆盖 | 手写测试放进 `lib.rs`，`rust-anything refresh` 重新生成后抹掉；重写后审阅者又把测试移回 port.rs 的 `cfg(test)`，会再次顶破 size gate | 同一文件改 4 次 |
| 11-30 | 审阅修复 #5 被推翻 | 审阅建议与 size gate（3x 硬条件）冲突；按 gate 优先推翻，再走一轮同步 | 1 轮往返 |
| 11-30 | QA parity-spotcheck FAIL | 简报凭记忆写规范：nonce 写成整数、header 写成管道连接、take(12) 误写作用于 challenge——三处与代码不符；port.rs 与实际 Kotlin 完全一致 | 子代理正确识别"简报过期"，1 轮 QA 往返 |
| 11-30 | omt git commit 拒绝 | `MangaYunApi.kt` 混着上一会话未提交的端点移除 + 本次抽取，omt 检测到混合改动拒绝提交；手工拆 patch 分成两个提交 | 1 轮提交拆分 |
| 11-30 | record 指纹警告 | `MangaYunCore.kt` 记录后被重新格式化，指纹过期；行为无关（diff 全过），但每次格式化都会再触发 | 外观性，遗留 |

## 根因：把两个窗口放在一起看

11-19 复盘的五条根因里，三条在本会话以新形态复发。共同根因不是"迁移难"，而是**开工前与交付前的验证位置不对**：

1. **起点假设未验证（复发：高置信）**。11-19 的"验证停在源码层"与本会话的"工具链假设未验证"是同一族：kotlinc 在 PATH、JAVA_HOME 有效、gradle 只编译目标模块——三个假设各付一轮调试。共同点是**开工前没有一条 preflight 把所有环境前提一次验完**。
2. **规格与代码脱钩（复发：高置信）**。11-19 的根因"知识留在被 ignore 的工作区"与本会话 QA 简报过期是同一族：写规范的人凭记忆写，不引用代码行号。子代理拿简报对代码，发现简报错了——错的是写简报的人。两族都指向同一预防：**引用 path:line，而不是引用记忆**。
3. **生成物与手写内容同文件（复发：中高置信）**。11-19 的"AI 工作区 untrack 后知识消失"与本会话 lib.rs 两次被 refresh 抹掉是同一族：文件一半是工具生成的、一半是人写的，任何一方重新生成都会吃掉另一方。技能文档其实已写明 lib.rs 是生成的（我违反了），说明**规则存在不等于规则被执行**，需要把执行点放到流程里。
4. **流程规则与完成条件冲突（复发：中置信）**。size gate 3x 是硬完成条件，审阅建议（测试移回 port.rs）会让 gate 再挂。冲突时完成了两轮往返才收敛。共同预防：**改文件前先过一遍会被计数的 gate**。
5. **提交卫生（复发：中置信）**。接手一个文件时没先看它有没有未提交的遗留改动，导致一个文件两个关注点，omt 的保护机制拒绝提交。预防：**接手文件先 `git diff` 看遗留**。

## 已实施与待做的预防

| 产出 | 内容 | 状态 |
|---|---|---|
| `AGENTS.md`（仓库根，本仓库首个） | 开工 preflight、简报引用 path:line、生成物不含手写内容、gate 优先于审阅建议、接手文件先查遗留 | 本文档同批落地 |
| `scripts/dev-preflight.ps1` | 一次验完 JDK/kotlinc/cargo/gradlew/JAVA_HOME，失败即退出 | 本文档同批落地 |
| rust-anything 技能补一句 | 技能已写明 lib.rs 是生成的；补"测试放 `tests/`，不要放 port.rs 的 `cfg(test)`（size gate 计 port.rs 行数）" | 本文档同批落地 |
| 复盘文档 | 本文档 | 本文档同批落地 |

## 复现与检查

- `powershell -ExecutionPolicy Bypass -File scripts/dev-preflight.ps1`
- `git diff --check`
- 复盘只读，不推送、不动远端。
