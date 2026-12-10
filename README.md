# NeoKoma

面向 **Mihon / Komikku / TachiyomiSY**（TachiyomiX 1.6+）的 [NeoSekai](https://neosek.ai/) 漫画图源插件。

基于 NeoSekai 官方开放接口（`/api/v1/*`）开发，无需网页解析，支持双模式登录、多线路图床自动回退与失效刷新、高级搜索与榜单浏览。

---

## 安装方式

### 方式一：在 Mihon 中添加图源仓库（推荐，支持自动更新）

1. 打开 **Mihon**（0.20.1+，支持 TachiyomiX 1.6）或 **Komikku / TachiyomiSY**。
2. 前往 **更多 → 设置 → 浏览 → 插件仓库（Extension stores / repos）→ 添加**。
3. 填入下方仓库地址：
   ```text
   https://raw.githubusercontent.com/Elainaicey/NeoKoma/repo/index.json
   ```
   *(若旧版兼容分支需要 `repo.json` 或 `index.min.json`，同样提供 `.../repo/repo.json` 与 `.../repo/index.min.json`。)*
4. 返回 **浏览 → 插件**，搜索 **NeoSekai** 并安装。

### 方式二：直接下载 APK 安装

前往 [Releases](https://github.com/Elainaicey/NeoKoma/releases) 下载最新的 `neosekai-v*.apk` 并在手机上安装（安装后请在 Mihon 插件列表中点击「信任」）。

---

## 功能特性

### 核心浏览与阅读
- **热门 / 最近更新**：对接 `/api/v1/works`，完整适配游标分页（`cursor`）无限翻页。
- **漫画详情**：展示高清封面（绕开网页 R18 模糊占位）、多语言标题偏好、作者/画师拆分、连载状态、分组标签、简介与原名/别名/作品编号/页数/评分统计。
- **章节列表**：一次性拉取全量章节（`/api/v1/works/{id}/units`），自动兼容多话连载与单本同人志（无标题或纯数字标题自动显示为 `正文 (XXP)`）。
- **长章节完整拉图**：对接 `/api/v1/units/{id}/items?limit=100`，超过 100 页自动按 `next_start` 循环拉全。
- **WebView 正确跳转**：点“在 WebView 中打开”直接跳转至 `https://neosek.ai/manga/{id}` 网页端。

### 搜索与高级筛选
- **关键词与高级语法**：有搜索词走 `/api/v1/search`（默认按相关度排序），原生支持站内语法（如 `artist:画师`、`female:标签`、`-排除词`、`RJ01234567`）。
- **ID / 链接直达**：搜索框输入 `id:246790` 或粘贴 `https://neosek.ai/manga/246790` 直达对应漫画。
- **筛选面板**：
  - 浏览模式切换：普通列表/搜索 vs **排行榜**（日/周/月/总榜，浏览/收藏/点赞）
  - 排序方式：相关度 / 最新 / 最近更新 / 热度 / 发行日期 / 人气 / 评分 / 收藏 / 点赞
  - 分类：同人志 / 商业漫画 / 画师 CG / 游戏 CG / 图集 / Cosplay / 欧美 / 韩漫 / 其他
  - 分级多选：`all` / `r15` / `r18` / `r18g`
  - 语言多选：中文 / 日语 / 英语 / 韩语 / 其他
  - 翻译状态（原版 / 人工翻译 / 机翻）与连载状态（未连载 / 连载中 / 已完结）

### 登录与权限（双模式兼容）
- **API Token（推荐主力）**：
  1. 登录网页后前往 `https://neosek.ai/me/api-tokens` 创建一个勾选 **「浏览」** 权限的令牌（`acgp_...`）。
  2. 在 Mihon 中打开 **NeoSekai 插件设置 → API Token** 粘贴保存。
  3. 自动解锁 `r18g` 及 13 个默认隐藏标签，同步账号屏蔽设置，并可在所有 API 线路生效。
- **WebView 登录（免配置兜底）**：
  - 未填 Token 且使用默认主站线路（`neosek.ai/api/v1`）时，在 Mihon 内置 WebView 打开 `https://neosek.ai/login` 登录（支持账号密码与「芯幻登录」SSO），插件自动复用 Cookie 会话。
- **内容过滤开关**：登录态下可在设置中开启 `filter=off` 查看完整列表。

### 网络稳定性与图床容错
- **多镜像无缝切换**：主图床超时或异常时自动按序尝试每张图自带的 `fallbacks[]` 备用节点。
- **失效地址自动刷新**：全部镜像失败或遇到节点重启导致链接为空时，自动通过 `POST /api/v1/media/urls` 按 `image.uid` 刷新并重试。
- **限流与官方退避重试**：内置滑动窗口限流；针对官方可重试错误码 `{10006, 10009, 72012}` 及 `HTTP 429/503` 自动按 `Retry-After` 退避重试。
- **多线路切换**：支持主站（`neosek.ai/api/v1`）、官方独立 API（`api.neosek.ai/api/v1`）及自定义 API 基址。

---

## 本地构建与测试

需要 **JDK 21** 与 **Android SDK（compileSdk 36）**：

```bash
# 运行单元测试
./gradlew :app:testDebugUnitTest

# 构建 Release APK
./gradlew :app:assembleRelease
```

---

## 许可证

本项目遵循 [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0) 开源协议。请合理使用并遵守目标站点的服务条款与频率规范。
