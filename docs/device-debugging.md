# 真机调试：无数据线连接 macOS

> 上游：[deployment.md](deployment.md)（编译/模拟器/容器）、[remote-desktop-design.md](remote-desktop-design.md)、[security.md](security.md)
> 状态：`[补充]`，需评审转正。
>
> 🔒 **本文已脱敏**：不含真实 IP、Tailscale 设备名、用户名与 PIN，一律写成
> `<MAC_TAILSCALE_IP>` / `<PIN>` / `<手机设备名>` 这类占位符。贴给别人看之前不用再删一遍。

## 0. 一句话结论

真机调试**全程不需要数据线**——但这里有**四条互相独立的链路**，先分清楚，不然会互相误导：

| # | 链路 | 用途 | 需要什么 | 本文状态 |
|---|---|---|---|---|
| **A** | App ↔ daemon | 产品本身跑起来 | 手机与Server服务端网络互通 | ✅ 已实测 |
| **B** | 装 APK | 把包弄进手机 | 任意文件传输（本地 HTTP 最省事） | ✅ 已实测 |
| **C** | adb | 看日志、装包、截图 | Android 11+ 的**无线调试** | ⏳ 待实机复核 |
| **D** | SSH | 手机命令行登进 Mac | macOS **打开「远程登录」** | ❌ **默认是关的** |

> ⚠️ **A 与 D 没有任何关系。** 产品链路走的是 WebSocket（`/ws`、`/term`、`/screen`），
> 不是 SSH。SSH 只是「用手机上 Mac 敲命令」的便利，**不是产品运行的必要条件**。
> 这一点容易记混：ADR-1 里那个「Server服务端内嵌 SSH Server」**尚未实现**，当前 daemon 只有 WebSocket。

## 1. 网络：优先 Tailscale

### 1.1 为什么

| | 局域网 / 手机热点 | **Tailscale** |
|---|---|---|
| 手机必须同 Wi-Fi | ✅ 必须 | ❌ 不用，用流量也行 |
| 换网络后 | 地址变，要重新配对 | **地址不变** |
| daemon 打印的连接串 | 打的是 Tailscale 地址，**反而用不了** | ✅ **直接可用** |
| 链路上 | 明文 `ws://` | **WireGuard 加密** |

最后一行值得单独说：Tailscale 给的是**传输层加密**，Wi-Fi 上的旁人看不到屏幕像素。
但**它换不来授权**——[security.md](security.md) 那几条（按能力授权、被观看提示、Token 吊销）
依然没做。**保密有了，授权还没有。**

### 1.2 地址从哪来

```bash
ipconfig getifaddr en0     # 局域网地址（如手机热点网段）
tailscale ip -4            # Tailscale 地址
tailscale status           # 确认对方设备是否 online
```

> **一个当前的坑**：daemon 启动时打印的连接串由 `PairingQr.advertiseHost()` 生成，
> 它**优先选 Tailscale**（100.64.0.0/10 段），其次才是普通内网 IPv4。
> 也就是说：**装了 Tailscale 的机器，打印出来的就是 Tailscale 地址**。
> 所以手机也在同一个 tailnet 时，**那条串直接用**；手机不在 tailnet 时才需要手改成局域网地址。

## 2. 链路 A + B：装包并用起来（不用 adb）

### 2.1 起两个服务

```bash
# Server服务端
cd <repo>
./gradlew :daemon:installDist
./daemon/build/install/daemon/bin/daemon --ws-port 8080 --pin <PIN> --session aircontrol
# 启动后会打印二维码和形如 aircontrol://connect?host=<IP>&port=8080#pin=<PIN> 的连接串

# APK 分发（另开一个终端）
mkdir -p /tmp/apk
cp app/androidApp/build/outputs/apk/debug/androidApp-debug.apk /tmp/apk/aircontrol.apk
cd /tmp/apk && python3 -m http.server 8099 --bind 0.0.0.0
```

### 2.2 手机侧

1. 手机浏览器打开 `http://<MAC_TAILSCALE_IP>:8099/` → 点 `aircontrol.apk` → 下载 → 安装
   （系统会要求允许「安装未知应用」）
2. 打开 App，**要么**把连接串粘进「配对」框，**要么**手填三个字段：

   | 字段 | 值 |
   |---|---|
   | 主机 | `<MAC_TAILSCALE_IP>` |
   | 端口 | `8080` |
   | PIN | `<PIN>` |

3. 点 **连接** → 点 **屏幕**

> **把连接串弄到手机上**：微信「文件传输助手」发给自己，手机上复制粘贴，比手输三个字段快。
> ⚠️ App **没有扫码器**（`配对` 是粘贴框）——二维码只能用来下载 APK，不能用来配对。

### 2.3 一个已知的摩擦力

App 的地址框**没有默认值**（早先预填 `10.0.2.2`——那是模拟器专用别名，
真机上不存在，会让人一直卡在「连接中」）。填Server服务端启动时打印的那个地址即可；
连过一次之后会用**上次连过的那台**预填。
用「粘贴连接串」可以绕开；纯手输则每次都要改。

## 3. 链路 C：adb 无线调试（Android 11+）

不需要先用线激活，**从零开始就能无线配对**。

**Client客户端**：设置 → 开发者选项 → **无线调试** → 打开 → 点「**使用配对码配对设备**」
（页面上有两个不同端口：一个**配对方口** + 6 位配对码，另一个**调试端口**）

**Mac 端**：

```bash
export ANDROID_HOME=<你的 Android SDK>
export PATH="$ANDROID_HOME/platform-tools:$PATH"

adb pair <手机IP>:<配对方口>      # 提示时输入手机上的 6 位配对码
adb connect <手机IP>:<调试端口>
adb devices                       # 出现设备即成功

# 之后照常
adb install -r app/androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb logcat | grep -i aircontrol
adb exec-out screencap -p > /tmp/shot.png
```

> 坑：
> - **配对方口 ≠ 调试端口**，是两个，别填错。
> - 手机重启、切网、关过无线调试后通常要**重新配对**。
> - `adb pair` 只认**配对码**那条路径；直接 `adb connect` 到未配对设备会失败。

## 4. 链路 D：SSH（可选，且**默认不可用**）

如果只是想「用手机给 Mac 发命令」，才需要这条。**它和产品运行无关。**

### 4.1 先确认它到底开没开

```bash
lsof -nP -iTCP:22 -sTCP:LISTEN     # 有输出才是开着
```

**注意**：`launchctl print-disabled system | grep sshd` 显示 `enabled` **不代表远程登录开着**——
那只说明服务没被管理员禁用。**以 22 端口有没有监听为准。**

### 4.2 两种开法（选一个）

**普通 OpenSSH**：系统设置 → 通用 → 共享 → **远程登录** → 打开。
然后手机上（Termux 等）：`ssh <用户名>@<MAC_TAILSCALE_IP>`

**Tailscale SSH**（更省事，不用开 22 端口、不用管密钥）：
```bash
tailscale up --ssh
tailscale status --json | grep -i sshHostKeys   # 有 key 才算开成功
```
然后手机上：`ssh <MAC_TAILSCALE_IP>`

> 两条都要**你自己在 Mac 上操作**（需要管理员权限），脚本化不了。

## 5. 排障

| 现象 | 先看什么 |
|---|---|
| App 连不上 | `tailscale status` 里手机是不是 **online**；Mac 上 `lsof -nP -iTCP:8080 -sTCP:LISTEN` 有没有 |
| App 连上但屏幕黑 | daemon 日志有没有 `/screen attach ...`；有就是采集/渲染，没有就是连接没到 |
| daemon 没收到任何连接 | 手机用的地址对不对（Tailscale 还是局域网）；`tailscale ping <手机>` 通不通 |
| 采集失败 | macOS 屏幕录制权限（系统设置 → 隐私与安全性 → 屏幕录制） |
| adb connect 失败 | 配对方口填错 / 没先 `adb pair` / 手机锁屏了 |
| Tailscale 时断时续 | Android 把 VPN 后台杀了：设置 → 应用 → Tailscale → 电池 → **不优化** |
| **Windows 上日志/ssh 里中文乱码** | 输出**被重定向**时（管道 / `> log.txt` / ssh / 服务），Java 按系统 ANSI 代码页（中文机器是 **936**）编码，而现代工具按 UTF-8 读。已在 `ConsoleOutput` 修掉：重定向时切 UTF-8、**交互式控制台不动**（动了反而会把配对卡片弄成乱码）。详见下面 §5.1 |
| **手机终端里中文乱码** | 按理不该有：实测 pty4j 的 ConPTY **自己就把控制台代码页设成了 65001**（UTF-8），即使系统是 936。若真出现，先量一下 PTY 子进程吐出的字节到底是哪种编码，再决定是改 daemon 还是改Client客户端解码 |

**daemon 日志里通了的标志**：

```
[daemon] /screen attach 1280x832 @5fps 采集=ScreenCaptureKit 原生采集（…）；编码=Client客户端支持 [jpeg]，取交集里最强的 jpeg
```

### 5.1 Windows 上的编码：先分清是**哪一处**乱码

Windows 上"中文乱码"有两个完全不同的来源，**修法相反，先量再改**：

| 乱码在哪 | 根因 | 处理 |
|---|---|---|
| **Server服务端自己的输出**（日志 / ssh / `> log.txt`） | 输出**被重定向**时 Java 按系统 ANSI 代码页（中文机器 **936**）编码，而现代工具按 UTF-8 读 | ✅ 已修：`ConsoleOutput` 在重定向时切 UTF-8 |
| **手机终端里**的内容 | 若 PTY 子进程吐的是 GBK，Client客户端按 UTF-8 解 | 实测**不存在**：pty4j 的 ConPTY 自己就把控制台代码页设成 **65001** |

**怎么量**（别猜）：`daemon/tools/PtyCapture` 能把 PTY 的**原始字节**抓下来 ——

```bash
# 抓（在目标机器上）
java -cp "daemon/lib/*" dev.aircontrol.daemon.tools.PtyCaptureKt \
     --cmd "cmd /c ver" --out capture.bin
# 判：找「版本」两个字的编码
xxd capture.bin | grep -i "b0e6b1be"    # GBK    → 控制台代码页是 936
xxd capture.bin | grep -i "e78988e69cac" # UTF-8 → 控制台代码页是 65001
```

> ⚠️ **做这个实验时别顺手 `chcp 65001`。** 我们先前就是一边量一边把父控制台
> 切成了 UTF-8，结果 ConPTY 继承了它、量出来"一切正常" —— 环境被自己污染了。
> 换一台干净机器、或者干干净净地跑，量出来的才算数。

**行业做法**（查证过，见 [claude-code #81187](https://github.com/anthropics/claude-code/issues/81187)）：

- PowerShell/.NET 有**两层**编码：`$OutputEncoding`（管道层）和
  **`[Console]::OutputEncoding`**（控制台层，决定真正写进控制台句柄的字节）。
  **只设前者不够** —— 这是个常见误解。
- 可行：① 程序里显式设编码；② 把控制台代码页规范化成 65001。
- **无效**（省得重踩）：写 shell profile（调起进程时常带 `-NoProfile`）、
  **环境变量**（没有任何环境变量能控制控制台代码页）、要求用户改系统区域设置。

我们选了 ① 的保守形态：**只在没有控制台渲染时才改**，不去动用户控制台的代码页。

## 6. 验证状态（**别把「待验证」当「已验证」**）

| 项 | 状态 | 依据 |
|---|---|---|
| 模拟器全链路（连接 → 终端 → 屏幕 → 切回） | ✅ **已实测** | `remote-desktop-design.md` §10.5；屏幕区 55,901 色 vs 终端 1,224 色 |
| Tailscale 地址上 daemon 可达 | ✅ **已实测** | `curl http://<MAC_TAILSCALE_IP>:8080/` → HTTP 404（端口活着） |
| Tailscale 地址上 APK 可下载 | ✅ **已实测** | HTTP 200，包大小与本地一致 |
| **真机**：下载 + 安装 | ✅ **已实测** | 分发服务日志：手机侧 `GET /aircontrol.apk` → `200` |
| **真机**：连接 + 终端可用 | ✅ **已实测** | daemon 日志：`/term attach（58x14）`（58×14 是手机的真实网格）→ `<- Prompt`（手机确实发出了命令） |
| **真机**：屏幕通道 | ⏳ **待复核** | 该次会话日志里**只有 `/term attach`，没有 `/screen attach`**；原因未查明（见下） |
| adb 无线调试 | ⏳ **待实机复核** | 标准流程，未在本机实操 |
| SSH（链路 D） | ❌ **当前不可用** | 本机 22 端口无监听，Tailscale SSH 未启用（0 host key） |

### 6.1 一个待查的观察

真机会话的完整日志是：

```
[daemon] /term attach（58x14）
[daemon] <- Prompt
[daemon] /term detach
```

`/term attach` → `<- Prompt` 说明**真机确实驱动了真终端**；但随后 `/term detach`
（终端 socket 被Client客户端关掉），且**没有出现 `/screen attach`**。

可能的原因（按可能性排）：
1. 当时没有点「屏幕」，只是离开了终端页；
2. 点了「屏幕」，但 `AirScreenRenderView` 没建连——**若是这种，就是 bug**；
3. 页面重组导致终端视图被销毁。

**在屏幕上跑通之前，不要把这一行写成 ✅。** 复核方法：点「屏幕」，看 daemon 日志有没有

```
[daemon] /screen attach …
```

> 复核通过后请把对应行改成 ✅ 并补上日期——**「应该能跑」不算数**（phase0-acceptance 的口径）。

## 7. 测试产物放哪：沙箱目录

**在任何目标机器上做测试，所有产物只放一个目录。**

```
Windows          D:\aircontroltest\
Linux / macOS    ~/aircontroltest/
```

里面固定这几层：

```
aircontroltest/
  pkg/       传过去的安装包（zip）
  install/   解压出来的临时安装
  logs/      daemon 等的输出日志
  scripts/   临时脚本（探活、部署之类）
```

### 为什么

这条是**踩过才定的**。做 Windows 端到端验证时，我把东西散在了三个地方
（`D:\code\actest`、`D:\code\packtest`、`D:\code\aircontrol`），外加几个 zip
散在用户目录。结果是：

- **清不干净**：漏了一个 `D:\code\aircontrol`，删除时还被残留的 java 进程占着
  （jar 文件锁），第一次没删掉也没发现
- **容易误删**：`D:\code` 下面本来就有一堆用户自己的项目，
  `rmdir D:\code\aircontrol` 和 `rmdir D:\code\aircontrolXXX` 这种名字挨着，
  手一抖就动到别人的东西

集中到一个名字明确的目录之后，清理就是一条命令，且**不可能碰到别的东西**：

```powershell
rmdir /S /Q D:\aircontroltest          # Windows
```

```bash
rm -rf ~/aircontroltest                 # Linux / macOS
```

### 顺带两条

- **别把测试产物放进产品目录**（比如解压出来的 `aircontrol\daemon\`）——
  那是要交付的东西，混进去之后"哪些是产品、哪些是我临时塞的"就说不清了。
- **删之前先确认所有权**。这回 `D:\code` 下同时有 `aircontrol` 和 `code`
  这类名字，动手前先 `dir` 看一眼里面是不是自己建的结构，
  别靠名字猜。
