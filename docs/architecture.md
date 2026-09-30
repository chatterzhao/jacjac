# AirControl 系统架构

> 上游文档：[README.md](README.md)（文档地图）、[overview.md](overview.md)（术语表）
> 状态标记：`[原稿]` / `[补充]` 同 overview.md

## 1. 总体拓扑

`[补充]` 讨论稿“技术架构选型”章节只有标题（“纯血 Kotlin 全栈铁三角”）没有内容，以下由各章节决策推导，需评审确认。

```text
┌─────────────┐   SSH(终端流)    ┌──────────────────────────┐
│  控制端 App  │ ───────────────▶ │  执行端 Daemon (JVM)      │
│  Kuikly+KMP │   WebSocket      │  ├─ Mina SSHD (内嵌)      │
│  ├─ 终端渲染 │ ◀─────────────── │  ├─ tmux 会话管理         │
│  ├─ 桌面渲染 │   (控制/文件/截图) │  ├─ AI CLI 生命周期       │
│  └─ 流量统计 │                  │  ├─ 屏幕捕获 (JNA)        │
└─────────────┘                  │  └─ 跨 OS 命令分发        │
                                 └──────────────────────────┘
                    虚拟局域网：Tailscale / ZeroTier
```

铁三角 `[补充]`：KMP（共享逻辑）+ Kuikly（控制端 UI）+ JVM Daemon（执行端），全栈 Kotlin。

## 2. 端职责 `[原稿]`

| 端 | 形态 | 职责 |
|---|---|---|
| 控制端 | 纯 Kuikly Kotlin DSL UI + KMP 逻辑 | 发号施令、渲染终端、显示画面、统计流量 |
| 执行端 | 无 GUI 常驻后台 Kotlin/JVM Daemon | 内置 SSH Server、管理 tmux 会话、调用本地 AI CLI、屏幕捕获、文件操作 |

模块边界原则 `[补充]`：平台差异下沉到最底层 Module 接口，共享层保持业务统一——DSH Mobile 用 1.3 万行 commonMain 覆盖三端业务、三端宿主各 3-4 千行只接系统能力，证明该分层可支撑同量级产品（见 [references.md](references.md) 第 3 节）。控制端对 WebSocket、扫码、SSH 隧道等系统能力统一在 commonMain 定义 Module 接口，三端各自实现。

## 3. 跨 OS 适配矩阵 `[原稿]`

一套核心 Kotlin 代码跑在 JVM 上，通过 `System.getProperty("os.name")` 分发不同系统命令。差异收敛为三张表：

**终端会话管理**

| 环境 | 策略 |
|---|---|
| Linux / macOS | `tmux new-session -A -s aircontrol_<cli>` |
| Windows（无 WSL） | 降级直接调用 `powershell.exe`，不支持断线重连 |

**文件 @ 模糊搜索**

| 环境 | 策略 |
|---|---|
| 检测到 `fd` | 全平台统一执行 `fd <keyword>` |
| 无 `fd`（Mac/Linux） | 降级 `find` |
| 无 `fd`（Windows） | 降级 `Get-ChildItem` |

**屏幕捕获**

| 环境 | 策略 |
|---|---|
| Windows / macOS / 带桌面 Linux | 支持捕获 |
| 无桌面 Linux / 云容器 | Daemon 返回 `CAP_SCREEN_UNSUPPORTED`，控制端隐藏桌面按钮 |

## 4. 关键技术决策（ADR）

### ADR-1 执行端内嵌 SSH Server（Apache Mina SSHD），禁止依赖系统 OpenSSH `[原稿]`

- **零侵入零提权**：不碰系统 `sshd_config`，不需要 root，普通用户双击即跑，不破坏用户原有服务。
- **跨平台一致**：JVM 起来，SSH 服务就起来，契合 Docker/Sealos 等云原生环境。
- **绝对路由控制**：代码层拦截认证，动态决定连接路由到哪个 tmux 会话——这是“切换智能体”机制的前提。

### ADR-2 SSH 登录即强制绑定 tmux，拒绝默认 Shell `[原稿]`

SSH 强制登录即执行 `tmux -f ~/.tmux.aircontrol.conf attach`，确保环境严格绑定特定 AI 工具，同时获得断线保持能力。

### ADR-3 双通道并行 + 统一设备 Token `[原稿]`

控制端后台同步建立 SSH（终端数据流）与 WebSocket（控制/文件/截图流），通过统一设备 Token 关联。

`[补充]` 通道内再按生命周期拆分消费：会话内事件（终端输出、工具状态、审批请求）与全局事件（设备上下线、会话增删）分开，各自独立处理——DSH Mobile 用 `events.mux` / `events.host` 两条流验证了该拆法能避免会话正文与全局状态互相阻塞。

### ADR-4 远程桌面：WebP 单帧流，不做视频硬编解码 `[原稿]`

- PoC：拉一张系统截图显示，验证通道。
- MVP：JNA 调 DXGI(Win) / ScreenCaptureKit(Mac) / X11(Linux) 捕获，内存压缩为高质量 WebP 单帧推送，控制端直接渲染。画质佳、工程量可控。
- 画面右上角实时显示 `链路流量: ↓ 15.4 MB`，用户自发控制开关（知情即控制）。

### ADR-5 部署：一键拉起，扫码即连 `[原稿]` + `[补充]` 修订

放弃手动输入 IP 和 PIN 码。

```text
安装：`curl -fsSL https://gitee.com/zhaoquan/aircontrol/raw/main/install.sh | bash`

> ⚠️ 这里以前写的是 `https://aircontrol.dev/install.sh`——**那个域名不存在**。
> 我们**暂时没有网站**，对外就用公开仓（GitHub / Gitee）本身：
> Gitee 供国内直连，GitHub 作镜像。同一个脚本，两个地址都能取。
脚本职责：
  1. 环境自检（无 JRE 则自动下载/内置）
  2. 静默检测并配置 ZeroTier/Tailscale，加入虚拟局域网
  3. 取虚拟 IP + PIN 码 + 公钥指纹，拼装 URI：
     aircontrol://connect?ip=100.x.x.x&pin=1234&fp=8A3F
  4. 终端输出字符画二维码（Win/Mac 弹小窗显示）
控制端：首页只有"扫码连接设备"，扫码后后台静默握手，无感配对
```

`[补充]` 参考实现的踩坑教训必须吸收（细节见 [references.md](references.md) 第 4 节）：

- 二维码是**短期会话凭证**而非长期配置：码内地址在生成时刻写死，网络环境变化即失效，须重新扫码；
- 双地址分离：执行端出站连接地址（relay 地址）与二维码内的入站地址是两个独立配置，仅公网部署时合一；
- 密钥放二维码 URL fragment（`#` 后），HTTP 请求不会把它发到网络；
- 手机端不持有 AI 服务的秘密（API Key 等只配在执行端）。

### ADR-6 容错：“甩锅机制” `[原稿]`

- 通过检查 tmux pane 的进程 PID 检测 AI 进程异常退出，手机顶部亮黄灯。
- 提示框提供“切换至 Aider 重试”——把多 CLI 切换做成产品亮点。

### ADR-8 接入分层：协议优先、终端兜底、能力级降级 `[补充]`

接入 AI CLI 不是选一个协议，而是**按环境自动决策的一个阶梯**：
ACP（L1）→ CLI 自带机制如 Claude Code hooks / Codex app-server（L2）→ 结构化输出只读（L3）→
PTY + tmux 兜底（L4）。在**已验证**的层里取能力最强的；未验证的层不自动启用。

两条硬约束：兜底层是不变量（任何情况下不弱于今天，这是「任意 AI CLI 都能被指挥」的保障）；
降级**按能力**而非按产品（有结构化审批但没有成本上报时，只降成本那一项）。

细节见 [integration-strategy.md](integration-strategy.md)。

### ADR-7 流式渲染与重连为共享层统一状态机 `[补充]`

从 DSH Mobile 直接吸收（实现细节见 [protocol.md](protocol.md) 第 4 节）：

- 重连状态机（世代号、请求取消、就绪顺序、`adoptLiveStream` 式恢复）放 KMP 共享层，三端同一套补齐顺序；
- 流式 Markdown/终端输出按“冻结已封口块、只解析尾部”的增量策略渲染，16ms 合帧。

### ADR-11 用 Kuikly 就必须真用：逻辑共有、只有"画"和"收事件"分平台 `[补充]`

**背景（2026-09-30，用户指出）**：iOS 侧最初是按"原生视图自持连接"写出来的 ——
`/screen` 的**帧解析**、**输入消息**、**归一化几何**，`/term` 的**转义剥离**、**行缓冲**、
**修饰键状态机**，**两端各写了一遍**（Android 一份 Kotlin、iOS 一份 ObjC），
加上执行端那份，**一个协议三份实现**。

这**直接违反 ADR-7**（"重连状态机放 KMP 共享层"）✗ —— 而且后果不是"多写代码"，
是**同一件事有两个真相**：一边修的边界（例如"0 块帧是心跳"、
"点落在画面黑边上就不发"），另一边**照旧错**。用户反馈里那些"两端表现不一样"，
正是这个土壤长出来的。

**决定**：

1. **判据（可机械执行）**：**一段代码如果不含 UIKit / Android View 类型，它就不该待在原生视图里。**
   原生视图只留两件事：**把像素画出来**、**把手指/键盘事件收上来**。
2. **能共用的能力不需要 Module**：Kuikly 的 `Module` 机制（见 `docs/DevGuide/expand-native-api.md`）
   是给**只有平台能做**的事（日志、扫码、加密）用的。
   而**网络 Ktor 本来就是多平台的** —— 本仓 `/ws` 会话一直跑在 `commonMain` 就是活证据，
   所以 `/term`、`/screen` 的**连接**同样直接写在 `commonMain`，不必包一层 Module。
3. **原生 View 的定位以官方文档为准**：`docs/DevGuide/expand-native-ui.md` 说得很清楚 ——
   扩展原生 View 是"**把原生 UI 组件暴露给 Kuikly**"（`viewName` / `Attr` / `Event` / 方法），
   **不是**放协议与业务逻辑的地方。
4. **搬了必须接上**：只建共有层、两端还在用自己那份 ⇒ 等于**又多了一份** ✗。
   每条都必须做到"两端都改成调它、并删掉旧的那份"。

⚠️ **`StickyModifiers` 一度被我放错包** ✗✓（放在 `screen/` 里 ✓）—— 而它**只被终端用** ✓
（`AirTerminalEvent` 才有 `modifiers` ✓，`AirScreenEvent` 没有 ✓）⇒ 已归位到 `terminal/` ✓。

**落地位置**：`shared/src/commonMain/kotlin/dev/aircontrol/app/{screen,terminal}/`
—— 两个包各有：**协议/消息** ✓、**连接**（Ktor ✓）、**状态机** ✓。

### ⚠️⚠️ 一条**必须记住的教训**：动手前先**全仓找一遍**（2026-09-30 ✓✓）

我在"纠偏"的过程中，**自己又造了一个重复** ✗✓ —— 而且是最讽刺的那种 ✓：

· 我新建了 `ScreenGeometry`（"归一化坐标的纯数学" ✓），还配了测试 ✓；
· 结果发现 **`shared/…/view/ScreenTap.kt` 早就在那里** ✗✓ ——
  同一个算法 ✓、同一条"点在黑边上不发"的规矩 ✓、连理由都写着 ✓，
  **Android 一直在用它** ✓，**它自己也有单测** ✓（`ScreenTapTest` ✓）。

**⇒ 根因就一句话：我没先找** ✗。**"这段逻辑该共有"是对的 ✓，但"该共有"不等于"该我新建"** ✗✓ ——
很可能是"**早就共有了，只是没人接**" ✓（这次正是如此 ✓）。

⇒ **规矩** ✓：新建任何"共有物"之前，**先按关键词全仓搜一遍**
（`ScreenTap` / `annotate` / `normaliz` / `ansi` / `Modifier` … ✓）。
搜到了就**接上去** ✓；搜不到再建 ✓。
（已把 `ScreenGeometry` 删掉 ✓、iOS 改为调 `ScreenTap` ✓、重复的测试也删了 ✓。）

✅ **已核实（同一轮稍后 ✓）**：`commonMain/…/util/Ansi.kt` 的 `stripAnsi` 与 `TerminalBuffer`
**用途确实不同** ✓（一个是"一次拿到完整字符串" ✓ 给 `/ws` 快照用 ✓；
一个是"一帧一帧的字节" ✓ 要跨帧等齐 ✓、保留行结构 ✓、回车覆写 ✓）⇒ **不该合并** ✓。

**但它们共享同一份知识：哪些序列算转义** ✓ —— 而当时**两边已经漂移了** ✗✓：
`Ansi.kt` 的 `CHARSET` 只认 `ESC (` 与 `ESC )` ✗，`TerminalBuffer` 认 `( ) * + #` ✓
⇒ `ESC # 8` 这类会被漏成正文 ✓（和 iOS 那个"孤零零的 `B`"是**同一个病** ✓）。

**处置** ✓：把**字母表**收进 `Ansi.kt` ✓（`ESC_CHAR` / `ESC_DESIGNATOR_INTROS` ✓），
**两边都从它取** ✓；顺手修掉漏掉的 `* + #` ✓；并给**一直没测试**的 `stripAnsi` 补了 **6 条单测** ✓。
⇒ **一个没有测试的共享函数会悄悄漂移** ✓ —— 这条也记在这里 ✓。

**⇒ 通用判据** ✓：**"用途不同"不等于"知识可以各写一份"** ✗✓ ——
该分开的是**面向场景的 API** ✓，该合并的是**底下那份规则** ✓。

### ⏳ 待办：配对批准**应当有协议消息**（用户第 1 条的正解 ✓）

**查证结论（2026-09-30 ✓）**：手机侧的等待**是真的** ✓ —— `PermApproval.permNeedsApproval` 写着
`isOneTime || approvedCode != currentCode` ✓（**一次性码每次都问** ✓、**永久码的第一次也问** ✓，
这正是用户 2026-09-29 定的策略 ✓）。而**协议里根本没有"我在等批准"这个状态** ✗✓
（`grep` 过 daemon 与 app 两侧的 `@SerialName` ✓）⇒ **手机无从得知** ✓，
只能一直显示"连接中…" ✓ —— 用户看到的就是"转圈"，而他其实**该去电脑上点同意** ✓。

**本轮做的（权宜但诚实 ✓）** ✓：把 20 秒后出现的"慢连接提示"改成**先点出这个最可能的原因** ✓ ——
"还在连？**先看电脑** —— 如果 Server服务端那边弹了「同意连接」，点一下「同意」才会通
（不理它，约 1 分钟后自动拒绝）" ✓（超时值取自 `PairingGate.DEFAULT_TIMEOUT_MS = 60_000L` ✓ **报得准** ✓）。

**正解（待做 ✓）** ✓：
1. daemon 侧：新增 `@SerialName("awaiting_approval") data class AwaitingApproval(reason: String, deadlineMs: Long)` ✓，
   在 `gate.requestApproval(...)` **之前** `pushToClient(...)` ✓
   —— ⚠️ 时机没问题 ✓：批准发生在 **WS 升级之后** ✓（在 `/ws` 的会话建立流程里 ✓）⇒ socket 是通的 ✓；
2. 客户端：加同名消息类 ✓ ＋ `AirSession.onAwaitingApproval` ✓ ＋ 经 `DeviceSession` 桥到页面 ✓；
3. 页面：多一个明确的阶段 ✓（"**在等 Server服务端点同意**" ✓），而不是笼统的"连接中…" ✓。
⚠️ **安全性** ✓：客户端解码是**宽容**的 ✓（`ignoreUnknownKeys = true` ✓ ＋
`decodeMessageOrNull` 的"未知 type 一律 null" ✓）⇒ 老客户端收到新消息**只会忽略** ✓，不会崩 ✓。

### ⚠️ 一条**能力边界**（2026-09-30 查证 ✓，必须写清 ✓）

本机**没有 Android 模拟器** ✗（`~/Library/Android/sdk/emulator/emulator` 不存在 ✓，
`system-images` 也没有 ✓）⇒ **Android 侧的改动无法做运行时验证** ✗✓ ——
只能验到"**编译 ✓ ＋ 单测 ✓**"为止 ✓。

⇒ 因此对 Android 的改动**必须更保守** ✓：
· **优先改"纯逻辑"** ✓（状态机 ✓、消息构造 ✓、解析 ✓）—— 它们有单测兜着 ✓，改错了测试会红 ✓；
· **暂缓改"连接/生命周期"** ✗（例如把 Android 的 socket 换成共有通道 ✓）——
  那是**改错就整块功能不可用** ✗ 而本机又验不了 ✗ 的地方 ✓。
  等有真机/模拟器可验时再动 ✓，并在动之前先记录**怎么验** ✓。

### 🎯 共用之后**立刻抓到的一个真 bug**（2026-09-30 ✓）

把输入消息收进共有层时，发现执行端**本来就支持** `down`/`move`/`up` 三件套 ✓
（`Main.kt` 里 `hostInput.mouseDown/mouseMove` ✓，是**真正的按下-拖动-松手** ✓），
**Android 也一直在发** ✓ —— 而 **iOS 的"长按后拖"只发 `move`** ✗✓
⇒ 远端只看到**光标在动、按键从没按下** ⇒ **根本没在拖** ✗✓（界面上却写着"长按后拖 = 拖拽" ✗）。

**⇒ 这就是"两端各写一份"的真实代价** ✓✓：一边有、一边漏，**没人会发现** ✓；
收进共有层之后，**一眼现形** ✓。已修（iOS 现在发完整三件套 ✓，松手必发 `up` ✓ 否则远端会"粘住" ✓）。

### ⚠️ 一处需要**重新界定**的目标（2026-09-30 查证 ✓）

本 ADR 原先写的第四条是"终端 ANSI 渲染模型也收进共有层" ✗ —— 查证之后**要改口径** ✓：

**Android 那边用的 Termux 是一个【库】，不是我们手写的重复实现** ✓✓
（`com.termux.terminal` ✓，连 `KeyHandler.KEYMOD_*` 那套掩码都是它的 ✓）。
它做的是**完整的终端模拟**（颜色 ✓、光标定位 ✓、备用屏 ✓）——
把库换成"共有的手写实现"**是功能倒退** ✗，不是架构纠偏 ✓。

⇒ 正确的口径是 ✓：
· **共有层负责**：连接 ✓、字节流 ✓、转义/行缓冲/UTF-8 等齐 ✓、按键与修饰键映射 ✓（**已经做到了** ✓）；
· **"终端模拟器"是一个库选型问题** ✓ —— Android 现在用 Termux ✓；iOS 若要颜色/光标/备用屏，
  同样应当**选一个库**（或移植一个 ✓），而**不是**在 iOS 原生视图里再手写一套 ✗（那才是重复 ✗）。
⇒ 所以这一条的**真实状态**是：**逻辑已共有 ✓，模拟器是"iOS 缺一个库"** ✗，不是"两边各写了一套" ✓。

**⇒ iOS 原生视图现在已经"干净"了** ✓✓：`AirScreen.m` / `AirTerminal.m` 里
**没有 socket ✗、没有协议解析 ✗、没有状态机 ✗** —— 只剩**把像素画出来** ＋ **把事件收上来** ✓，
正是官方文档给原生 View 的定位 ✓。
—— `ScreenProtocol`（帧解析，与执行端 `pack()` 逐字一致）、`ScreenInputMessages`、
`StickyModifiers`、`ScreenGeometry`、`ScreenChannel`（连接本身）。
判据由单测钉住 ✓：`ScreenProtocolTest`（10 条，含**大端**、**0 块帧是心跳不是坏帧**、
**归一化基准是"画面实际显示的矩形"**）与 `TerminalBufferTest`（9 条，含**转义跨帧**、
**三字节设计符**、**UTF-8 跨帧**、**回车是回到行首而不是清空**）。
⚠️ 这四条**每一条都是踩出来的** ✓ —— 想改这两端之前，先看那两个测试文件 ✓。

**迁移进度**（诚实记录）：

| 部分 | 状态 |
|---|---|
| iOS `AirScreen` 的帧解析 / 输入消息 / 归一化几何 | ✅ 已改调共有层，**画面实测照常** |
| iOS `AirScreen` 的**连接** | ✅ 已改用 `ScreenChannel`（Ktor）|
| iOS `AirTerminal` 的**转义剥离 / 行缓冲 / UTF-8 跨帧 / 回车覆写** | ✅ 已搬入 `TerminalBuffer` 并接上，**终端实测正常**（含中文）|
| iOS `AirTerminal` 的**修饰键状态机 / 按键表 / Ctrl 映射** | ✅ 已搬入 `terminal/TerminalKeys.kt` 并接上，**CTRL 高亮实测** |
| iOS `AirTerminal` 的**连接** | ✅ 已改用 `TerminalChannel`（Ktor），**终端实测正常**；视图里再无 socket |
| Android `/screen` 的**拆帧** | ✅ 已改调 `ScreenProtocol.parse`（大端/JSON 头/块数全归共有层）|
| Android `/screen` 的**输入消息**（click/scroll/move/**down/up**/keyframe） | ✅ 已改调 `ScreenInputMessages`（9 处）|
| Android `/screen` 的**归一化几何** | ✅ **查证：从来就没重复** —— Android 一直在用共有的 `ScreenTap`（12 处）✗✓ 是 **iOS** 没用它（已修）。ADR 原表把它列成"待改"是**我写错了** ✗ |
| Android `/screen` 的**连接** | ⏳ 待改（⚠️ 见下：本机无法运行时验证） |
| Android `/term` 的**修饰键状态机** | ✅ 已改用共有 `StickyModifiers`（六个本地标志删除）；⚠️ 掩码仍用 Termux 常量 ✓（库契约）|
| 终端**模拟器**（颜色 / 光标定位 / 备用屏） | ⚠️ **需要重新界定**，见下 |
| 终端 ANSI 渲染模型（iOS 一份、Android 靠 Termux 一份） | ⏳ 待收进共有层 |

`NSData` ⇄ Kotlin `ByteArray` 的互操作只在**一处**（`iosApp/iosApp/KotlinBytes.h`）——
它是 KMP 的标准动作，**不是业务逻辑**，所以既不进视图、也不许抄第二份。

### ADR-9 安全模型：配对 / 授权 / 加密三件事分开，屏幕单独授权 `[补充]`

**PIN 是配对凭证，不是会话凭证。** 三者必须分离：配对（这台手机有没有资格）→ 授权（此刻被允许做哪类事）→ 加密（链路上有没有人看见）。

两条关键决定：

1. **能力位分离**：`terminal` / `approval` 配对后授予；**`screen`（整块屏幕）与 `input`（系统级注入）单独授权、默认关**。理由：终端泄漏的是命令输出，屏幕泄漏的是你屏幕上的一切，不是一个量级。
2. **屏幕通道要有本机可见的观看指示 + 一键断开**——被观看的人必须知道自己在被观看。

传输上：明文 `ws://` 只允许回环/受信局域网；跨网络至少 TLS，并建议设备密钥对做端到端（中继只见密文）。

细节见 [security.md](security.md)。本章 §5 的缺口 **G2 由本文收口**。

### ADR-10 像素通道：独立通道 + 编码协商 + 脏矩形，不做视频硬编解码 `[补充]`

ADR-4 的落地细化（**意图不变**：高质量单帧、不做视频硬编解码、控制端直接渲染）：

- **通道**：新增 `/screen`，与 `/term` 平行——都是二进制搬运，都不理解内容；
- **编码阶梯**：`raw`（兜底不变量）→ `jpeg`（**首发，JDK 自带 ImageIO，零新依赖**）→ `webp`（BSD，可选）→ `copyrect`（滚动优化）→ 视频编码（**不在本阶段**）；
- **协商**：客户端 `caps` 声明支持的编码，服务端取交集、未验证不自动启用、结果可解释——**与 ADR-8 同一套模式**（一条阶梯管智能体，一条管画面）；
- **省带宽**：整帧比对去重 → 分块比对 → 只发变化块；无变化不发帧。

**编码格式从写死改为协商项，是参数化而非推翻 ADR-4**：WebP 在 JDK 里没有、要引 libwebp 的 JNI 封装，而 JPEG/PNG 自带。

细节见 [remote-desktop-design.md](remote-desktop-design.md)。

## 5. 原稿缺口与处置 `[补充]`

| # | 缺口 | 影响 | 处置 |
|---|---|---|---|
| G1 | 讨论稿“技术架构选型”只有标题 | 模块划分无正式定义 | 以本文第 1 节推导拓扑为基线评审转正 |
| G2 | 安全设计只有 PIN + 指纹缩略图 | host key 管理、Token 生命周期未定义 | ✅ **已由 ADR-9 收口**：配对/授权/加密三分离、能力位（`screen`/`input` 默认关）、Token 吊销、本机观看指示。见 [security.md](security.md) |
| G3 | 错误码仅 4 个 | 覆盖不了断连/CLI 退出码等 | 已按分段扩容，见 [protocol.md](protocol.md) 第 3 节 |
| G4 | 多设备/多会话管理未定义 | 一机多智能体、多机并存行为未约定 | Phase 2 折叠面板设计时定义会话模型（见 [roadmap.md](roadmap.md)） |
