# Personal Hub

个人化生活与知识管理系统，长期保存笔记、日记、图片、附件和穿搭记录。
前端为 **uni-app（Vue 3 + Vite）**，可打包为 Android App 安装到手机；后端 Spring Boot 与 MySQL 部署在服务器上，App 与网页版共用同一套数据。

## 当前结构

- `frontend/`：uni-app 前端（编译目标：Android App + H5 网页）
- `backend/`：Spring Boot 后端与笔记、日记 CRUD API
- `uploads/`：图片和附件存储目录
- `docs/`：项目设计与部署文档（App 打包见 `docs/mobile-app.md`，白屏排错见 `docs/app-white-screen.md`，部署踩坑与排查见 `docs/deploy-troubleshooting.md`）
- `docker-compose.yml`：服务器部署配置（MySQL、Spring Boot、H5 前端）

## 启动前端（H5 开发模式）

先在一个终端启动后端：

```powershell
cd backend
$env:PERSONAL_HUB_DB_PASSWORD = 'personal_hub 数据库用户密码'
$env:PERSONAL_HUB_ADMIN_USERNAME = 'admin'
$env:PERSONAL_HUB_ADMIN_PASSWORD = '你为 Personal Hub 设置的登录密码'
mvn -s test-settings.xml -gs test-settings.xml spring-boot:run
```

再在另一个终端启动前端：

```powershell
cd frontend
npm install
npm run dev:h5
```

打开终端里提示的本地地址，进入“笔记”或“日记”即可新增、查看、编辑和删除。笔记正文支持两种编写方式：Markdown 源码编辑（支持代码块、附件、外链）和富文本备忘录（类似 Word / 手机备忘录的所见即所得编辑），也可在 Markdown 笔记里插入图片并预览，原始文本保存在本机 MySQL 的 `personal_hub` 数据库中（`notes.content_type` 区分 `markdown` / `richtext`）。首页右上角的“日常”是类似朋友圈的私人动态流（仅登录本人可见），支持文字、图片、视频和“实况”（照片 + 6 秒内小视频，点封面播放），视频流式播放需要 `PERSONAL_HUB_MEDIA_DIR` 目录（默认 `uploads/media`，Docker 部署已在同一数据卷内）；首次启动时会自动创建数据库和 `notes`、`diaries`、`moments` 表。H5 开发服务器会把 `/api` 请求转发给端口 8080 的后端。

“日记”按天记录：每篇日记可以选择日期（支持补记）、天气和心情，标题可留空；正文同样支持 Markdown 编辑、预览和图片上传（复用笔记的图片上传通道，保存在 `uploads/` 中）。

笔记支持「笔记本」分层管理：笔记 Tab 最外层是笔记本列表，还没归入笔记本的笔记会直接以卡片形式平铺在列表下方，不用专门整理——列表页可以直接新建笔记，也可以把散落的笔记移动进笔记本；删除笔记本时里面的笔记会散落回列表，不会丢失。笔记与笔记本都支持导出为 Markdown（.md）、网页（.html）或纯文本（.txt）文件——单篇导出、整本导出、全部合并导出均可，富文本备忘录会做轻量格式转换，导出文件里的站内图片链接会自动补全为绝对地址。对应 API：`/api/note-books`（列表 / 新建 / 重命名 / 删除 / `/{id}/export`）与 `/api/notes`（CRUD / `/{id}/book` 移动 / `/{id}/export`、`/export` 导出）。

打包 Android App 的完整步骤见 `docs/mobile-app.md`（HBuilderX 云打包，无需安卓开发环境）。

## 手机 App

- 手机端以 Android App 形式安装使用，数据仍然保存在服务器上，需要联网访问；
- **App 支持热更新**：日常更新只需推送代码，App 启动时会自动提示一键升级前端，无需重新打包安装 APK；
- App 登录页可随时修改服务器地址，方便在不同网络间切换；
- 换手机或重装 App 都不会丢失数据，数据备份依旧只需备份 MySQL 与整个 `uploads/` 目录。

上传的 JPG、PNG、GIF、WebP 图片保存在项目根目录的 `uploads/` 中，单张最大 10MB。普通附件保存在 `uploads/files/` 中，单个最大 50MB；MySQL 的 `attachments` 表保存附件原始名称和存储信息。点击附件链接会在应用内预览：`.md` / `.txt` 直接渲染，`.doc` / `.docx` 由后端转换为简化排版后预览（限 20MB，图片与复杂格式建议下载查看），其他格式引导下载打开。部署和备份时需要同时保留 MySQL 数据库与整个 `uploads/` 目录。可以通过 `PERSONAL_HUB_UPLOAD_DIR` 和 `PERSONAL_HUB_FILE_DIR` 环境变量修改保存位置。

首页的「文件」是独立的文件库模式：上传 PDF、PPT、Word 等文档集中管理，支持按类型筛选（PDF / PPT / Word / 文本）、在线预览、下载打开和删除，上传成功后自动进入预览。预览能力：`.md` / `.txt` 直接渲染；`.doc` / `.docx` 转换为简化排版；`.ppt` / `.pptx` 按页提取标题、正文与表格（限 20MB，动画与配色不保留）；`.pdf` 在网页版内嵌浏览器自带查看器，App 端自动调用系统应用（WPS / 系统 PDF 查看器）打开完整版式。App 端选择任意文档借助 plus.android 调起系统文件选择器（仅 Android；iOS 请使用网页版上传）。对应 API：`/api/files`（上传 / 列表 / 删除）、`/{id}/preview` 与 `/{id}/download`。

数据库连接默认使用 `127.0.0.1:3306` 和专用的 `personal_hub` 用户。可以通过 `PERSONAL_HUB_DB_URL`、`PERSONAL_HUB_DB_USERNAME`、`PERSONAL_HUB_DB_PASSWORD` 环境变量覆盖，密码不写入项目文件。

首次启动时，后端会使用 `PERSONAL_HUB_ADMIN_USERNAME` 和 `PERSONAL_HUB_ADMIN_PASSWORD` 创建管理员。登录密码至少 8 位，并以 BCrypt 哈希保存在 MySQL 中；环境变量中的明文密码不会写入数据库。环境变量是账号的唯一来源：修改 `.env` 后执行 `docker compose up -d backend`（重建容器），用户名和密码就会同步更新，无需连数据库改密码；`.env` 里的密码为空或不足 8 位时保留原密码不变。

如果从 IDEA 启动后端，请在运行配置的环境变量中加入上述变量，然后重新启动后端。MySQL 数据需要使用 `mysqldump` 等方式定期备份。

当前使用项目内的 `backend/test-settings.xml` 绕过本机格式有误的 Maven 全局配置。修好全局 `settings.xml` 后可直接使用普通 `mvn` 命令。

## 图片访问说明

App 端渲染笔记内图片时不携带登录会话，因此 `GET /api/images/*` 对未登录请求开放；图片文件名为随机 UUID，无法枚举，隐私风险可控。**附件下载（`/api/files/**`）仍然必须登录**。

## 服务器部署

推荐按 `docs/deployment-public.md` 部署：**手机 App / 浏览器直接访问 `http://服务器IP:8081`**，不需要域名和备案，零额外费用；代码推送到 GitHub 后由 Actions 自动构建镜像，服务器上的 Watchtower 每 2 分钟自动拉取更新，**推代码约 5~8 分钟后线上即可看到效果**，全程无需登录服务器。以后想要更安全，再按同一文档的"模式 B"升级为域名 + HTTPS。

如果不购买服务器公网条件，也可以按 `docs/deployment-private.md` 使用 Tailscale 私有网络连接服务器；手机（App 或浏览器）登录同一个 Tailscale 账号后，通过专属 HTTPS 地址访问。MySQL 与上传文件放在持久化卷中，更新时重建容器不会丢数据。

## 后续计划

1. 文件库增强：Excel 表格预览、文件夹分组与搜索
2. 增加修改密码和登录安全设置
3. 逐步加入穿搭和全局搜索
