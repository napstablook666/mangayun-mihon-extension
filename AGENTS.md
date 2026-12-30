# Agent 工作规则（komikku 仓库）

本仓库是 MangaYun Mihon 扩展（Keiyoushi 风格）+ 发布流水线。全局 `~/.pi/agent/AGENTS.md` 的通用规则仍然适用，这里只放本仓库特有的。从 2026-11-30 复盘（docs/retrospectives/）沉淀。

## 开工前：preflight

移植、构建、发布类任务开工前先跑一次：

```
powershell -ExecutionPolicy Bypass -File scripts/dev-preflight.ps1
```

它一次验完 JDK 21、kotlinc、cargo、gradlew、JAVA_HOME。失败就先修环境再动手，不要边干边撞。环境前提没验证就开工的代价已实测：kotlinc 缺 shim、JAVA_HOME 指错路径、gradle 拉全仓库，各付了一轮调试。

## 简报与规格：引用代码，不引用记忆

给子代理的简报里写规范（函数签名、请求格式、header 名）时，必须先读代码并引用 `path:line`，禁止凭记忆写。QA/审阅拿简报对代码时，简报过期会让子代理误报 FAIL，白走一轮往返。

## 生成物不含手写内容

工具生成的文件（rust-anything 的 `src/lib.rs`、生成的 java wrapper、发布脚本的输出）只由工具写。测试与手写内容放 `tests/` 或独立文件。`rust-anything refresh` 会整体重新生成 lib.rs，手写内容会被抹掉——已实测两次。

size gate 计 `port.rs` 行数：测试放 `tests/`，不要放 port.rs 的 `cfg(test)` 模块，否则会顶破 3x 线。

## gate 优先于审阅建议

审阅者的修复建议如果会让某项 gate（size、diff 用例数、编译）再挂，完成条件优先：先在本地跑 gate 验证建议，再决定采纳或推翻。不要靠两轮往返收敛。

## 接手文件先查遗留

编辑一个文件前先 `git diff` 看它有没有未提交的遗留改动。有就先把遗留拆成独立提交，再做自己的改动——一个文件两个关注点会让提交保护机制拒提交，手工拆 patch 很痛。

## 性能调查：先定指标，保留证据

先记录目标指标、典型负载和固定资源预算，再选择热点。区分 CPU/分配等局部指标与用户端到端指标，收益估算要包含网络、限流和其他未优化成本。

比较候选时使用同一输入、等工作量和同一环境。PoW 必须保留计数器顺序、首个命中、耗尽上限和输出等价；将不同 nonce 的命中次数与实现差异分开统计。

清理临时目录前，先归档支撑结论的基准脚本、固定输入、运行命令、环境和原始输出。缺少复现材料的数字只作探索线索，不作发布收益。

## 面向用户的功能：从默认入口验收

新增或调整浏览功能时，先写明用户从哪个入口进入、空输入与关键词各走什么请求、控件实际改变什么。结果返回后的本地隐藏不代表减少上游请求或提速。验收从用户报告的入口开始；API/分页单测通过只覆盖对应层，设备截图与安装版本另行记录在发布检查中。

## 站点协议轮换：以线上 bundle 为准，双端口由 CI 校验

站点加密参数（MangaYun 的 salt、签名元组、同源头要求）以线上页面 bundle 的实际逻辑为准，不把 `site-contracts.md` 的旧快照当现状。403 先跑差分探针（旧/新 salt × 有/无同源头），一次只变一个变量，结果写回契约。轮换 salt 时同步 Kotlin core、`rust/core-rs/src/port.rs` 和 `cases.jsonl`；CI 不构建 Rust，`.github/scripts/test_mangayun_signing_parity.py` 重放 fixture 并比对两侧常量，是 Rust 端口会被执行的唯一校验，提交前跑整套 `.github/scripts`。

## 发布

APK 构建固定通过 GitHub Actions 执行，永远不在本地构建 APK。本地只运行代码检查和非 APK 测试。

发布流程与检查以 `docs/development/release-checklist.md` 为准，站点契约以 `docs/development/site-contracts.md` 为准。打 tag 前本地跑一遍 CI 同款测试：

```
PYTHONDONTWRITEBYTECODE=1 py -3 -m unittest discover -s .github/scripts -p 'test_*.py'
```
