<p align="center">
  <img src="./src/zh/mangayun/res/mipmap-xxxhdpi/ic_launcher.png" alt="云漫图标" width="96">
</p>

<h1 align="center">MangaYun + NoyACG</h1>

<p align="center">一个面向 Mihon 与 Komikku 的双插件仓库：MangaYun 云漫聚合搜索与 NoyACG 独立漫画来源。</p>

<p align="center">
  <a href="./README.en.md">English</a> | <a href="./README.md">简体中文</a>
</p>

<p align="center">
  <a href="https://github.com/napstablook666/mangayun-mihon-extension/releases"><img src="https://img.shields.io/github/v/release/napstablook666/mangayun-mihon-extension?style=for-the-badge&label=release" alt="GitHub release"></a>
  <a href="https://github.com/napstablook666/mangayun-mihon-extension/actions/workflows/release-mangayun.yml"><img src="https://img.shields.io/badge/JDK-21-3776AB?style=for-the-badge" alt="JDK 21"></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/License-MIT-22C55E?style=for-the-badge" alt="MIT License"></a>
  <a href="https://linux.do/"><img src="https://img.shields.io/badge/LINUX.DO-社区-2EA44F?style=for-the-badge" alt="LINUX DO"></a>
</p>

搜一次，翻十几个中文漫画站的结果，不用每个站单独装一个扩展。MangaYun 把云漫的聚合接口封装成标准 Mihon 扩展——请求走 HMAC-SHA256 签名，响应是 JSON，每本漫画和每个章节用源站 ID 加远端 URL 生成稳定标识，刷新不会漂移。

本仓库还发布独立的 NoyACG 来源。Mihon 添加下方仓库地址后，可分别安装 MangaYun 和 NoyACG；两款扩展独立维护版本，但每次正式发布都会同时更新仓库索引。NoyACG 的使用与签到说明见[开发文档](./docs/development/noymanga.md)。

## 亮点

| 亮点 | 说明 |
|---|---|
| 多站聚合搜索 | 输入关键词一次，接口自动聚合多个中文漫画站的搜索结果 |
| 稳定标识 | 用源站点 ID + 远端 URL 生成唯一标识，刷新不漂移 |
| 签名 JSON API | 请求通过 HMAC-SHA256 签名，不依赖页面抓取或 HTML 解析 |
| 独立漫画来源 | NoyACG 提供热门、最新、搜索、章节阅读和使用时自动签到 |
| 单一仓库管理 | 两款扩展使用同一 Mihon 仓库地址，各自更新版本 |
| 基于 Keiyoushi 框架 | 兼容 Mihon 标准扩展仓库机制 |

## 截图

<p align="center">
  <img src="./docs/screenshots/search-bar.jpg" alt="MangaYun 搜索" width="720">
</p>

<p align="center">
  <em>搜索栏输入关键词，自动聚合多站结果。</em>
</p>

<p align="center">
  <img src="./docs/screenshots/search-results.jpg" alt="聚合搜索结果" width="360">
  <img src="./docs/screenshots/manga-detail.jpg" alt="漫画详情与章节列表" width="360">
</p>

<p align="center">
  <em>左：多站聚合结果。右：漫画详情与章节列表。</em>
</p>

## 快速安装

### 通过扩展仓库

在 Mihon → **设置** → **扩展** → **添加仓库** 中输入以下 URL：

```
https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/repo.json
```

Mihon 也接受 Keiyoushi 风格的 `index.min.json` 入口，同目录会自动解析到同一个仓库：

```
https://github.com/napstablook666/mangayun-mihon-extension/releases/latest/download/index.min.json
```

在扩展列表中按需安装 **MangaYun** 和 **NoyACG**。已有 MangaYun 仓库的用户刷新列表即可，无需再添加地址。

### 开发检查

使用 JDK 21 和 Android SDK；本地只运行非 APK 检查：

```bash
./gradlew :src:zh:mangayun:testDebugUnitTest :src:zh:noymanga:testDebugUnitTest --no-daemon
```

APK 统一由 GitHub Actions 构建和签名。开发预览从 `noymanga-preview-apk` artifact 下载，不用于仓库正式更新。

MangaYun 与 NoyACG 的版本分别由 `src/zh/mangayun/build.gradle.kts` 和 `src/zh/noymanga/build.gradle.kts` 管理。

## 快速开始

安装所需扩展后：

1. **MangaYun：** 打开搜索，输入关键词，选择漫画查看详情和章节；阅读进度由 Mihon 本地保存。
2. **NoyACG：** 在来源设置填写站点账号或邮箱和密码，然后打开来源，选择热门、最新或搜索。默认开启的自动签到只会在使用来源时检查，不会在应用关闭时后台运行。详见 [NoyACG 使用说明](./docs/development/noymanga.md)。

正式版沿用 MangaYun 的发布证书，现有正式版 MangaYun 可直接更新。手动安装过 NoyACG 调试签名预览 APK 的用户，需要先卸载预览版，再从此仓库安装正式版一次。

## 自动发布

推送 MangaYun 的 `vX.Y.Z` 标签或 NoyACG 的 `noymanga-vX.Y.Z` 标签，会触发同一 GitHub Actions 发布流程。每次正式 Release 都包含两款扩展各自版本的 APK、源码归档和双插件索引；保留已有 Release 以支持安装、更新和回滚。

发布先校验两款 APK 的包名、版本和原有正式证书，再上传草稿并验证全部资产，最后切换为最新 Release。切换后的仓库链接也会验证；失败时恢复先前最新 Release。完整步骤见[发布检查清单](./docs/development/release-checklist.md)。

## 参与贡献

欢迎提交 PR。如有问题或建议，请提交 Issue 或直接发起 Pull Request。

> 本项目大部分内容由 AI（DeepSeek、GPT）辅助生成，并经过人工校调。

## 源码

MangaYun 源码位于 `src/zh/mangayun/`，NoyACG 源码位于 `src/zh/noymanga/`。本项目基于 [Keiyoushi extensions-source](https://github.com/keiyoushi/extensions-source) 框架开发。

## 许可

[MIT](LICENSE) © 2026 napstablook666

---

<p align="center">
  <a href="https://linux.do/"><img src="https://ld.xh.do/ld-badge.svg" width="200" alt="LINUX DO"></a>
</p>

<p align="center">
  <a href="https://linux.do/">LINUX DO</a> — 新的理想型社区 · Where possible begins.
</p>
