# 终端管道的最优设计（设计分析）

> 起因：我们现在的实现是「每 300ms `tmux capture-pane` 拉一次可见区，Client客户端剥掉 ANSI 用等宽 `Text` 显示」。
> 本文分析这是否是对的底座，以及「管道」在终端这件事上到底该做什么。
> 上游：[architecture.md](architecture.md) ADR-1/2、[protocol.md](protocol.md) §4.3/§5、[scope-and-differentiation.md](scope-and-differentiation.md)

## 0. 一句话结论

**终端世界的「远程桌面」就是 PTY + 终端模拟器。**
PC 侧开一个伪终端把 CLI 挂上去，daemon **只搬运原始字节**；
手机侧跑一个真正的终端模拟器把字节**执行**成字符网格。
一次实现，覆盖所有终端程序——**不需要逐个 CLI 适配，也不存在「翻译传输」。**

## 1. 先回答问题：哪种设计最优

### 1.1 「PC 端任何信息都显示过来，有简单实现方式吗？」

**有，而且只有一个**：PTY 的原始字节流 + 手机侧终端模拟器。

关键认知：**终端输出的字节流不是「画面」，是「指令」**。
`ESC[2J` 是清屏，`ESC[3;5H` 是把光标移到第 3 行第 5 列，`ESC[31m` 是转红色。
所以「把字节发到手机」还不够，必须有东西**执行**这些指令，维护一张 (行, 列) 的字符网格。
这个东西就是终端模拟器——xterm、iTerm、Termux 里都有的那个组件。

**好消息**：终端模拟器只需要实现一次，之后**任何**程序都能跑。
vim、htop、python REPL、claude、codex、aider、甚至再从里面 `ssh` 到第三台机器——全都一样。

### 1.2 「必须重新加工、按个实现吗？」

**不用逐个 CLI 实现，但必须换底座。**

| | 现在（capture-pane 轮询） | 应该（PTY 字节流） |
|---|---|---|
| 拿到的东西 | 终端模拟器**渲染后的可见区**（等于截屏） | 原始指令流（等于投屏） |
| 覆盖范围 | 只能覆盖「当前那一屏」的静态显示 | 任何终端程序 |
| 备用屏（alt screen） | **拿不到** —— vim/htop/claude 的 TUI 退出后原地还原，快照模型表达不了 | 天然支持 |
| 滚动历史 | 无（只有当前可见区） | 由Client客户端保留 |
| 流式 | 300ms 轮询，不是流；高频输出丢中间帧 | 真流 |
| 输入延迟 | 最坏 300ms+ | 一个 RTT |
| 鼠标上报 / 括号粘贴 / 光标形状 / OSC 8 超链接 | 全丢 | 由模拟器决定支持到哪 |
| **终端尺寸** | **由 PC 决定**（tmux 会话多大就是多大） | **由手机决定** |

最后一行是硬伤，值得单独说。

## 2. 为什么「尺寸由手机决定」是硬指标

PTY 有一套标准握手：程序用 `ioctl(TIOCGWINSZ)` 问「我有多大」，收到 `SIGWINCH` 就重排布局。

- **capture-pane 方案**：网格是 tmux 会话的尺寸（桌面开的通常是 80×24 甚至更宽）。
  手机屏幕窄，只能把 80 列压扁成小字体，或者横向滚动。
- **PTY 方案**：手机把「我能显示 46×22」告诉 daemon，daemon 调 `TIOCSWINSZ`，
  内核发 `SIGWINCH`，**claude / vim / htop 会按手机的形状重新排版**。

这就是「能用手机上的任意终端」和「能看 PC 上终端的截图」的区别。

## 3. 输入侧：只有一张标准表，不是逐 CLI 的表

「传输是不是只要键盘按键对应翻译对即可？」——**正是如此，但翻译发生在手机侧，不是管道里。**

- 手机上的终端模拟器把「上箭头」翻成 `ESC [ A`、`Ctrl-C` 翻成字节 `0x03`、
  `F1` 翻成 `ESC O P`……这是 **xterm 的键盘协议**，一张固定的标准表（几十条映射）。
- daemon 收到的就是**已经翻译好的字节**，原样写进 PTY 主端。
- Ctrl-C 这类特殊按键由内核的行规程处理成 `SIGINT`——不是我们的事。

**所以管道不需要理解任何按键语义，更不需要理解任何 CLI。** 这是「不限制到某个终端」的技术保证。

触摸手势（点击、滚动、长按选中等）由手机侧模拟器翻译成终端鼠标上报（X10 / SGR 鼠标模式），
同样是一次实现。

## 4. 我上一版推错了，这里更正

我在 [app-client.md](app-client.md) 里写「终端用等宽 `Text` 套 `Scroller`，不引 xterm.js」，
理由是参考项目（DSH Mobile）就是这么做的。

**那个理由是错的。** 参考项目接的是 DeepSeek Harness 的 **RPC 事件流**（结构化消息 + Markdown），
它本来就不是终端——用等宽 Text 显示日志完全合理。
**我们不同**：我们承诺的是「终端级透明渲染（tmux + 伪终端）」（[overview.md](overview.md) §5），
那就必须是真的终端。

从「等宽 Text」出发，我们永远只能做「能看」，做不了「能用」。

## 5. 修正后的架构

```text
PC 侧
  CLI 进程
    ↕  (从端)
  PTY 从端 ── 内核行规程（Ctrl-C→SIGINT、回显、窗口尺寸）
    ↕  (主端)
  PTY 主端
    ↕  原始字节
  daemon：只搬运字节。不轮询、不 diff、不解析 ANSI
    ↕  WebSocket 二进制帧
手机侧
  终端模拟器：字节 → 字符网格；按键 → 字节；尺寸变化 → 回传
```

**daemon 反而变简单了**：现在它要做轮询、diff、剥 ANSI；改完只剩「搬运」。
这比现在**更**符合「我们是管道」的定位——管子不该理解内容。

### 5.1 tmux 的职责边界（**不要混淆**）

**屏幕的权威只有一处。** 这是最容易搞乱的地方，先把规矩立下：

| 组件 | 负责 | **不负责** |
|---|---|---|
| **tmux** | 会话的存活；**屏幕的权威状态**；重连时重绘整屏 | 不参与网络传输 |
| **daemon** | **只搬运字节**（PTY ↔ WebSocket）。不解析、不维护屏幕、不判断内容 | **不维护第二份屏幕状态**——那是和 tmux 抢权威 |
| **终端模拟器**（Client客户端） | 把字节**执行**成可渲染的网格，供手机显示 | 不参与会话持久化 |

两条推论：

1. **有 tmux 时，daemon 里不该有终端模拟器。** 重连后手机丢了屏，由 tmux 重绘解决；
   daemon 再存一份屏，只会带来「以谁为准」的问题。
2. **模拟器替 tmux 是替代关系，不是叠加关系。** 只有走 [E004](../docs/protocol.md)
   降级（无 tmux、裸 Shell）时，才轮到 daemon 自己保屏——那是**另一种模式**，
   不是「多一层保险」。

> 所以 `:term` 这份共享核心，**实际使用者是Client客户端**。
> daemon 只在测试里用它来验证管道（把字节渲染出来核对），生产路径上不碰。

### 5.2 tmux 在新架构里的角色

**留，但角色变了**：从「画面来源」变成「**会话持久化 + 重连重绘**」。

- 它是现成的终端模拟器，重连时能重绘整屏——这正是
  [protocol.md](protocol.md) §4.3「重连 = 挂接（adopt）现有会话流，不重发 Prompt」要的东西；
- 机制：daemon 开一个 PTY，在里面对 `tmux new-session -A -s aircontrol` 做 attach。
  字节流变成 `CLI → tmux → PTY → daemon → 手机`。
- 需要把 tmux 的窗口尺寸策略调成跟随最新Client客户端（`window-size latest` / `aggressive-resize`），
  否则它会取所有Client客户端里最小的尺寸。

> 如果不用 tmux，daemon 重启后会话就没了，且重连时无法重绘（手机侧丢了屏幕）。
> 要做等价能力就得自己在Server服务端实现一个终端模拟器——那是在重造 tmux。

### 5.2 需要的协议增量

- **二进制帧**：终端字节流走二进制 WS 帧，不走 JSON（现在 `Output.data` 是 JSON 字符串，
  转义开销大且不必要）。
- **resize 帧**：手机 → daemon，携带 `cols` / `rows`。
- **snapshot / 增量**的分流在终端场景下退化为「tmux 重绘 + 后续流」，
  不再需要我们自己做快照。

## 6. 非终端应用：远程桌面是**另一条线**

用户说得对：想用非终端的 PC 应用，必须有远程桌面。
但**它和终端不是同一件事**，别混在一个管道里做：

| | 终端 | 远程桌面 |
|---|---|---|
| 数据 | 字符网格 + 转义指令（~几十 KB/s） | 像素（帧/增量，几 MB/s） |
| 协议 | 无协议，就是字节 + 一个模拟器 | 需要协议：VNC/RFB、RDP、或 WebRTC |
| 输入 | 键盘 + 鼠标上报（终端模式） | 完整键鼠 + 剪贴板 + 多显示器 |
| 现成实现 | xterm.js 等 | Guacamole / noVNC / RustDesk 等 |

**共同点**：都是「PC 上真实执行，手机只收画面 + 发输入」——所以都**不是翻译传输**，
这正是「管道」的含义。

我们的 Phase 3（ADR-4 的 WebP 单帧流）只是「看画面」，**不等于远程桌面**——
真正的远程桌面还需要增量更新与输入注入，那是独立的一块工程。

> **这块工程已有独立设计文档**：[remote-desktop-design.md](remote-desktop-design.md)（ADR-10）。
> 分工是干净的：**字节走 `/term`，像素走 `/screen`**，两条通道都只搬运、都不理解内容。
> 本篇只讲字节这条线。

## 6.5 验证：已在本机跑通（2026-09-10）

用 `pty4j` 落地了 [PtySession](../daemon/src/main/kotlin/dev/aircontrol/daemon/terminal/PtySession.kt)，
并把字节流交给 `@xterm/headless` 渲染。结论：**上述分析成立，且零逐 CLI 代码。**

### 6.5.1 自动化断言（`PtySessionTest`，7/7 通过）

守的都是快照模型**在原理上表达不了**的东西：

| 断言 | 说明 |
|---|---|
| PTY 里 `isatty` 为真 | CLI 因此启用交互模式、颜色、行编辑 |
| vim 进入备用屏 `ESC[?1049h`、退出还原 `ESC[?1049l` | vim/htop/less/claude 的 TUI 基础 |
| Ctrl-C（字节 `0x03`）触发 SIGINT | 由内核行规程翻译，**管道不需要理解按键语义** |
| `stty size` 从 `24 80` 变 `22 46` | 尺寸由Client客户端决定（TIOCSWINSZ + SIGWINCH） |
| tmux attach 后 pane 尺寸跟随Client客户端 | tmux 作为持久化层可继续用 |
| 字节 → 终端模拟器 → 屏幕 | 手机侧要做的正是这件事 |

### 6.5.2 实测渲染结果

抓取 PTY 字节再渲染（`./gradlew :daemon:ptyCapture -Pcmd=vim` + `tools/xterm-render.mjs`）：

```text
vim：2713 字节 → 完整还原                 top：2036 字节 → 完整还原
~                                        Processes: 464 total, 4 running …
~        VIM - Vi IMproved                Load Avg: 3.67, 4.32, 4.28  CPU: 9.70% user
~         version 9.1.1752                PhysMem: 7459M used …
~   type  :q<Enter>     to exit           PID    COMMAND    %CPU TIME     #TH
```

**两个完全不同的 TUI 程序，零逐 CLI 代码**——这就是「不限制到任何终端」的证明。

### 6.5.3 踩到的坑（写给后面的人）

- **PTY 处于 raw 模式，回车是 `\r` 不是 `\n`**（行规程不翻译）。发 `\n` 给 vim 是没反应的。
- **`InputStream.available()` 对 PTY 流不可靠**（返回 0），必须后台线程持续抽干。
- **tmux 的状态栏占一行**：pane 的行数比Client客户端少 1，写断言时别硬编码。

## 6.6 手机侧渲染器：三条路，推荐第三条

调研（含许可证逐一核实）后，Client客户端渲染有三个选项——**结论和直觉相反**：

| | 方案 | 核心许可 | 代价 |
|---|---|---|---|
| A | WebView 里跑 xterm.js | MIT | 无 WebView ↔ 无 IME 噩梦，但要处理 WebGL/`hardwareAccelerated`、键盘遮挡、JS 桥 |
| B | Kotlin 收字节桥给 JS | MIT | 字节过两遍，xterm.js 的 addon 全用不上 |
| **C** | **在 App 里直接跑 Java/Kotlin 终端模拟器** | **Apache-2.0** | 需要按「自定义 View」模式接入 Kuikly |

**推荐 C**，因为有两个许可友好、久经考验的 Java 实现：

| 候选 | 许可（**已逐一核实**） | 说明 |
|---|---|---|
| **Termux `terminal-emulator`** | **Apache-2.0**（仓库 `LICENSE.md` 明确例外；主仓是 GPLv3 但这两个模块不是） | **~8 个纯 Java 文件 + 4 个一行 shim**（`Base64`/`Color`/`Log`/`KeyEvent` 常量）。**同一份核心能同时跑在 Android 和 JVM 上**——这正是我们「全栈 Kotlin」要的。含 Unicode 15 wcwidth、鼠标、备用屏、OSC 52 |
| **JediTerm `jediterm-core`** | **`LGPL-3.0-only OR Apache-2.0`，可选 Apache**（README 明写；2021 年从 LGPL 重授权） | 100 文件 / 12.7k LOC，**零 `java.awt`/`javax.swing` 依赖**，驱动所有 JetBrains IDE。⚠️ 从 GitHub 源码 vendoring，**别用 jar**（POM 仍写 LGPL） |

**为什么 C 比 A 好**：

1. **同一份模拟器核心能同时跑在两边**——daemon 侧可以维护权威屏幕状态
   （VS Code 就是这么干的：pty host 里跑 headless xterm 作为权威状态，
   用 serialize 做会话恢复）。这样**连 tmux 都可以不要**，且能做脏行差量推送。
2. **绕开 Android WebView 的 IME 泥潭**：xterm.js 维护者自己说 *"Android's IME doesn't play nicely"*，
   已知问题包括退格穿越 shell 历史、首字被吞、组合输入错乱。原生模拟器用 `InputConnection`
   按 Termux/ConnectBot 验证过的路子走，稳妥得多。
3. **xterm.js 6.0 删掉了 canvas 渲染器**，回退链只剩 WebGL → DOM；
   而 Android WebView 的 WebGL 依赖 `hardwareAccelerated`，拿不到就**静默失败**。

**代价**：要给 Kuikly 写一个自定义 View（`kuikly-expand-view` 模式）——
但参考项目已经这么接过 `KRWebView`，是走通过的路。

> 无论选哪条，**daemon 侧完全一样**（`/term` 端点已经做完）。这个决定只影响Client客户端。

### 6.6.1 决策与落地（2026-09-10）

**选 C。** 已引入 Termux 终端模拟器核心（`vendor/termux-terminal-emulator/`，Apache-2.0），
新增 `:term` 模块作为**两边共享**的源码目录，`TerminalScreen` 是共用封装。

**落地成本比预期低得多**：Termux 那份核心只依赖**一个** Android 类
（`android.util.Base64.decode`，OSC 52 用），加上 `KeyHandler` 需要的按键码常量，
补两个垫片就能在 JVM 上原样跑起来——**未改一行 vendored 代码**。
垫片只在 JVM 构建挂，Android 构建挂同一份源码 + 系统真类。

**已验证**（`TerminalScreenTest`，真 PTY 跑 vim）：

```text
~                              VIM - Vi IMproved
~                               version 9.1.1752
~                type  :q<Enter>               to exit
```

退出 vim 后备用屏正确恢复。全程零逐 CLI 代码。

### 6.6.2 Stage 2 完成：Client客户端真终端（2026-09-10）

手机侧已把 `/term` 的字节流**执行**成字符网格并逐格绘制：

| 件 | 位置 | 职责 |
|---|---|---|
| `AirTerminalView` | app/shared（Kuikly 侧） | 只是「在哪儿放一个终端、连哪台机器」 |
| `AirTerminalRenderView` | app/androidApp | 自持 WebSocket、喂字节、逐格画、翻译按键 |

**实测**（emulator-5554 → macOS daemon，真 tmux）：

1. 连上即显示真 shell 提示符，tmux 状态栏**带颜色**（绿底会话名、蓝底窗口号）→ 颜色渲染对
2. 手机键盘输入 `vim` + 回车 → 手机上完整渲染 VIM 启动屏，`~` 是蓝色
3. `:q!` → **备用屏正确复原**，状态栏回到 `0:zsh`

**这一屏就是「能用」与「能看」的分界**：等宽 Text 永远做不出第 3 步。

### 6.6.3 常用键条（Client客户端终端的刚需）

软键盘打不出 Esc / Tab / Ctrl / 方向键——缺了这些，vim/htop 在手机上是**不可用**的，
不是「不好用」。所以键条不是锦上添花，是可用性的一部分。

- 键条：`Esc | Tab | Ctrl | Alt | ← ↑ ↓ →`
- **粘滞修饰键**（Termux 验证过的交互）：轻点 = 一次性、用过即清；长按 = 锁定
- 状态由**原生侧持有**（它才是翻译按键的人），通过 `modifiers` 事件同步给页面做高亮
- 特殊键的编码**走 vendored 的按键表**，并按 DECCKM/DECKPAM 决定方向键用 `CSI` 还是 `SS3`
  ——手写一张表迟早会和终端模式脱节

> 实测：`sleep 30` 运行中点 Ctrl（高亮）→ 按 `c` → 终端回显 `^C`，sleep 被中断；
> 点 `↑` → 调出上一条命令。**这两条就是「手机能操作终端」的最小充分证据。**

### 6.6.4 触控滚动：**交给 tmux 滚**

联调时挖到一个反直觉但关键的事实：

> **tmux attach 会把终端切到备用屏**（标准行为，为的是 detach 时还原用户原来的屏幕）。
> 所以用 tmux 时，**本地回滚缓冲永远是 0**。

这不是缺陷，而是 §5.1 职责边界在滚动上的直接体现：**屏幕归 tmux 管，滚动也就归它管**。
所以滚动手势按「谁能滚就让谁滚」分三层：

| 情况 | 做法 |
|---|---|
| 远端开着鼠标上报 | 发**滚轮事件**，让 tmux/程序自己滚（tmux 的 root 表绑了 `WheelUpPane` → copy-mode） |
| 有本地回滚缓冲（无 tmux） | 自己翻 |
| 备用屏且无鼠标上报（vim/less 默认态） | 发方向键 |

配套：daemon 建会话时显式 `set-option mouse on`——**不依赖用户的全局 tmux 配置**；
Client客户端只表达「向上/向下滚」，**编码交给模拟器**（它按协商好的 SGR/X10 生成）。

> 实测：手机上向下拖动 → tmux 状态栏出现 `[2/2]`（copy-mode 位置指示），屏幕滚到更早的内容。

**顺带修掉一个真 bug**：view 从没接 `screen.onWriteToPty`——模拟器生成的所有应答
（光标位置查询、鼠标事件…）**全被丢了**，远端会一直等不到应答。接上这条才算把双向链路补全。

### 6.6.5 点按 = 鼠标点击

单指点按（没越过滚动阈值）换算成**终端格坐标**发一次按下+抬起。远端开了鼠标上报时才有意义
——tmux 的鼠标选中、vim 的 `:set mouse=a` 都靠它。编码照旧交给模拟器。

> 实测：`tmux new-window` 开出第二个窗口，点状态栏上的 `0:zsh` → **窗口切过去了**。

至此终端控件的交互闭环：**点按=点击、拖动=滚动、键条=特殊键、软键盘=字符**——
四类输入各归其位，且都不需要按 CLI 定制。

### 6.6.6 切换智能体：差异化落地

「水源出问题，靠切换智能体机制解决」是 [overview.md](overview.md) 写的核心差异化，
现在落地了：

| 步 | 做什么 |
|---|---|
| 发现 | daemon 探测本机装了哪些 AI CLI（**只查可执行文件，不碰用户环境**），以 `agents` 快照帧下发 |
| 退位 | **Ctrl-C** 请当前智能体退位——内核行规程翻成 SIGINT，我们不需要知道跑的是什么 |
| 上朝 | 等它收尸后，在**同一个 tmux 会话**里敲入新智能体的命令 |

> 实测：手机上点「Claude Code」→ 渲染出 **Claude Code 的真实交互式 TUI**；
> tmux 状态栏的窗口名也变成它的版本号（`0:2.1.268`）——tmux 也察觉智能体换了。

**不认识 CLI 也能用**：终端本身是通用的，`agents` 只是便利清单。

顺手修掉两个真 bug（都因「首次观测必报」这个必要改动而暴露）：
`observeAgent` 原本只在状态**变化**时推，初始的「没有智能体」永远不报，
Client客户端不知道起点；补上首次必报后，初始报告又被当成「智能体已退出」弹了通知——
**通知只该在「由有变无」这个转换上发**。

三个踩到的坑（写下来免得重踩）：
- **Kuikly 事件回调的参数必须是 JSONObject**——传裸 String 会直接把 App 打崩
- **`inputType = TYPE_NULL` 下软键盘不发 `commitText`**，字符在 `unicodeChar` 里，两条路径都要走
- 自定义 View 要主动 `requestFocus()`，否则输入会跑到别处（我们的第一次尝试把 `vim` 打进了主机输入框）

## 7. 开源对照：直接能用什么、抄什么、别碰什么

> 2026-09-10 调研。**许可那栏决定我们能用多少**，别只看功能。

### 7.1 终端这条线（我们的主线）

| 项目 | 语言 | 许可 | 从它拿什么 |
|---|---|---|---|
| **pty4j**（JetBrains） | Java + JNA | **EPL-1.0** | **PC 侧伪终端，直接用**。Linux/macOS/Windows/FreeBSD 一套 API，Windows 走 WinPTY/ConPTY；Maven Central `org.jetbrains.pty4j:pty4j`；自带 `WinSize` 设终端尺寸。IntelliJ 的终端就是它 |
| **xterm.js**（`@xterm/xterm`） | TypeScript | **MIT** | **手机侧终端模拟器，直接用**（`KuiklyWebview` 加载）。注意老包名 `xterm` 已废弃。支持 curses、鼠标、Unicode/IME、VT 序列 |
| `@xterm/addon-fit` / `-webgl` / `-attach` | TS | MIT | 尺寸自适应 / GPU 渲染 / WS 直连。**`-fit` 是「尺寸由手机决定」的现成实现** |
| `@xterm/headless` + `-addon-serialize` | TS | MIT | 无 DOM 的终端状态机。**「不用 tmux 也能重绘」的正解**：Server服务端跑 headless 跟踪屏幕，重连时 serialize 给Client客户端还原 |
| **Termux `terminal-emulator` / `terminal-view`** | Java | **Apache-2.0** | 不想用 WebView 时的备选：Java 实现的 xterm 模拟器 + View，可直接嵌 Android App（源自 `jackpal/Android-Terminal-Emulator`）。注意 Termux 主仓是 GPLv3，但**这两个模块明确是 Apache-2.0 例外** |
| **ttyd** | C | MIT | **架构照抄对象**：PTY → WebSocket → xterm.js，和我们要做的事一模一样。CJK/IME 支持、`--check-origin` 等细节值得看 |
| **WeTTY** | Node | MIT | 同上，另一个实现参考 |
| GoTTY | Go | 未确认 | **反面教材**：不做窗口自适应，终端固定小窗，用户抱怨最多 |

### 7.2 远程桌面这条线（另一件事，别混）

| 项目 | 许可 | 从它拿什么 |
|---|---|---|
| **Apache Guacamole** | **Apache-2.0** | **架构最值得抄**。它和我们完全同构：`guacd` 把 RDP/VNC/SSH 统一翻译成 Guacamole 协议 → WebSocket → 浏览器。`guacamole-common-js` 是 Apache-2.0 的**完整 JS Client客户端，可复用**。这基本是「管道」这个定位的产品化样板 |
| **noVNC** | **MPL-2.0** | 浏览器里的 VNC Client客户端（RFB over WebSocket）。MPL 是**文件级** copyleft——可以集成进闭源项目，只要不改它的文件。移动浏览器可用 |
| websockify | LGPL-3.0 | VNC 的 TCP ↔ WebSocket 桥；若复用现成 VNC Server服务端就需要它 |
| **RustDesk** | **AGPL-3.0** | **学架构，别抄代码**：ID/rendezvous（hbbs）与中继（hbbr）分离、P2P 打洞优先、中继只见密文（E2E）。AGPL 有传染性，抄进闭源产品会出事 |

> Guacamole 的分层对我们尤其有参考价值：**Server服务端只做「协议 → 统一指令流」的翻译，Client客户端只做渲染**，
> 中间走 WebSocket。这正是 [scope-and-differentiation.md](scope-and-differentiation.md) 里「我们是管道」的工程化表达。

### 7.3 一句话选型

- **终端**：`pty4j`（PC）+ `@xterm/xterm` + `addon-fit`（手机）。两个都用现成的，我们只写搬运和适配。
- **重连重绘**：优先用 tmux；若要去掉 tmux 依赖，用 `@xterm/headless` + `serialize` 在Server服务端保屏
  （但我们的 daemon 是 JVM，跑不了 Node —— 所以 **Phase 1 继续用 tmux 是务实选择**）。
- **远程桌面**：远期照 Guacamole 的分层做；短期不碰 RustDesk（AGPL）。落地设计见
  [remote-desktop-design.md](remote-desktop-design.md)（含完整许可证矩阵）。

## ⚠️ tmux Client客户端必然占用备用屏（2026-09-26 实测并定案 ✓✓）

### 事实

daemon 起 PTY 的命令是 **`tmux -u new-session -A -s <会话>`** ✓（`terminal/PtySession.kt:87` ✓）。
**tmux Client客户端一 attach，就必然占用外层终端的【备用屏】** ✓ ——
而**备用屏按设计不保留回滚** ✓（真实终端亦然 ✓；vendored 模拟器里
`mAltBuffer = new TerminalBuffer(columns, rows, rows)` ✓ 就是"没有历史" ✓）。

### 两个后果

1. **app 自己那 1000 行回滚（`DEFAULT_TRANSCRIPT_ROWS` ✓）在 tmux 路径下用不上** ✓ ——
   **只有 tmux 不可用、daemon 直连裸 shell 时才生效** ✓（设计上没错 ✓，但要知道 ✓）；
2. **拖动滚动在备用屏下只发 UP/DOWN 方向键** ✓ ⇒ 在 shell 提示符下**毫无作用** ✗
   ⇒ 用户"翻不了历史" ✓。

### ⚠️ 不要试图用 `alternate-screen` 关掉它 ✗（实测无效 ✓）

那个选项管的是「**tmux 要不要把 pane 里应用的 smcup/rmcup 转发给外层终端**」✓，
**不是**「tmux Client客户端自己要不要用备用屏」✗ —— 后者是 tmux 的工作方式 ✓。
（我为此设过会话级 `alternate-screen off` ✓、重启过 daemon ✓、全新启动过 app ✓，**三次都无效** ✗。）

### 正确解法：给用户一个「历史」键 ✓✓（2026-09-26 已实现并验成 ✓）

按它发 **`Ctrl-B [`**（两个字节，`0x02 0x5b` ✓）⇒ tmux Client客户端从 **PTY（它的 stdin）**
读到前缀 ⇒ **进 copy-mode** ✓ ⇒ 方向键随后自然生效 ✓。

* **判据（文本级 ✓✓）**：`tmux display-message -p '#{pane_in_mode}'` 由 **0 变 1** ✓；
* **字节由原生侧产生** ✓（`AirTerminalRenderView` 的 `"enterCopyMode"` 分支 ✓）——
  **不让页面有机会给 PTY 塞任意字节** ✓；
* **⚠️ 刻意不做"拖动自动进 copy-mode"** ✗：app 无法可靠判断对面是不是 tmux ✓，
  在普通 shell 里自动发会注入 Ctrl-B（readline 的 backward-char ✓）+ 一个方括号 ✗
  ⇒ 用户会看到莫名其妙的行为 ✓。**交给用户按一下，风险为零** ✓。

### 以后若要做"自动" ✓

前提是**让 daemon 通过一个 prop 告诉 app「这台机器用的是 tmux」** ✓
（可复用 `AirTerminal` 那条现成的 prop 通道 ✓，例如 `overlayOpen` 就是这么加的 ✓）。
