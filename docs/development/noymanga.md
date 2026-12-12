# NoyManga 使用与开发说明

NoyManga 是独立的中文漫画来源模块，提供热门、最新、关键词搜索、详情、章节和图片阅读；它与 MangaYun 共用 Mihon 仓库和正式发布流程，但保留独立版本与来源实现。

## 安装与发布

Mihon 与 Komikku 用户只需添加一次仓库，然后在扩展列表按需安装 MangaYun、NoyManga 或两者。现有 MangaYun 仓库用户刷新扩展列表即可：

```text
https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/repo.json
```

也可使用兼容入口 `https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/index.min.json`；两个地址都列出同一发布快照中的两款扩展。正式版本沿用现有 MangaYun APK 签名证书。

开发预览从 GitHub Actions 的 `noymanga-preview-apk` artifact 获取。它是单插件预览包，不会更新正式索引；若预览包使用调试签名，安装正式版前需先卸载预览版。正式仓库更新由 `release-mangayun.yml` 统一发布：MangaYun 使用 `vX.Y.Z`，NoyManga 使用 `noymanga-vX.Y.Z`；每个 Release 都包含两款插件和双插件索引。

APK 只在 GitHub Actions 组装和签名。本地只运行 Kotlin 编译、lint 和单元测试等非 APK 检查。

`.github/workflows/build-noymanga.yml` 只构建开发预览；正式版由 `.github/workflows/release-mangayun.yml` 统一发布。

## 账号设置

打开 NoyManga 来源设置，填写：

- **账号 / 邮箱**：站点账号或邮箱。
- **密码**：使用宿主提供的掩码输入框保存，界面只显示掩码，不在源码、日志或证据中保存密码。
- **使用时自动签到**：默认开启。

凭据由宿主的来源设置保存；仓库没有内置账号、邮箱或密码。清空或更换账号后，来源会清理旧会话并使用新凭据重新登录。

## 浏览与搜索筛选

打开来源的筛选菜单后，选择条件并应用：

- **完结状态**：全部、连载中、已完结，同时适用于浏览和关键词搜索。
- **浏览排序**：留空关键词时，按最多浏览、最新更新、最多收藏或最高评分排列。
- **搜索方式**：输入关键词后，按名称、标签或作者搜索；结果仅包含漫画。
- **搜索排序**：输入关键词后，按默认、最多浏览、最多收藏或最高评分排列。

排序与完结条件会随请求发送到站点，翻页时继续保留；重置筛选会恢复默认值。来源首页的“最近更新”和“浏览”仍分别使用最新更新、最多浏览排序。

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

使用 JDK 21 运行计划中的非 APK 检查。worktree 不包含 `local.properties` 时，先设置 `ANDROID_HOME`/`ANDROID_SDK_ROOT` 指向本机 Android SDK（或在仓库根目录创建 `local.properties` 并写入 `sdk.dir`）：

```bash
./gradlew :src:zh:noymanga:testDebugUnitTest :src:zh:noymanga:spotlessKotlinCheck :src:zh:noymanga:lintRelease --no-daemon
PYTHONDONTWRITEBYTECODE=1 py -3 -m unittest discover -s .github/scripts -p 'test_*.py'
```

预览流程运行 NoyManga 模块测试、`lintRelease` 和 `assembleRelease` 并上传 APK；正式发布流程测试、lint、构建和签名两款扩展，验证完整草稿资产后再切换最新 Release。发布与回滚步骤见[发布检查清单](./release-checklist.md)。

## 设备验收

自动化测试覆盖请求协议和来源入口；界面流程使用 GitHub Actions 的 `noymanga-preview-apk` artifact 安装后执行，每步记录截图或录屏：

1. 打开浏览页的 NoyManga 来源并点“筛选”：应出现完结状态、浏览排序、搜索方式、搜索排序四项，默认依次为全部、最多浏览、名称、默认。
2. 关键词留空，将浏览排序依次切到最新更新、最多收藏、最高评分并应用：列表应按对应排序刷新；翻到第 2 页后排序保持不变。
3. 关键词留空，将完结状态依次切到连载中、已完结：结果只应包含对应状态的漫画。
4. 输入关键词，将搜索方式依次切到标签、作者，搜索排序依次切到最多浏览、最多收藏、最高评分并应用：结果只应包含漫画，翻页后条件保持不变。
5. 点“重置”：四项恢复默认；再次浏览应回到最多浏览排序。
6. 保存账号后重新进入浏览和搜索：应复用已保存凭据直接登录，来源首页“最近更新”仍按最新更新排序。
