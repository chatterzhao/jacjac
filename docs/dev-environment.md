# AirControl 开发环境（deck）

> 上游：[README.md](README.md)、[roadmap.md](roadmap.md) Phase 0、[architecture.md](architecture.md) 第 3 节
> 工具：[deck](https://gitee.com/zhaoquan/deck) —— 容器化开发环境 CLI，本机已安装（`deck --help`）。
>
> **通用编译、运行、调试信息见 [deployment.md](deployment.md)。** 本文聚焦 deck 容器化开发环境。

## 1. 为什么用 deck

Phase 0 的跨平台验收要求「另拿一台 Linux 测试机（或 Docker 容器）验证纯终端连通性，
确保架构不为单机绑死」。deck 用 `.deck/` 三层配置把这套环境固化进仓库，
一条命令即可重建同样的 Linux Server服务端环境。

## 2. 三层目录

| 目录 | 作用 | 入库 |
|---|---|---|
| `.deck/templates/` | 官方模板，`deck start` 每次从 gitee 覆盖 | 忽略 |
| `.deck/custom/` | 本项目自定义模板，**唯一事实源** | **入库** |
| `.deck/images/` | 构建记录（custom 的副本 + 环境改写） | 忽略 |
| `.deck/config.json` | 模板仓库地址 | 入库 |

改配置只改 `custom/`；`templates/` 会被覆盖，`images/` 是产物。

## 3. 本项目模板：`aircontrol-linux`

`.deck/custom/aircontrol-linux/`，从官方 `ubuntu` 模板派生，差异：

| 项 | 官方 `ubuntu` | `aircontrol-linux` |
|---|---|---|
| 依赖 | git/curl/wget/ssh/build-essential | 加 **tmux**（daemon 会话管理）+ **openjdk-17-jre-headless**（daemon 运行时） |
| 端口 | 无 | `DAEMON_PORT`（默认 18080）发布到宿主机 |
| 基础镜像 | docker.io | `docker.1ms.run`（本机代理劫持 docker.io 的 TLS） |
| apt 源 | archive.ubuntu.com | 阿里云（默认源在国内会卡死） |

## 4. 前置

```bash
podman machine start    # deck 依赖 podman；本机 podman machine 已存在
deck doctor             # 可选：系统体检
```

## 5. 启动

```bash
# deck start 是交互式的：选 1 (aircontrol-linux) → 选 1 (开发环境)
deck start
```

非交互（脚本/CI）用管道喂答案：

```bash
printf '1\n1\n' | deck start
```

> ⚠️ `deck start` 在 stdin 为 EOF 时**不会退出，会无限重问**。非交互调用必须喂够答案。

首次构建要 apt 安装 tmux + JRE，约 2–4 分钟。容器名形如
`aircontrol-linux-<yyyyMMdd>-<HHmm>-dev`，用 `deck ps` 查。

## 6. 跨平台验证（Phase 0 验收项）

```bash
# 1) 宿主机产出 daemon / client 发行版
./gradlew :daemon:installDist :client:installDist

# 2) 容器内起 daemon（项目根已挂到 /workspace）
podman exec -d <容器名> bash -lc \
  "cd /workspace && nohup ./daemon/build/install/daemon/bin/daemon \
     --ws-port 18080 --pin 1234 --session aircontrol-linux > /tmp/daemon.log 2>&1 &"

# 3) 宿主机跑冒烟Client客户端，走真实跨 OS 链路
./client/build/install/client/bin/client \
  --host 127.0.0.1 --port 18080 --pin 1234 --prompt 'echo cross-os-hello'
```

预期输出（实测）：

```text
[poc] connected: Ready
[poc] terminal after prompt:
root@aircontrol-linux-20260908-2318-dev:/workspace# echo cross-os-hello
cross-os-hello
root@aircontrol-linux-20260908-2318-dev:/workspace#
[poc] WARN screenshot unavailable (E_SCREENSHOT / timeout) — 无桌面环境属预期降级
```

无头容器没有桌面，截图按 [architecture.md](architecture.md) 第 3 节屏幕捕获矩阵
降级为 `E_SCREENSHOT`；终端链路不受影响。

## 7. 常用命令

```bash
deck ps                  # 本项目容器
deck shell <容器名>       # 进容器
deck stop <容器名>        # 停
deck rm <容器名>          # 删
deck images list         # 三层资源总览（配置 + 镜像 + 容器）
deck clean               # 交互式三层清理
```

## 8. 镜像清理与磁盘回收

> ⚠️ deck 的清理命令目前是**未实现的桩**：
> `deck images clean` 菜单能选，执行后是「清理功能暂未完整实现，删除 0 个资源」；
> `deck clean` 是「Clean 命令功能正在开发中」，只打印统计。
> 所以清理要用 podman，且**删完必须 fstrim**，否则宿主磁盘一点都不会释放。

```bash
# 1) 盘点（deck images list 只能看当前项目；跨项目用 podman 看）
podman ps -a --format "{{.Names}}|{{.Image}}|{{.Created}}"
podman images --format "{{.ID}}|{{.Repository}}:{{.Tag}}|{{.Size}}"

# 2) 删容器 → 删镜像 → 清孤儿卷
podman rm <容器名…>
podman rmi <镜像…>
podman image prune -f && podman volume prune -f

# 3) 关键：回收宿主磁盘
#    podman VM 的 raw 是稀疏文件，在 VM 里删数据不会让宿主文件自动缩小
podman machine ssh "sudo fstrim -av"
```

> buildah 遗留的 `*-working-container` 会占住镜像不放（`podman ps -a --external` 可见），
> `podman rmi -f` 强删即可。

实测（2026-09-09）：删掉 15 个 12–13 个月前的容器 + `dotnet90`/`deck-dev`/`ubuntu2204` 镜像 +
60 个缓存卷，`fstrim` 把 raw 从 12G 缩到 3.4G，宿主磁盘从 3.1Gi 释放到 11Gi。

## 9. Android 模拟器（Client客户端联调）

Client客户端联调用 AVD，不依赖真机。工具链在
`/opt/homebrew/share/android-commandlinetools`（`ANDROID_HOME`）。

```bash
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"

# 启动（无窗口，软件渲染）
emulator -avd aircontrol -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot
adb wait-for-device

# 装Client客户端并起 daemon（daemon 在宿主机，模拟器里用 10.0.2.2 连回来）
adb install -r app/androidApp/build/outputs/apk/debug/androidApp-debug.apk
./daemon/build/install/daemon/bin/daemon --ws-port 8080 --pin 1234 --session aircontrol-emu
```

**模拟器里 `10.0.2.2` 是宿主机的回环地址**，`127.0.0.1` 指向模拟器自己。

装机踩的坑（sdkmanager 走代理会截断，只能手动来）：

| 现象 | 处置 |
|---|---|
| `sdkmanager` 报 `Error reading Zip content from a SeekableByteChannel` | 代理截断大包。从 `dl.google.com/android/repository/repository2-3.xml`（emulator）和 `sys-img/android/sys-img2-3.xml`（系统镜像）里取直链，用 `curl -C -` 断点续传重试 |
| `avdmanager` 报 `"emulator" package must be installed` / 找不到 devices.xml | 手动解压的包没有 SDK 元数据。直接手写 `~/.android/avd/aircontrol.ini` + `aircontrol.avd/config.ini`（关键项 `image.sysdir.1`、`abi.type`、`hw.gpu.mode`） |
| 启动 FATAL：`Not enough space to create userdata partition` | 模拟器默认要 6GB 数据分区。先清出 ≥8GB（`podman machine ssh "sudo fstrim -av"` 最有效） |
| 应用连不上、报 `CLEARTEXT communication not permitted` | Android 9+ 默认禁明文。加 `network_security_config.xml` 放行（Phase 1 换 wss 后收紧） |

## 10. 踩坑记录

| 现象 | 原因 | 处置 |
|---|---|---|
| `deck templates update` 报 `Permission denied (publickey)` | 默认仓库地址是 `git@gitee.com:`，本机 gitee key 只挂在 `~/.ssh/config` 的 `gitee-zhaoquan` 别名上 | `.deck/config.json` 改 HTTPS |
| 构建卡在 `apt-get update` 不动 | 默认 `archive.ubuntu.com` 国内不可达 | Dockerfile 里 sed 换阿里云源 |
| 拉基础镜像报证书错误（`*.nhmfc.gov.ph`） | 本机代理劫持 docker.io 的 TLS | `.env` 的 `DOCKER_REGISTRY` 指向镜像站 |
| 改了 `custom/` 但构建没生效 | `deck start` 复用 `.deck/images/<name>` 里的副本 | 删掉该 images 目录再 `deck start` |
| 非交互调用 `deck start` 卡死 | EOF 时无限重问 | `printf '1\n1\n' \| deck start` |
| 删了镜像但磁盘没变化 | podman VM 的 raw 是稀疏文件，不会自动缩 | `podman machine ssh "sudo fstrim -av"` |
| `podman rmi` 报 image in use 但 `podman ps -a` 是空的 | buildah 遗留的 `*-working-container` | `podman ps -a --external` 找出来，`podman rmi -f` |
