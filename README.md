# NeoKoma

面向 **Mihon / Komikku / TachiyomiSY**（TachiyomiX 1.6+）的 [NeoSekai](https://neosek.ai/) 漫画图源插件。

基于 NeoSekai 官方开放接口（`/api/v1/*`）开发，无需网页解析，支持主站/备用站线路切换、双模式登录、按标签筛选、跨重启图床自愈与完整高级搜索。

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
- **热门 / 最近更新**：对接 `/api/v1/works`，采用按页索引的并发安全 LRU 游标缓存，支持无限翻页且并发搜索不串页。
- **漫画详情**：展示高清封面（绕开网页 R18 模糊占位）、作者/画师拆分、连载状态、分组标签、简介与原名/别名/作品编号/页数/评分统计。
- **单本刷库优化**：已完结作品与单本同人志 / CG 集自动标记 `UpdateStrategy.ONLY_FETCH_ONCE`，大幅减少书架全局刷新时的无效请求。
- **章节列表**：一次性拉取全量章节（`/api/v1/works/{id}/units`），自动兼容多话连载与单本同人志（无标题或纯数字标题自动显示为 `正文 (XXP)`）。
- **长章节完整拉图**：对接 `/api/v1/units/{id}/items?limit=100`，超过 100 页自动按 `next_start` 循环拉全。
- **画质对齐站内**：阅读图片画质与列表封面画质均按网站命名从高到低排列：**原图**（`original`）→ **高清**（`large`，最高 1920px）→ **省流**（`medium`，960px）。

### 搜索与高级筛选
- **关键词与高级语法**：有搜索词走 `/api/v1/search`（默认按相关度排序），原生支持站内语法（如 `artist:画师`、`female:标签`、`-排除词`、`RJ01234567`）。
- **ID / 链接直达**：搜索框输入 `id:246790` 或粘贴 `https://neosek.ai/manga/246790` / `https://neosekai.net/manga/246790` 直达对应漫画。
- **按标签筛选**：筛选面板内置「包含标签」与「排除标签」输入框（逗号分隔，支持标签名、`namespace:标签名` 别名或数字 ID），自动调用 `/api/v1/tags/lookup` 与 `/api/v1/tags` 解析并缓存 ID，完整兼容全部排序方式。
- **其他筛选维度**：
  - 浏览模式：普通列表/搜索 vs **排行榜**（日/周/月/总榜，浏览/收藏/点赞）
  - 排序方式：相关度 / 最新 / 最近更新 / 热度 / 发行日期 / 人气 / 评分 / 收藏 / 点赞
  - 分类：同人志 / 商业漫画 / 画师 CG / 游戏 CG / 图集 / Cosplay / 欧美 / 韩漫 / 其他
  - 分级多选：`all` / `r15` / `r18` / `r18g`（未勾选时自动遵循网站自身过滤设置）
  - 语言多选：中文 / 日语 / 英语 / 韩语 / 其他
  - 翻译状态（原版 / 人工翻译 / 机翻）与连载状态（未连载 / 连载中 / 已完结）

### 站点线路与登录（双模式兼容）
- **站点线路切换**：支持在设置中一键切换 **主站（`https://neosek.ai`）** 与 **备用站（`https://neosekai.net`）**，同步切换 API 与 WebView 网页地址。
- **API Token（推荐主力）**：
  1. 登录网页后前往站点 `/me/api-tokens` 创建一个勾选 **「浏览」** 权限的令牌（`acgp_...`）。
  2. 在 Mihon 中打开 **NeoSekai 插件设置 → API Token** 粘贴保存。
  3. 自动同步网站账号的内容过滤设置，在主站与备用站间无缝切换。
- **WebView 登录（免配置兜底）**：
  - 留空 Token 时，在 Mihon 内置 WebView 打开当前线路的 `/login` 登录（支持账号密码与「芯幻登录」SSO），插件自动复用 Cookie 会话。

### 网络稳定性与跨重启图床自愈
- **多镜像无缝切换**：主图床超时或异常时自动按序尝试每张图自带的 `fallbacks[]` 备用节点。
- **跨重启图床自愈**：图片链接自动携带 `#nk=<uid>&q=<画质>` 元信息（HTTP 传输层自动忽略，不污染请求）；即使 App 重启导致内存缓存清空，遇到失效节点仍会自动调用 `POST /api/v1/media/urls` 刷新地址并重试。
- **限流与官方退避重试**：内置滑动窗口限流；针对官方可重试错误码 `{10006, 10009, 72012}` 及 `HTTP 429/503` 自动按 `Retry-After` 退避重试。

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
