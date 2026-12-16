# 部署踩坑记录与排查手册

> 2026-12-12 发布「文件模式」时踩的一整套坑：CI 构建失败、服务器拉不到镜像、新容器启动崩溃，
> 外加排查过程中容易误判的两件事。本文按"发生了什么 → 怎么定位 → 怎么修 → 怎么预防"整理，
> 以后部署遇到类似问题直接对照。

## 0. 先看这里：日常发布 SOP

正常流程一句话：**推代码到 main，剩下全自动**。

1. `git push origin main` → GitHub Actions 自动构建 web / backend 镜像（backend 里含 wgt 热更新包）；
2. 等 **5~8 分钟**（backend 镜像要打 wgt + Maven 打包，比 web 慢），Actions 两个 job 全绿；
3. 服务器 Watchtower 每 2 分钟自动拉新镜像并重启容器；
4. 验证：`curl http://121.43.43.82:8081/api/app/check-update` 返回**递增的 versionCode** 即发布成功；
5. 手机端：完全退出 App → 重新打开 → 「发现新版本」→ 立即更新。

只有升级 uni-app 基座、新增原生插件、改 manifest 原生配置（图标/权限）才需要重新云打包 APK，
纯前端/后端代码改动一律走热更新。

## 1. 坑一：CI 构建镜像失败——Maven Central 限流（429）

### 现象

推代码后 Actions 的 `personal-hub-backend` job 红叉，失败步骤是「构建并推送镜像」，
日志关键字：

```
Non-resolvable parent POM for com:backend:0.0.1-SNAPSHOT:
Could not transfer artifact org.springframework.boot:spring-boot-starter-parent:pom:4.1.1
from/to central (https://repo.maven.apache.org/maven2): status code: 429, Too Many Requests
```

### 原因

- Dockerfile 里 `RUN mvn dependency:go-offline` 要在容器里**全量下载** Maven 依赖；
- 这一步的 Docker 层缓存只以 `pom.xml` 是否变化为 key，且 **GitHub Actions 的缓存 7 天不用就过期**；
- 过期后重新全量下载，Maven Central 对 GitHub Actions 出口 IP 段限流很凶，429 直接失败；
- 11 月连续成功是因为一直有构建、缓存没过期；隔了三周再发就撞上了。

### 修复（已提交，在根目录 `Dockerfile`）

```dockerfile
# ① 用 buildx cache mount 持久化 Maven 本地仓库，跨构建复用，减少全量下载
RUN --mount=type=cache,target=/root/.m2 \
    for i in 1 2 3 4 5; do \
      mvn -q -DskipTests dependency:go-offline && break; \
      if [ "$i" = "5" ]; then exit 1; fi; \
      sleep 30; \
    done
```

- 外面包一层**重试循环**：429 是瞬时的，间隔 30 秒重试即可过；
- 顺带把 `MAVEN_OPTS` 从 384m 提到 `-Xmx1g -XX:MaxMetaspaceSize=320m`（代码量翻倍后小堆有风险）。

### 预防

无需人为干预：cache mount 让依赖只在首次全量下载；就算再撞 429，重试也能过。
若 CI 再次红在「构建并推送镜像」，先直接 **Re-run failed jobs** 一次再排查。

## 2. 坑二：服务器不自动更新——ghcr.io 直连被墙 / 清单缓存过期

### 现象

CI 全绿、新镜像已在 GHCR 上（versionCode 108），但服务器 `check-update` 迟迟还是 105；
Watchtower 日志里 web 容器更新了 3 次，**backend 始终 `updated=0`**。

### 原因（两个叠加）

1. ghcr.io 的**镜像层文件**走 `pkg-containers.githubusercontent.com`（Fastly CDN），
   大陆服务器直连基本不通——`docker pull` 卡在 `Pulling fs layer` 没有进度就是它；
   而**清单（manifest）API** 在 ghcr.io 主站上，小请求有时能通，所以表现为"能查版本、拉不动层"；
2. 就算清单能通，**CDN 还可能缓存旧的 `latest` 清单**：watchtower 对比本地与远端摘要，
   拿到旧摘要 = "没变化" = 永远跳过。当时 web 的清单恰好新鲜（更新了 3 次），
   backend 的清单一直被缓存成旧值，所以只有 backend 卡住。

### 诊断方法

```bash
# ① watchtower 在干什么（正常应每 2 分钟一条 "Update session completed"）
docker logs --tail 30 personal-hub-watchtower-1

# ② 决定性测试：手动拉一次，看卡不卡
docker pull ghcr.io/bujibujibuji/personal-hub-backend:latest
# 卡在 Pulling fs layer 不动 = 层文件通道被墙，走第 3 节的镜像站方案
```

### 修复：改走南大镜像站 ghcr.nju.edu.cn

南京大学的 ghcr.io 公共镜像站，国内直连、匿名可拉，实测可用
（`ghcr.m.daocloud.io` 对第三方仓库返回 403，不可用）：

```bash
# 稳妥起见按"摘要"拉（内容寻址，任何缓存都骗不了它）：
docker pull ghcr.nju.edu.cn/bujibujibuji/personal-hub-backend@sha256:<CI 日志或 API 查到的摘要>

# 打回本地 ghcr 标签后重建容器
docker tag ghcr.nju.edu.cn/bujibujibuji/personal-hub-backend@sha256:<摘要> \
           ghcr.io/bujibujibuji/personal-hub-backend:latest
cd /opt/personal-hub/Personal-Hub
docker compose up -d backend
```

> 摘要怎么查：浏览器开 `https://ghcr.nju.edu.cn/v2/<owner>/<repo>/manifests/latest` 不方便的话，
> 直接 `docker pull ghcr.nju.edu.cn/<owner>/<repo>:latest` 也可以——镜像站按需回源，
> 拿到的就是最新版。按摘要只是"绝对不会被缓存骗"的保险做法。

### 长期方案（已执行）：compose 指向镜像站

部署目录 `docker-compose.yml` 里两行 image 的 `ghcr.io/` 前缀改成 `ghcr.nju.edu.cn/`：

```bash
cd /opt/personal-hub/Personal-Hub
cp docker-compose.yml docker-compose.yml.bak
sed -i 's|image: ghcr.io/|image: ghcr.nju.edu.cn/|' docker-compose.yml
grep -n 'image:' docker-compose.yml   # 确认两行都改了
docker compose up -d
```

之后 Watchtower 盯的就是镜像站地址，回源新鲜、层文件直连，自动更新恢复正常。

## 3. 坑三：新镜像启动崩溃——服务器 compose 缺新增的环境变量

### 现象

镜像更新成功，但 `http://.../api/**` 全部 502（首页 200，说明 Caddy 正常）；
backend 容器显示 Up 几秒又退出，无限重启。日志关键字：

```
Caused by: java.nio.file.AccessDeniedException: /uploads
    at com.backend.MomentMediaController.createMediaDirectory(MomentMediaController.java:57)
```

### 原因

- 「日常（朋友圈）」模块新增了 `PERSONAL_HUB_MEDIA_DIR` 环境变量的使用（视频存储目录）；
- 服务器上的 `docker-compose.yml` 是旧版本，backend 的 `environment` 里**没有这个变量**；
- 代码回落到默认值 `../uploads/media`，容器工作目录是 `/app` → 解析成**根目录下的 `/uploads`**；
- 应用以普通用户 `hub` 运行，无权在根目录建目录 → 启动即崩；
- 旧镜像没有这个模块，所以三周来一直没事——**新功能首次部署到旧配置服务器才会暴露**。

### 修复

```bash
cd /opt/personal-hub/Personal-Hub
grep -n 'PERSONAL_HUB' docker-compose.yml     # 确认缺哪几个
sed -i '/PERSONAL_HUB_FILE_DIR:/a\      PERSONAL_HUB_MEDIA_DIR: /app/uploads/media' docker-compose.yml
grep -n 'PERSONAL_HUB' docker-compose.yml     # 应多出 MEDIA_DIR 一行
docker compose up -d backend
sleep 20 && curl -s http://localhost:8081/api/app/check-update
```

### 预防

**以后后端新增需要存储目录的功能时**，同时做两件事：

1. 仓库里 `docker-compose.yml` 的 backend `environment` 补上 `PERSONAL_HUB_XXX_DIR`；
2. **手动改一次服务器上的 compose**（服务器上的这份不会被 git 自动更新），补同样的变量，
   并确认目录落在 `/app/uploads` 卷内（该卷属主是 hub 用户）。

## 4. 排查时容易误判的两件事（都踩过）

### 4.0 安卓 13+ 手机无法选择照片/视频（需重新云打包）

现象：日常/笔记里点「照片」「视频」按钮毫无反应（失败被当作"用户取消"静默吞掉）。

原因：`manifest.json` 只声明了老权限 `READ_EXTERNAL_STORAGE`，**安卓 13（API 33）起系统忽略它**，
选择照片/视频必须声明 `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO`。

修复：manifest 的 `app-plus.distribute.android.permissions` 里补上这两个权限，然后**重新云打包 APK**
（权限是原生配置，热更新 wgt 加不上去）。安装后首次选择媒体时系统会弹权限申请，点允许。

教训：页面里选择器的 `fail` 回调不要静默吞掉（现在 `moment.vue` 的 `pickerFail` 会把非取消类错误
toast 出来），否则权限问题会伪装成"按钮没反应"。

### 4.1 探测到的是开发机，不是服务器

打包进 APK 的默认地址是**开发机的 Tailscale IP**（`config.js` 里的 `DEFAULT_SERVER`）。
在这台开发机上 `curl http://100.108.192.39:8081/...` 探测到的是**本机 dev 后端**，
返回的数据跟线上服务器毫无关系。

**教训**：验证线上状态永远用服务器真实地址（公网 `http://121.43.43.82:8081`），
先想清楚"我在请求哪台机器"。

### 4.2 日志"戛然而止"≠进程死了

看 watchtower 日志发现最后一行停在某个时刻，容易误判为"进程挂了"。
实际上那次是**日志命令在那一刻执行的**（tail 只显示到当前）。

**教训**：判断容器死活用 `docker ps -a` 的 STATUS 和 `docker inspect` 的
`State.Status / OOMKilled / ExitCode`，不要只凭日志时间线推断。

### 4.3 热更新弹窗的文案

更新弹窗里显示的说明文字 = **最后一次 push 的 commit message 第一行**（截 120 字符），
不是完整功能清单。docs-only 的提交也会触发构建、让手机弹一次"无意义"的更新提示，
所以纯文档改动可以攒到下次代码提交一起推。

## 5. 常用命令速查

```bash
# ---- 服务器 ----
# 找部署目录
docker inspect personal-hub-backend-1 --format '{{index .Config.Labels "com.docker.compose.project.working_dir"}}'

# 各容器真实状态（Up / Restarting / Exited）
docker ps -a | grep personal-hub

# backend 启动日志（崩溃原因就在这里）
docker logs --tail 40 personal-hub-backend-1

# watchtower 日志（正常每 2 分钟一条 session）
docker logs --tail 30 personal-hub-watchtower-1

# 手动更新（镜像站直拉）
docker compose pull backend web && docker compose up -d backend web

# 本机验证
curl -s http://localhost:8081/api/app/check-update

# ---- 外部 ----
# 线上版本（versionCode 递增 = 发布成功）
curl http://121.43.43.82:8081/api/app/check-update
# 后端存活（200 = 正常，502 = backend 挂了）
curl -o Nul -w '%{http_code}' http://121.43.43.82:8081/api/auth/status
```

## 6. 相关文档

- 部署架构与公网直连模式：`docs/deployment-public.md`
- Tailscale 私有部署：`docs/deployment-private.md`
- App 打包与热更新机制：`docs/mobile-app.md`
- 白屏排查：`docs/app-white-screen.md`
