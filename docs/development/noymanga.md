# NoyManga 使用与开发说明

NoyManga 是独立的中文漫画来源模块，提供热门、最新、关键词搜索、详情、章节和图片阅读。它与 MangaYun 的发布工作流、索引和版本标签分开维护。

## 安装

在 Mihon/Komikku 中安装由 GitHub Actions 构建的 NoyManga APK。开发或验收时，从 Actions 的 `noymanga-release-apk` artifact 下载 APK，再通过宿主应用的扩展安装入口导入；这个 artifact 只包含 NoyManga，不会替换 MangaYun 的仓库索引或 Release 资产。

APK 由 `.github/workflows/build-noymanga.yml` 在 GitHub Actions 中组装。工作流支持手动触发，也会在 NoyManga 模块、契约测试、说明或证据发生变更时运行。不要在本地执行 `assembleRelease`；本地只运行 Kotlin 编译、lint 和单元测试等非 APK 检查。

## 账号设置

打开 NoyManga 来源设置，填写：

- **账号 / 邮箱**：站点账号或邮箱。
- **密码**：使用宿主提供的掩码输入框保存，界面只显示掩码，不在源码、日志或证据中保存密码。
- **使用时自动签到**：默认开启。

凭据由宿主的来源设置保存；仓库没有内置账号、邮箱或密码。清空或更换账号后，来源会清理旧会话并使用新凭据重新登录。

## 使用时自动签到

自动签到是来源操作触发的协作流程，不是后台定时任务：

1. 浏览或阅读来源时，先按设置登录并查询服务器的今日签到记录。
2. 服务器返回 `today=false` 时提交一次签到；返回 `today=true` 时只继续当前的浏览或阅读。
3. 同一账号的签到查询最多每 15 分钟触发一次。日期由服务器定义，应用不会猜测时区或用本地日期替代服务器结果。
4. 签到查询或提交失败不会阻塞已成功的浏览、详情或阅读，也不会把当天标记为已签到；超过 15 分钟后，下一次来源操作会重新查询记录再决定是否提交。
5. 来源闲置或应用关闭时没有后台 scheduler。下一天再次使用来源时才会检查服务器状态。

并发的来源操作共用同一会话和签到流程，因此不会在一个 15 分钟窗口内重复提交。未填写账号或密码时，来源会提示先完成设置。

## API 观察与测试证据

2026-12-11 的脱敏现场观察保存在 [`noymanga-api-evidence.json`](./noymanga-api-evidence.json)。它只记录登录业务成功、`NOY_SESSION` cookie 存在性、热门/最新/搜索非空数量、书籍与章节、39 页阅读器、`image/webp` 图片响应，以及签到记录 `today=true` 和 `sign_requests=0`；cookie 值和凭据均未记录。现场账号当天已经签到，因此没有再次提交真实签到请求。

真实账号已签到的观察覆盖了已签到分支。未签到分支由本地 loopback HTTP fixture 的 API1、SESSION1 和 SOURCE1 测试覆盖：它验证来源入口会在使用时查询记录、只提交一次，并在签到失败时仍返回漫画和页面。这样不会为了制造未签到状态而重复提交真实签到。

## 开发检查

使用 JDK 21 运行计划中的非 APK 检查：

```text
PYTHONDONTWRITEBYTECODE=1 py -3 -m unittest discover -s .github/scripts -p 'test_*.py'
```

完整的 NoyManga Actions 流程还会运行模块测试、`lintRelease` 和 `assembleRelease`，然后上传 `src/zh/noymanga/build/outputs/apk/release/*.apk`。本地验证不替代 Actions APK 构建。
