# 部署与调试手册

> 本文是 AirControl 项目的**共享部署参考**，汇总编译、运行、调试所需的所有信息。
> 其他文档涉及构建/运行时只需引用本文，不再重复写具体命令。

## 1. 前置要求

| 依赖 | 版本 | 用途 | 获取方式 |
|---|---|---|---|
| **JDK** | 17 | daemon / client / term 模块 | `brew install openjdk@17`（macOS） |
| **tmux** | 任意 | daemon 会话管理（重连重绘） | `brew install tmux`（macOS）/ `apt install tmux`（Linux） |
| **Node.js** | ≥18 | PTY 验证工具（`xterm-render.mjs`） | `brew install node`（macOS） |
| **Android SDK** | platform-tools + build-tools 34.0.0 | Client客户端 APK 构建 | `brew install --cask android-commandlinetools` + sdkmanager |
| **deck**（可选） | 最新 | 容器化 Linux Server服务端 | 见 [dev-environment.md](dev-environment.md) |
| **podman**（可选） | 最新 | deck 底层容器运行时 | `brew install podman` + `podman machine init && podman machine start` |

### 1.1 环境变量

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
```

> Android SDK 路径以 brew cask 安装为准，`local.properties` 的 `sdk.dir` 同理。

## 2. 编译

项目根目录：**仓库根**（即 `main` 所在的工作区；按阶段开发时可能是某个 worktree，命令不变）

### 2.1 后端模块（daemon / client / term）

```bash
cd aircontrol-phase0

# 编译全部模块
./gradlew build

# 生成可分发包（daemon + client + term）
./gradlew installDist
```

产物位置：

| 模块 | 产物 |
|---|---|
| daemon | `daemon/build/install/daemon/bin/daemon` |
| client | `client/build/install/client/bin/client` |
| term | `term/build/install/term/`（库，无独立可执行文件） |

### 2.2 Android Client客户端 App

```bash
cd aircontrol-phase0/app

# 编译 APK（debug）
./gradlew :androidApp:assembleDebug
```

产物位置：`app/androidApp/build/outputs/apk/debug/androidApp-debug.apk`（约 5.8M）

> `app/` 是独立 Gradle 构建（Kotlin 2.1.21），与根构建（Kotlin 2.0.21）隔离。
> 不要在 `app/` 外面跑 `./gradlew :androidApp:*`，会找不到模块。

### 2.3 运行测试

```bash
# 后端模块全部测试
cd aircontrol-phase0
./gradlew clean test

# Android 编译检查（不装机）
cd aircontrol-phase0/app
./gradlew :shared:compileDebugKotlinAndroid
```

## 3. 运行（本地）

### 3.1 Daemon（Server服务端）

```bash
# 基本启动
./daemon/build/install/daemon/bin/daemon \
  --ws-port 8080 \
  --pin 1234 \
  --session aircontrol

# 可选：指定接入层（默认 auto）
./daemon/build/install/daemon/bin/daemon \
  --ws-port 8080 \
  --pin 1234 \
  --session mywork \
  --integration claude-hooks
```

**启动参数**：

| 参数 | 默认值 | 说明 |
|---|---|---|
| `--ws-port` | 8080 | WebSocket Server服务端口 |
| `--pin` | （必填） | 配对 PIN 码 |
| `--session` | `aircontrol` | tmux 会话名 |
| `--integration` | `auto` | 接入层：`auto` / `claude-hooks` / `pty` |

启动后会打印：

1. 接入层选择（`claude-hooks` / `pty` / 等）
2. 配对二维码（手机扫码即连）
3. 连接串（可粘贴到 App）

### 3.1.1 桌面Server服务端窗口（窗口）

Server服务端现在有个**桌面Server服务端窗口**：装好的 `.app` 双击就是它；从终端也能开：

```bash
./daemon/build/install/daemon/bin/daemon admin --home ~/.aircontrol --ws-port 8080
```

**启动时它会先看服务在没在跑**（两段判据：记录里的进程还活着吗 + 那个端口真的在应答吗）：

| 情况 | 它做什么 |
|---|---|
| 已经在跑 | **只开窗口**接上去 —— **绝不会起第二个**（两个Server服务端抢同一份状态目录会把配对/会话弄乱） |
| 没在跑 | 起一个**独立**的服务进程 → 等它真的应答 → 再开窗口 |

窗口里有：服务状态（进程号 / 端口 / 版本 / 运行了多久）、连接码与可用地址、屏幕控制与文字输入的
**权限状态**（缺哪个、去哪一页开）、日志尾巴，以及「启动服务 / 停止服务 / 重启Server服务端 / 打开实例目录」。

**关掉窗口不等于停服务** —— 点关闭时会问一句：「一起退出服务进程」还是「只关这个窗口」，可以记住
（下次不再问）；走 `Cmd+Q`／菜单退出时**不会**弹这一句，会按记住的选择办 —— 没记住过就**什么都不做**
（安全默认：绝不顺手把服务停掉）。

命令行里看状态（脚本里也能用）：

```bash
# 停掉这个 home 里的那个Server服务端（先 SIGTERM，10 秒不退才强杀；退出码 0=停成功 / 1=本来就没在跑）
daemon stop --home ~/.aircontrol

# 调试/测试模式：父进程一退出，它自己就退（**不留进程**）；也可给 --ttl <秒> 到点自退
daemon --home /tmp/scratch --ws-port 18099 --dev --ttl 600

daemon status --home ~/.aircontrol
#   running pid=12345 port=8080 version=0.1.68   → 退出码 0
#   not running                                  → 退出码 1
#   拒绝起第二个（这个实例目录已有活实例）        → 退出码 3
```

实例目录（默认 `~/.aircontrol`）里几个能直接看的文件：

| 文件 | 是什么 |
|---|---|
| `service.pid` | 服务自述：进程号 / 端口 / 启动时刻 / 版本（一行制表符分隔） |
| `connect.txt` | 连接卡（连接码 + 可用地址）—— Server服务端窗口读的就是它 |
| `input.txt` | 输入能力位与缺失的权限、以及该去哪一页开 |

#### 为什么换了新版本就要重新授权一次？怎么让那份列表别越积越长

```
「系统设置 → 隐私与安全性」里那份列表是**按"应用身份"记账**的 ✓ ——
而我们的 `.app` 是 **ad-hoc 签名、没有团队标识**（`codesign -dv` 显示
`Signature=adhoc`、`TeamIdentifier=not set`）⇒ 对 macOS 来说
**每一代构建都是"另一个应用"** ✗。

后果（实测 2026-09-29）：装过几版之后，那份列表里会留下**好几行长得一模一样的
「AirControl」** ✗ —— 看起来就像"装了很多版本"，其实 `/Applications` 里
**始终只有一份** ✓（实测：0.1.83 装完 1 份/版本 1.83 ⇒ 用 0.2.0 覆盖装
⇒ **仍然 1 份**/版本 2.0 ✓，也没有残留的旧目录 ✓）。

怎么办（两个动作）：
  1. 升级后**给新版授权一次** ✓ —— 这一步免不了（除非买开发者签名 ✓）
  2. 顺手把**旧的那几行删掉** ✓：在列表里选中那行 ⇒ 点 `−` ⇒
     这样它不会一代一代越积越长 ✓
```

⚠️ **macOS 的权限是按"哪个程序"授权的**：换了新版本的 `.app` 要**重新授权一次**（屏幕录制、辅助功能）。
授权后**必须重启Server服务端才生效** —— 这件事由服务自己盯着，权限一给齐就自动重启一次。

### 3.2 Client（冒烟测试）

```bash
./client/build/install/client/bin/client \
  --host 127.0.0.1 \
  --port 8080 \
  --pin 1234 \
  --prompt 'echo hello-from-client'
```

预期输出：

```text
[poc] connected: Ready
[poc] terminal after prompt:
root@aircontrol:/workspace# echo hello-from-client
hello-from-client
root@aircontrol:/workspace#
```

### 3.3 Android App 安装

```bash
# 安装到模拟器或真机
adb install -r app/androidApp/build/outputs/apk/debug/androidApp-debug.apk

# 启动 App → 填 主机/端口/PIN → 连接
```

**模拟器网络**：`10.0.2.2` 是宿主机的回环地址，`127.0.0.1` 指向模拟器自己。
**真机/局域网**：填 daemon 所在机器的 Tailscale IP 或局域网 IP。

### 3.4 Claude Code 钩子桥（L2 接入）

```bash
# 1) 装钩子脚本
chmod +x daemon/hooks/aircontrol-hook.sh

# 2) 在目标项目配置 Claude Code hooks
mkdir -p .claude
cat >> .claude/settings.json <<'JSON'
{
  "hooks": {
    "PreToolUse": [
      {
        "matcher": "Bash",
        "hooks": [
          { "type": "command", "command": "/绝对路径/daemon/hooks/aircontrol-hook.sh" }
        ]
      }
    ]
  }
}
JSON

# 3) 起 daemon + 跑 Claude Code
# 终端 1：daemon
./daemon/build/install/daemon/bin/daemon --ws-port 8080 --pin 1234 --session mywork

# 终端 2：tmux 里跑 Claude Code
tmux attach -t mywork
claude

# 手机：App 连上 8080 → 审批卡片弹出
```

验证钩子端点：

```bash
curl -s -X POST -H 'Content-Type: application/json' \
  -d '{"hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"echo hi"}}' \
  http://127.0.0.1:8080/hook/permission
# 期望：{}
```

## 4. 运行（容器化）

使用 deck 启动 Linux Server服务端容器，验证跨 OS 链路。

### 4.1 启动容器

```bash
# 交互式：选 1 (aircontrol-linux) → 选 1 (开发环境)
deck start

# 非交互（脚本/CI）
printf '1\n1\n' | deck start
```

### 4.2 容器内运行 daemon

```bash
# 查看容器名
deck ps

# 容器内起 daemon（项目根已挂到 /workspace）
podman exec -d <容器名> bash -lc \
  "cd /workspace && nohup ./daemon/build/install/daemon/bin/daemon \
     --ws-port 18080 --pin 1234 --session aircontrol-linux > /tmp/daemon.log 2>&1 &"
```

### 4.3 宿主机跑冒烟Client客户端

```bash
./client/build/install/client/bin/client \
  --host 127.0.0.1 --port 18080 --pin 1234 --prompt 'echo cross-os-hello'
```

预期输出：

```text
[poc] connected: Ready
[poc] terminal after prompt:
root@aircontrol-linux-20260908-2318-dev:/workspace# echo cross-os-hello
cross-os-hello
[poc] WARN screenshot unavailable (E_SCREENSHOT / timeout) — 无桌面环境属预期降级
```

### 4.4 常用 deck 命令

```bash
deck ps                  # 本项目容器
deck shell <容器名>       # 进容器
deck stop <容器名>        # 停
deck rm <容器名>          # 删
deck images list         # 三层资源总览
deck clean               # 交互式三层清理
```

### 4.5 磁盘回收（podman VM）

podman VM 的 raw 是稀疏文件，删完必须 fstrim：

```bash
podman machine ssh "sudo fstrim -av"
```

## 5. Android 模拟器

### 5.1 启动

```bash
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"

# 启动（无窗口，软件渲染）
emulator -avd aircontrol -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -no-snapshot
adb wait-for-device
```

### 5.2 联调

```bash
# 装 App
adb install -r app/androidApp/build/outputs/apk/debug/androidApp-debug.apk

# 宿主机起 daemon
./daemon/build/install/daemon/bin/daemon --ws-port 8080 --pin 1234 --session aircontrol-emu

# App 内填 10.0.2.2:8080 + PIN 1234 → 连接
```

### 5.3 踩坑

| 现象 | 处置 |
|---|---|
| `sdkmanager` 报 Zip 错误 | 代理截断。从 `dl.google.com/android/repository/repository2-3.xml` 取直链断点续传 |
| `avdmanager` 报找不到包 | 手写 `~/.android/avd/aircontrol.ini` + `config.ini` |
| `Not enough space to create userdata` | 先清 ≥8GB 磁盘，`podman machine ssh "sudo fstrim -av"` 最有效 |
| `CLEARTEXT communication not permitted` | 加 `network_security_config.xml` 放行（Phase 1 换 wss 后收紧） |

## 6. PTY 验证工具

用于验证终端管道（daemon 只搬运字节，手机侧终端模拟器执行成字符网格）。

### 6.1 ptyCapture

抓取 TUI 程序的 PTY 字节流：

```bash
# 抓取 vim 的字节流
./gradlew :daemon:ptyCapture -Pcmd=vim -Pout=/tmp/vim.bin

# 可选：指定终端尺寸
./gradlew :daemon:ptyCapture -Pcmd=htop -Pout=/tmp/htop.bin -Pcols=120 -Prows=40
```

### 6.2 xterm-render.mjs

把字节流用终端模拟器渲染成字符网格（证明「字节 + 模拟器 = 屏幕」）：

```bash
# 安装依赖（首次）
cd daemon/tools && npm install

# 渲染
node xterm-render.mjs /tmp/vim.bin 80 24
```

### 6.3 预期结果

```text
vim：2713 字节 → 完整还原                 top：2036 字节 → 完整还原
~                                        Processes: 464 total, 4 running …
~        VIM - Vi IMproved                Load Avg: 3.67, 4.32, 4.28  CPU: 9.70% user
~         version 9.1.1752                PhysMem: 7459M used …
~   type  :q<Enter>     to exit           PID    COMMAND    %CPU TIME     #TH
```

## 7. 联调矩阵

| Client客户端 | Server服务端 | 命令回显 | 截图 | 说明 |
|---|---|---|---|---|
| Client（JVM，macOS） | macOS daemon | ✅ | ✅ | 本机验证 |
| Client（JVM，macOS） | Linux 容器 daemon | ✅ | ⚠️ 降级 | 跨 OS 验证 |
| App（emulator-5554） | macOS daemon | ✅ | ✅ | 模拟器 → 宿主机 |
| App（emulator-5554） | Linux 容器 daemon | ✅ | ⚠️ 降级 | 模拟器 → 容器 |
| App（真机） | daemon（Tailscale） | ✅ | ✅ | 局域网/VPN |

> Linux 无桌面环境时截图按约定降级为 `E_SCREENSHOT`，终端链路不受影响。

## 8. 常见问题

### 8.1 构建

| 问题 | 原因 | 解决 |
|---|---|---|
| Gradle 下载卡住 | 本机代理劫持 TLS | `settings.gradle.kts` 已配阿里云镜像；检查 `gradle.properties` 的 proxy 配置 |
| `app/` 模块找不到 | 在根目录跑了 `:androidApp:*` | `cd app && ./gradlew :androidApp:assembleDebug` |
| Kuikly 插件找不到 | 不在 plugin portal | `app/settings.gradle.kts` 走腾讯镜像 `mirrors.tencent.com` |

### 8.2 运行

| 问题 | 原因 | 解决 |
|---|---|---|
| daemon 报 `tmux: command not found` | 未安装 tmux | `brew install tmux`（macOS）/ `apt install tmux`（Linux） |
| App 连不上 daemon | 模拟器 `127.0.0.1` 指向自己 | 改填 `10.0.2.2` |
| App 报 `CLEARTEXT not permitted` | Android 9+ 禁明文 | 加 `network_security_config.xml`（Phase 1 换 wss 后收紧） |
| 截图超时 `E_SCREENSHOT` | 无桌面环境 / AWT Robot 阻塞 | 无桌面属预期降级；有桌面时检查 `java.awt.headless=false` |
| `/term` 连接后无响应 | pin 不匹配或端口错误 | 检查 daemon 日志，确认 `--pin` 和 `--ws-port` |

### 8.3 deck / podman

| 问题 | 原因 | 解决 |
|---|---|---|
| `deck templates update` 报 `Permission denied` | 默认仓库用 SSH | `.deck/config.json` 改 HTTPS |
| 构建卡在 `apt-get update` | 默认源国内不可达 | Dockerfile 里 sed 换阿里云源 |
| 拉镜像报证书错误 | 本机代理劫持 docker.io TLS | `.env` 的 `DOCKER_REGISTRY` 指向镜像站 |
| 改了 `custom/` 但构建没生效 | `deck start` 复用 images 副本 | 删掉该 images 目录再 `deck start` |
| 非交互 `deck start` 卡死 | EOF 时无限重问 | `printf '1\n1\n' \| deck start` |
| 删了镜像但磁盘没变 | podman VM raw 稀疏文件 | `podman machine ssh "sudo fstrim -av"` |
| `podman rmi` 报 image in use | buildah 遗留 working-container | `podman ps -a --external` 找出来，`podman rmi -f` |

## 9. 一键安装（规划）

architecture.md ADR-5 定义了分发方案（尚未实现）：

```text
安装：`curl -fsSL https://gitee.com/zhaoquan/aircontrol/raw/main/install.sh | bash`

> ⚠️ 原写 `aircontrol.dev`——**那个域名不存在**。暂时没有网站，
> 对外一律用公开仓地址（Gitee 国内直连 / GitHub 镜像）。
脚本职责：
  1. 环境自检（无 JRE 则自动下载/内置）
  2. 静默检测并配置 ZeroTier/Tailscale，加入虚拟局域网
  3. 取虚拟 IP + PIN 码 + 公钥指纹，拼装 URI：
     aircontrol://connect?ip=100.x.x.x&pin=1234&fp=8A3F
  4. 终端输出字符画二维码
Client客户端：首页只有"扫码连接设备"，扫码后后台静默握手
```

Phase 1 将安装脚本从 Phase 4 前移（roadmap-review.md §5）。

## 10. 相关文档

| 文档 | 内容 |
|---|---|
| [../CONTRIBUTING.md](../CONTRIBUTING.md) | **新人入口**：环境 → 编译 → 连手机 → 贡献约定 |
| [device-debugging.md](device-debugging.md) | **真机（无数据线）**：Tailscale/局域网、装 APK、adb 无线调试、SSH |
| [dev-environment.md](dev-environment.md) | deck 容器化开发环境详解 |
| [remote-desktop-design.md](remote-desktop-design.md) | 像素通道（`/screen`）落地与验证 |
| [architecture.md](architecture.md) | ADR-5 部署设计、屏幕捕获矩阵 |
| [phase0-acceptance.md](phase0-acceptance.md) | 验收报告、链路矩阵、复现步骤 |
| [terminal-pipe-design.md](terminal-pipe-design.md) | PTY 管道设计、验证步骤 |
| [app-client.md](app-client.md) | Android Client客户端构建与环境前置 |
| [pairing.md](pairing.md) | 配对连接串格式、二维码生成 |
| [daemon/hooks/README.md](../daemon/hooks/README.md) | 钩子桥安装与使用 |

---

## 8. Windows 上怎么装、怎么起（实测版 ✓ 2026-09-25）

> 这一节是**在真 Windows 10 机器上一条条试出来的** ✓ ——
> 包括踩过的三个坑 ✓（bat 编码 ✗、防火墙阻止规则 ✗、画面采集没实现 ✗）。

### 8.1 装

1. 下 `aircontrol-daemon-windows-x64-<版本>.zip`（release 附件里 ✓），解压到任意目录；
2. 机器上要有 **Java 17+**（`java -version` 能跑 ✓）；
3. 启动脚本里把 `JAVA_HOME` 指到你的 JDK（脚本第二行 ✓）。

### 8.2 起

**双击 `Start-AirControl.bat`** ✓：

* 第一次运行会自己把 zip 解压到 `ac\`；
* 它开一个黑窗口，**这个窗口要一直开着**（关掉 = 停止Server服务端 ✓）；
* 退出原因会写进桌面的 **`ac-run.log`** ✓（出问题先看它 ✓）。

> ⚠️ **`.bat` 的编码有讲究** ✗✓：必须是 **ASCII 或 GBK + CRLF** ✓。
> 带中文注释的 **UTF-8** bat 会让 cmd 解析崩掉 ✓ ——
> 症状是"**双击没反应**"或满屏乱码 ✓（实测踩过三次 ✗）。
> 这也是为什么Server服务端本身在**有真终端**时会显式按**控制台代码页**设输出 ✓
>（JDK 18+ 默认 stdout 是 UTF-8 ✗，控制台却是 GBK ✓ → 不设就必然乱码 ✓）。

### 8.3 ⚠️ 第一次运行一定要点「允许访问」（防火墙）

**这是最容易卡住的一步** ✗✓：第一次跑 Windows 会弹防火墙询问 ✓。

* 点「**允许访问**」→ 正常 ✓；
* 点「**取消**」→ Windows 会**记住一条阻止规则** ✗，
  而且 **Block 规则优先于 Allow** ✓ → 之后无论怎么加放行规则，手机都**连不上** ✓
  （实测表现：Server服务端明明在 `0.0.0.0:18080` 上 LISTENING ✓，外面却**超时** ✓）。

补救（**管理员** PowerShell）：

```powershell
# 1) 先看有没有挡着的阻止规则（名字里带 java / OpenJDK / aircontrol 的）
Get-NetFirewallRule -Direction Inbound -Action Block -Enabled True |
  Where-Object { $_.DisplayName -match 'java|OpenJDK|aircontrol' } |
  Select-Object DisplayName, Profile

# 2) 停用它们
Get-NetFirewallRule -Direction Inbound -Action Block -Enabled True |
  Where-Object { $_.DisplayName -match 'java|OpenJDK|aircontrol' } |
  Disable-NetFirewallRule

# 3) 再补一条按端口的放行
New-NetFirewallRule -DisplayName "AirControl 18080" -Direction Inbound `
  -Protocol TCP -LocalPort 18080 -Action Allow -Profile Any
```

### 8.4 怎么被连上

* Server服务端默认听 `0.0.0.0:18080`（`--ws-port` 可改 ✓）；
* 连接串：`aircontrol://connect?host=<IP>&port=18080#pin=<连接码>` ✓；
* 连接码：终端/窗口里会显示 ✓；想固定就用 `--pin 1808` 启动 ✓；
* **想让画面能用，Server服务端必须跑在"有桌面的会话"里** ✓ —— 也就是**双击**起 ✓，
  或计划任务勾了「只在用户登录时运行」✓；跑在服务会话（session 0）里抓出来是**整幅同色** ✓。

### 8.5 限制（如实说 ✓）

| 事项 | 现状 |
| --- | --- |
| **tmux** | **没有原生版** ✗ → 会话管理（新建/切换/重开、打开智能体）会明确报 **E004** ✓；想用就在 **WSL** 里跑Server服务端 ✓ |
| **画面采集** | 走 **GDI**（`BitBlt`/`StretchBlt` ✓，2026-09-25 实现 ✓）。**只在有桌面会话时有像素** ✓；服务会话里会**如实**报"采集不可用 + 原因" ✓（不撒谎 ✓） |
| **画面帧率** | 实测约 **1.5 fps** ✗（目标 5 ✓）—— 已知，`/screen` 日志里有帧统计可对照 ✓ |
| **输入注入** | 可用 ✓（`/screen 输入注入：click=true text=true` ✓）；实测注入 10 个字符被Server服务端确认 ✓ |
| **终端** | 可用 ✓（降级为**单 shell** ✓，因为没有 tmux ✓）；提示符就是那台机器的 PowerShell ✓ |

---

## 9. Windows：启动方式与实测踩过的坑（2026-09-26 补）

> 这一节**全部来自真机实测** ✓ —— 每条都是"现象 → 根因 → 做法"三件套 ✓，不是推测 ✓。

### 9.1 用计划任务常驻（推荐做法）

```bat
schtasks /create /tn aircontrol /tr "cmd /c C:\path\Start-AirControl.bat" /sc once /st 23:59 /it /rl LIMITED /f
schtasks /run /tn aircontrol
```

⚠️ **`/rl LIMITED` 不能省** ✓ —— 原因见 9.2 的 ② ✓。

### 9.2 四个坑（都真机踩过 ✓）

**① 计划任务的最小 PATH 里没有 `powershell` / `java`** ✗

* 现象：任务返回 `-2147024894`（= **0x80070002 系统找不到指定的文件** ✓），
  看起来"跑了"，但脚本**什么也没做** ✓。
* 做法：**一律写全路径** ✓，例如
  `C:\Windows\System32\WindowsPowerShell\v1.0\powershell.exe` ✓；
  Server服务端同理要让 `JAVA_HOME` 在任务里可见 ✓（本项目自己踩过一次 ✓）。

**② 计划任务会继承启动者的"高完整性"** ✗ —— **但这条不是本机"点了没反应"的原因**（见下面的更正 ✓）

* 现象：日志里注入**计数在涨** ✓（如 `打字 10 个字符：ACPROBE123` ✓），
  但**目标窗口一个字都没收到** ✓；桌面上还会冒出系统弹窗「**没法访问 / 需要允许它访问**」✓。
* 根因（**这一条本身是真的** ✓）：Windows 规定**高完整性进程不能用 `SendInput` 往中等完整性的窗口注入** ✓
  —— 记事本、资源管理器、桌面**都是中等** ✓；被拦时 `SendInput` **照样返回满额** ✓，只有系统弹窗会说 ✓。
* 做法：建任务时加 **`/rl LIMITED`** ✓ → Server服务端以**中等完整性**运行 ✓（推荐照做 ✓）。
* 怎么验证自己这次是不是中等 ✓：用**同样参数**跑一句 `whoami /groups` ✓，
  应看到 **`Mandatory Label\Medium Mandatory Level`** ✓
  （若看到 `High Mandatory Level` ✗ 就说明任务没加 `/rl LIMITED` ✓）。

> ### ⚠️ 更正（2026-09-26 深夜，隔离实验之后 ✓）
>
> 上面那条**被当成了"注入无效"的原因** ✗ —— 后来证明**不是** ✓。
> 真因有两条，都在Server服务端自己的代码里：**① JNA 没把 `INPUT` 结构写进原生内存** ✗✓
> （送到 `SendInput` 的 40 字节全是 0 ✓）、**② 合成点击进不了"非前台"窗口** ✗✓
> （Windows 的反点击劫持设计 ✓，要先显式激活 ✓）—— 详见
> [roadmap.md](roadmap.md) #419 / #420 与 [windows-input-injection.md](windows-input-injection.md) §6 ✓。
>
> **怎么区分这两类** ✓（这一条比结论本身更有用 ✓）：拿一个**自己会报告**的目标去点 ✓ ——
> 若目标**日志里什么都没有** ✓，问题在**注入侧**（我们的字节 / 激活 ✓）；
> 若目标**收到了但内容不对** ✗，问题在**坐标 / 编码** ✓。
> UIPI 那条只有在"目标窗口完整性**更高**"时才成立 ✓，而它的标志是**系统弹窗** ✓，
> 不是"静默" ✓ —— 别再把两者混为一谈 ✗✓。


**③ 中文 Windows 上 `AppActivate("notepad")` 匹配不上** ✗

* 现象：`WScript.Shell.AppActivate('notepad')` 恒为 **False** ✓，哪怕记事本进程明明在 ✓。
* 根因：记事本窗口标题是「**无标题 - 记事本**」✓，而 `AppActivate` 按**标题/进程名**匹配 ✓。
* 做法：**用 PID** ✓

```powershell
$p = Get-Process notepad | Where-Object { $_.MainWindowTitle -ne '' } | Select-Object -First 1
$sh = New-Object -ComObject WScript.Shell
[void]$sh.AppActivate($p.Id)      # ← 这样才 True
```

**④ "安全桌面"上的系统提示框，程序点不动** ✗

* 现象：用注入点击**正中**那个提示框的按钮 ✓（Server服务端日志能看到点击坐标 ✓），
  但它**毫无反应** ✓。
* 根因：这类提示属于**安全桌面** ✓，**只接受真人的物理输入** ✓
  （这也正是它能保护你的原因 ✓）。
* 做法：**只能由人在机器前点掉** ✓ —— 这是系统设计 ✓，不是缺陷 ✓；
  写自动化时**不要把它当成"注入失败"来排查** ✓（会白花很多时间 ✓，本项目就花过 ✓）。

---

## Linux 上跑Server服务端（2026-09-26 实测 ✓）

**可行性** ✓：Server服务端是 JVM 的 ✓ → 同一个 `daemon/build/install/daemon/` 目录**原样拷到 Linux 就能跑** ✓
（实测目标机：OpenCloudOS 9.6 / kernel 6.6 / x86_64 ✓）。

```bash
# 1) 本机打包（macOS/Linux 都能打 ✓）
./gradlew :daemon:installDist
tar czf /tmp/acd-linux.tgz -C daemon/build/install daemon

# 2) 传过去、解开
scp /tmp/acd-linux.tgz <主机>:/tmp/
ssh <主机> 'mkdir -p ~/aclinux && tar xzf /tmp/acd-linux.tgz -C ~/aclinux && chmod +x ~/aclinux/daemon/bin/*'

# 3) 跑（用**独立**的 --home ✓，别踩已有的状态目录）
cd ~/aclinux && ./daemon/bin/daemon --ws-port 18080 --home ~/aclinux/home --pin 1808
```

### ⚠️ 三个实测过的坑

**① `tmux` 没装 → 会话管理不可用**（终端本身还能用 ✓）
Server服务端启动时会**自己说** ✓，并给出对应发行版的安装命令（`dnf install tmux` ✓）。

**② 服务器没有图形界面 → 注入不可用** ✓（这是**如实报**的 ✓，不是 bug ✓）
```
输入注入：click=false text=false（这台机器没有图形界面（服务器）—— Linux 的注入需要 X11 桌面 ✓
          （判据：isHeadless()=true ✓、DISPLAY=[空] ✓））
```
想在没有物理桌面的机器上用，就起一个虚拟显示 ✓：
```bash
dnf install -y xorg-x11-server-Xvfb        # 或 apt install xvfb
Xvfb :99 -screen 0 1470x956x24 &
DISPLAY=:99 ./daemon/bin/daemon --ws-port 18080 --home ~/aclinux/home --pin 1808
```

**③ ⭐ 装的是 `headless` 版 JDK → 明明有 `DISPLAY` 也强制 headless** ✗✓（最难查的一个 ✓）
```
实测：DISPLAY=:99 设了 ✓、Xvfb 也在跑 ✓，可 isHeadless() 仍是 true ✗
铁证：装的包是 java-17-konajdk-headless ✗ → 【缺 libawt_xawt.so】✗
修法：dnf install java-17-openjdk（或 apt install openjdk-17-jre）→ 立刻可用 ✓✓
     修完实测：click=true text=true ✓、注入自检「光标 (735,478) → 期望 (740,478) → 实测 (740,478) → 真能注入 ✓」
```
Server服务端现在会**自己查**这件事 ✓：`isHeadless()` 为真时会去看 `java.home/lib/libawt_xawt.so` 在不在 ✓，
不在就**直接把上面这条建议写进提示里** ✓（查不出来时**不乱说** ✓ —— 不把"不确定"说成"缺库" ✗）。

### 能力对照（同一台机器实测 ✓）

| 能力 | 无图形 | Xvfb + 完整 JDK |
|---|---|---|
| 终端 | ✅ 可用 ✓ | ✅ 可用 ✓ |
| 画面 | ⚠️ 如实说不可用 ✓ | ✅ 可用（**降级 AWT Robot** ✓ —— Linux 原生采集还没实现 ✗） |
| 点击 / 打字 | ⚠️ 如实说不可用 ✓ | ✅ **真能注入 ✓**（ASCII ✓；中文暂不支持 ✗，能力位里写明 ✓） |

---

## macOS 权限：它是**应用级**的（按 bundle id ✓，2026-09-26 查证 ✓）

**一句话** ✓：TCC（macOS 的权限库）**按"应用身份"记账** ✓ —— 一个应用授权了，它的进程就都有权限 ✓✓。
**判据（我们自己的实测 ✓）**：
- 系统日志原话 ✓ `Failed to match existing code requirement` ✓（见 [roadmap.md](roadmap.md) 第 284 条 ✓）
  —— 它说的是"**匹配不上那条代码要求**"✗ ⇒ 记账单位是**代码身份** ✓；
- `tccutil reset ScreenCapture <bundle-id>` 是**按 bundle id 整包重置**的 ✓
  ⇒ 记账单位就是 **bundle id** ✓。

### 那为什么会出现"设置里那条是关的、程序却能用"✗

因为**裸可执行文件没有稳定的应用身份** ✗✓：
* 从 `.app` 里启动 ✓ → 记账在**那个 `.app`**（`com.aircontrol.server.mac.zhaoyu` ✓）上 ✓
* 从一个**裸 `java`** 启动 ✗ → 系统只能按"**谁启动的**"归因 ✓（终端 / VS Code / sshd ✓…）
  → 于是你在设置里看 **AirControl** 那条是关的 ✓，而它的进程**其实采得到画面** ✓（因为授权算在
  **启动它的那个 App** 头上 ✓）—— 两件事**同时为真** ✓，看着自相矛盾 ✓。

**照做就行** ✓：
1. **正式用法一律装 `.app`** ✓（`build/release/AirControl.app` ✓，bundle id `com.aircontrol.server.mac.zhaoyu` ✓）——
   这样授权就是**应用级**的 ✓，授权一次到处生效 ✓。
   ⚠️ **这个 id 是 2026-09-29 才定下来的** ✓（在那之前 jpackage 拿 `--main-class` 的**包名**
   `dev.aircontrol.daemon` 当了 bundle id ✗ —— 那是我们的 Kotlin 包名，不是注册过的应用身份 ✗）。
   ⇒ **换 id ＝ 系统眼里另一个应用** ✓ ⇒ 升级到这一版的机器，**录屏与辅助功能要重新授权一次** ✓
   （一次性代价 ✓；之后只要证书与 id 不变就稳定 ✓）。id 在两处，有守卫钉着：
   `scripts/check-bundle-id-parity.sh` ✓。
2. **开发/调试**用裸 `java` 跑时要有自知之明 ✓：界面必须说清"我现在不是从 `.app` 起的" ✓，
   而不是让用户去设置里对不上 ✗。
3. **两条权限各管一件事** ✓，别混：
   * **「录屏与系统录音」** → 「看画面」要用 ✓（名字以系统设置里那条为准 ✓）
   * **「辅助功能」** → 「点哪点哪」「打得出字」要用 ✓
4. 授权变化**要重启Server服务端**才生效 ✓（Server服务端里那个「重新检测」会当场重跑一次自检 ✓）。

### ⚠️ `approve` 文件**必须在"请求正挂着"的时候写**（2026-09-26 实测 ✓）

Server服务端无终端启动时会弹确认框 ✓；它自己给的提示是「无终端就 `echo y > <实例目录>/approve`」✓。
**但有个顺序要求** ✓：`PairingGate.decide()` 在**没有 pending 请求**时会**直接丢弃**这个决策 ✓
（`val p = pending ?: return false` ✓）—— 所以：

* **提前**写 `approve` ✗ → 被轮询线程读掉、**什么也没发生** ✓（实测：连了两次都进不来 ✗）
* **先发起连接**（请求挂起 ✓）→ **再**写 `approve` ✓ → 立刻放行 ✓✓（实测 ✓）

另外：**永久码不需要这一步** ✓（按用户策略直接放行 ✓）；只有**一次性码**才要 ✓。

### 安装版与开发版**可以同时在一台机器上** ✓✓（2026-09-27 实测 ✓）

**结论：可以** ✓ —— **前提是换掉两样东西**：`--home` 和 `--ws-port`。

```bash
# 已装的正式版（它自己那份状态 + 默认端口）
aircontrol-daemon

# 开发版：换一个状态目录、换一个端口
daemon/build/install/daemon/bin/daemon --ws-port 18099 --home /tmp/mac-ac-home3
```

**实测判据**（`ps -eo pid,etime,command` ✓，两个都在）：
```
14218  00:40  …install/daemon/bin/...  ← --ws-port 18099 --home /tmp/mac-ac-home3
14269  00:20  …install/daemon/bin/...  ← --ws-port 18088 --home /tmp/mac-ac-home4
⇒ 同时活着 ✓，各写各的 service.log ✓，谁也不报"已经有在跑的" ✓
```

⚠️ **而上面表格里那条「绝不会起第二个」说的是【同一个安装版被启动两次】** ✗✓ ——
**不是**"一台机器只能跑一个Server服务端" ✓。它防的是**两个进程抢同一份状态目录** ✓，
而**换掉 `--home` 就绕开了那个前提** ✓ —— 于是开发版和正式版互不干扰 ✓：
**你调试的那个坏了，正在用的那个照常跑** ✓。

⚠️ **判据别用 `lsof -ti :PORT`** ✗✓（2026-09-27 踩过 ✓）：它在 macOS 上**取不到**
这两个 java 进程 ✓（实测返回空 ✓），于是"两个都没起来"是**假警报** ✗。
**用 `ps -eo pid,etime,command | grep install/daemon/bin`** ✓ —— 它一定看得见 ✓。
