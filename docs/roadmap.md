# AirControl 路线图

> **2026-09 重构版。** 本文重排过一次，原因与依据见 §4。
> 原稿保留在 [roadmap-review.md](roadmap-review.md) 与本文的 Git 历史里作对照。
>
> 上游：[overview.md](overview.md)、[scope-and-differentiation.md](scope-and-differentiation.md)、
> [architecture.md](architecture.md)、[protocol.md](protocol.md)、[setup-and-tools.md](setup-and-tools.md)

---

## 0. 状态标记（先读这个）

**这份文档里每一条交付都必须带状态。**

上一版没有状态，于是同一个名字下面分不清「计划要做」「正在做」「已经做完」——
**文档偏差就是这么攒出来的**：一份设计文档写着某个机制，读者无法判断它到底存不存在。

| 标记 | 含义 |
|---|---|
| ✅ | **已完成**，且在跑 |
| 🟡 | **部分完成**——缺什么写在「说明」列 |
| ⬜ | **未开始** |
| ⚠️ | **已完成，但与定位有偏差**——去 §4 看怎么处理 |
| 🔁 | **需要重做 / 重构** |

---

## 1. 我们是什么（讨论定稿）

> **AirControl 是 AI 时代的远程操作应用。**
> 手机是操作端，连接**你的**个人电脑或云服务器；AI 是执行者。
> 本应用**不做 agent**，但**能用所有 CLI agent**。

### 1.1 要解决什么问题

**AI 有智能，但没有身体。** 手机上尤其明显——两个缺陷：

| 缺陷 | 具体 | 补它的东西 |
|---|---|---|
| **动不了** | 不能执行命令、调用不了其他应用、没有文件夹 | **终端模式** |
| **看不见** | 写完 PPT / 网页 / 排版，看不到渲染出来是什么样 | **屏幕模式** |

**「看不见」比「动不了」更要命**：AI 干活是靠看的——写完要跑一下看报错、
做完要渲染出来看效果。**看不到结果就没法自我修正**，只能盲写、交给人、
人发现不对再让它改，来回几轮全耗在"看不见"上。

### 1.2 和「云端 agent」方案的区别

同类产品多在云端开一台机器让 AI 干活。两条差别，都不是性能问题：

1. **要经过厂商的服务器**——代码、文档、数据都要过它那儿
2. **绑定它自己的 agent**——用了它就只能在那套里选

**我们连接用户自己的机器**（自有的，或他自己租的），不经过我们任何服务器。

### 1.3 三条红线（不可违背）

判断标准一句话：**这件事的决定权在 CLI（水源）还是在管道？**

| 红线 | 含义 |
|---|---|
| **管道与水源** | 绝不自己造 Agent。水源出问题靠**切换智能体**解决 |
| **Vibe 化操作** | 去 SSH 化。手机上是按钮和列表，不是命令行记忆 |
| **知情即控制** | 只统计链路流量并如实展示，不做自作聪明的后台限流 |

**于是一切功能取舍都变成一句话**：
> **它补的是「动不了」还是「看不见」？都不是就别加。**

### 1.4 信息架构：连接即目录

```
连接（一个 IP / 一台机器）        ← 顶层，像一个「目录」
  ├─ 会话 A                      ← 一个 tmux 会话，里面跑一个 CLI
  ├─ 会话 B                      ← 另一个，互不影响
  └─ 会话 C                      ← 可折叠
```

- **一个会话 = 一个 tmux 会话 = 一个 CLI 进程**
- **切换智能体 = 选一套配置，新开一个会话**。快捷方式启动时自动新建 tmux 会话，
  并 `send-keys` 发送别名（如 `airctl-claude-ds`），别名展开成「用那套配置启动 claude」
- **并行是特性**：一个会话跑 claude、另一个跑 codex，互不影响

> ⚠️ 这**不是**「同一会话里热切换智能体」——那是旧文档的描述错误，已改。

---

## 2. 已完成（事实清点）

### 术语与协议版本

**这些 AI CLI 统称「智能体」(agent)，不再叫「大脑」。** 三条理由：

1. **它就是行业与协议的名字** —— ACP = *Agent* Client Protocol，线上词汇就是 `agent`。
2. **"大脑"暗示它是我们的东西**，可它其实是**第三方的 CLI**；
   那恰好模糊了红线（另一端应用能力不触碰）—— 它是另一个程序，不是我们的一部分。
3. 「安装和配置 AI 工具」页面已经在用"AI 工具"说这些程序，"大脑"是第四种说法。

两处例外，都是有意的：`AcpClient`（按协议**我们是 Client**、对面才是 Agent，
叫 `AcpAgent` 会和 `AcpAgentInfo` 撞概念）；`切换智能体`（那个操作确实是"换上另一个"，
与「打开」＝再开一个相对）。

**协议版本：2。** 线上类型随之改名（`brains`/`open_brain`/`brain_state` →
`agents`/`open_agent`/`agent_state`），所以 `MIN_SUPPORTED_CLIENT_PROTOCOL` 也升到 2：
**协议 1 的旧 App 会被明确拒绝**（`E_CLIENT_TOO_OLD`，提示升级），
而不是静默收不到那三条消息 —— 后者表现成"列表空了、点了没反应"，最难查。
`ProtocolMirrorTest` 里有一条守卫断言两侧版本必须能对上（漏升一侧会让**每台手机**都被拒）。

**这些已经从各 Phase 里移除。** 原稿把它们散在计划表里，
既看不出进度，也会让后来的人重复规划同一件事。

| 能力 | 状态 | 实现位置 / 说明 |
|---|---|---|
| 真实终端流（PTY 字节流 + 手机端模拟器） | ✅ | `AirTerminalRenderView` + `vendor/termux-terminal-emulator`。⚠️ **不是 xterm.js**，见 §4.1 |
| 终端直接输入（IME 直连） | ✅ | `onCreateInputConnection`；文字直连 PTY，**不需要自建输入框** |
| 终端点按定位光标 | ✅ | `sendMouseClick`，走 tmux mouse 模式 |
| 终端字号自适应当前屏宽 | ✅ | 按目标列数反推字号再夹上下限 |
| 终端尺寸自适应（本地缓冲 + 上报 PTY） | ✅ | 实测 `stty size` 得到 `19 40` |
| 屏幕模式（看电脑画面） | ✅ | `AirScreenRenderView`，**JPEG** 编码。⚠️ 不是 WebP，见 §4.1 |
| 截图模式 | ✅ | 「现在截屏」 |
| 多会话（一机多智能体） | ✅ | 每个会话一个 tmux 会话，跑一个 CLI；**切换智能体 = 选配置新开会话**，见 §1.4 |
| 审批转达（结构化） | 🟡 | 只有 **Claude Code hooks** 这一条；Codex `app-server` 未做 |
| 审批转达（按键注入兜底） | ✅ | PTY 兜底不变量——任何 CLI 都不会弱于今天 |
| 通知（"智能体在等你批准" / "智能体退出"） | ✅ | `Notify.kt` |
| 断线重连 + 前台保活 | ✅ | 世代号 + 就绪顺序 + adopt 现有会话流 |
| 配对（扫码 / 连接串 / 手动填入） | ✅ | 三种入口都在 |
| 多设备管理 | ✅ | 会话列表 + 抽屉 |
| 心跳 | ✅ | |
| 安全加固 | ✅ | 节流阶梯、hook token、配对门、设备令牌 SHA-256、输入清理、尺寸夹取、连接数上限、发布后附件核对 |
| 执行端一键安装 | ✅ | `install.sh`——含**便携 JRE 自动准备**、多源回退、SHA-256 校验 |
| 手机端安装 | ✅ | APK 侧载 + App 内更新提示 |
| 发布流程 | ✅ | `scripts/release.sh` → `scripts/publish-public.sh`；GitHub + Gitee 双发；CI 也在 |
| 给 AI 的安装说明书 | ✅ | `aircontrol-skill.md` |
| 安装与工具管理的**设计** | ✅ | [setup-and-tools.md](setup-and-tools.md) |
| **AI CLI 档案管理** | ✅ | `~/.aircontrol/ai-auth/`；按五个 CLI 各自的原生格式生成配置 |
| **别名生成 + shell 配置写入** | ✅ | 五段式 `airctl-<工具>-<提供商>-<模型>-<权限>`；写 `.zshrc` 有备份/幂等/原子写 |
| **服务端本地配置界面** | ✅ | `daemon setup`（终端交互式，无桌面也能用） |
| **手机端：设备行「+」→ 别名列表 → 点一下启动** | ✅ | 端到端实测：真 Claude Code 起来、`bypass permissions on` |
| **便携 JRE（含国内镜像）** | ✅ | Linux + macOS 都自动准备；镜像比官方快 40 倍 |
| **Windows 执行端** | ✅ | 四平台产物齐全（Windows x64 + macOS Intel 都有了）。**无 tmux 时 `/term` 降级为登录 PowerShell**，已在真 Windows 10 22H2 上实测：握手 101、回显 `PS C:\Users\…>`、且**用户自己的 profile 被加载**（所以别名机制在 Windows 上有效） |
| **CI 构建 + 本地自动降级** | ✅ | `release.sh` 默认**派发 CI 构建**，CI 不可用时自动转本地。降级只在「CI 根本没跑起来」时发生，**CI 真失败不降级**（否则会咽掉原因、发出未经 CI 验证的产物）。本地能出全四平台（macOS 另一个架构靠 `clang -arch` 交叉编） |
| **打包命名与打包规则收敛到一份实现** | ✅ | `scripts/pack-daemon.sh`，CI 与本地都调它 |
| **没有 tmux 就帮你装** | ✅ | `TmuxInstaller`。**下载官方构建**（`tmux/tmux-builds`，tmux 组织自己发的静态二进制），解压到 `~/.aircontrol/bin/` —— **不用 sudo、不用包管理器、不需要交互**。入口在 `daemon setup [4]` / `daemon deps install`，**绝不从 `/ws` 触发**（那是"给配对设备开装软件的口子"） |
| **官方 tmux 构建随包发** | ✅ | 见 `docs/distribution.md` §2.5。GitHub 在国内时通时断（实测一台 30 秒只拉到 78% 就断、另一台直接连不上），所以**发版时**由 CI 拉下来塞进包里 —— 用户装 tmux **完全不需要网络**，完整性也顺带被 `SHA-256SUMS` 覆盖 |
| **tmux 会话配置为手机而设** | ✅ | 收敛成一处 `configureSession`，并加了 `history-limit 50000`（tmux 默认才 2000 行，手机上翻两下就到底）。**只动会话级选项** —— 用户的 tmux 会话和我们共用同一个 server，动全局会波及他自己；有测试盯着这条边界 |
| **Windows 真机端到端** | ✅ | 模拟器经**局域网**连上 Windows 执行端，手机敲 `whoami` / `hostname` 在 Windows 上真的执行并回显；PowerShell **加载了用户自己的 profile**（说明别名机制在 Windows 上有效） |
| **CI 四平台全绿** | ✅ | `控制端 Android` + 四个服务端平台全部通过；产物里 tmux 的架构逐个核过 | 
| **Windows 输出的编码** | ✅ | 重定向（ssh / `> log.txt` / 服务）时切 UTF-8，交互式控制台不动。见 `docs/device-debugging.md` §5.1 |
| **结构化（ACP）会话端到端** | ✅ | 手机发一句 → 真 opencode 逐块回答 → 手机上渲染出来。真机截图验过（含实时上下文条 `9%（19696/200000）`）。四平台无关：ACP 不占 tmux |
| **转录视图** | ✅ | 事件流滚动 + **自动跟到最新**（截图验过：长回答停在了结尾） + 工具卡片**就地合并**（一串 `tool_call_update` 收成一张，状态跟着变「跑完了」） + 命令面板（opencode 报 89 个，可筛选） |
| **ACP 审批接到手机批准按钮** | ✅ | 复用**已有**审批卡，手机端一行没改。可选 `alwaysOnly`（agent 只给"以后都允许/拒绝"时）——**后果写在按钮上**（「永久允许」），不能只写在正文里 |
| **ACP 审批：真 agent + 真人点按（实测）** | ✅ | 用 opencode（配 `permission.bash=ask`）真的触发了一次 `session/request_permission`。daemon 侧日志 `ACP 审批：…（选项 [allow_once, allow_always, reject_once]）`；手机上渲染出完整卡片：标题「智能体请求批准：echo approve-demo-ok」、**完整命令不截断**、「拒绝 / 批准」两个按钮（**写的是「批准」而不是「永久允许」** —— 因为对端给了 `allow_once`，`alwaysOnly` 逻辑判断正确）、状态点「待你处理」。**点了「批准」之后命令真的执行了**：`agent_message_chunk：approve-demo-ok`。 |
| **实测矩阵：哪些 CLI 真支持 ACP** | ✅ | 4 个握手成功（gemini / qwen / opencode / cline），claude 退出码 1、codex 无 ACP。**「`--help` 里有参数」不算证据**，`AgentCatalog` 填 `acpArgs` 必须有实测证据（测试强制） |
| **宿主输入注入（屏幕上能点能打）** | ✅ | macOS 走 JNA CoreGraphics；坐标**归一化 0..1**（消掉两次缩放）；打字用 Unicode 注入（不受宿主键盘布局影响）。Windows/Linux 明确返回"不支持 + 原因" |
| **发版预演（第一次真按"里程碑先 dry-run"跑）** | ✅ | `release.sh 0.1.48 --dry-run`：四平台包 + APK 全出，三个该带 tmux 的包各带对的架构（Windows 无官方构建，按设计为 0），`SHA-256SUMS` 5 条且 `shasum -a 256 -c` 全过。**预演本身抓到两个静默失败**（见 §4.2 第 17 条）—— 这就是这条规矩的价值 |
| **三份线协议副本的防漂移** | ✅ | `ProtocolMirrorTest`（声明）+ `ProtocolRoundTripTest`（**逐类型真编真解**）+ 版本一致性守卫。前者发现不了"声明一致但编解码对不上" |

---

## 3. 后续阶段（重排）

**这次重排的三条规则**：

1. **已做完的从表里拿掉** → 进 §2
2. **原计划排在前面、但至今没做的，移到后面**——它们曾挡住真正卡住用户的东西
3. **判断优先级只问一句**：**没有它，用户能不能用起来？**

### Phase A — 让用户能自己用起来 ✅ **已完成**

**为什么排第一**：技术链路早就能跑，但**门槛在用户那边**——
不会装 AI CLI、不会配 API Key，就用不上。前面的技术工作全白做。

| 交付 | 状态 | 位置 / 说明 |
|---|---|---|
| shell 配置的安全读写（标记块 / 幂等 / 备份 / 原子写） | ✅ | `daemon/setup/ShellConfig.kt`；26 个单测 + 真实 `.zshrc` 副本验收 |
| 验证每个 CLI 属 A 类还是 B 类 | ✅ | **五个全是 A 类**（claude/codex/opencode/cline/dsh），见 setup-and-tools.md §3.4 |
| `~/.aircontrol/ai-auth/` 档案管理 | ✅ | `daemon/setup/AiProfile.kt`；按各 CLI 原生格式生成 |
| 别名生成（五段式） | ✅ | 同上，`aliasLine` 是唯一出口 |
| 执行端接口：终端检测 / 列档案（**只读**） | ✅ | 协议 `list_terminals` / `list_ai_profiles` |
| **服务端本地写入门面** | ✅ | `daemon/setup/AiSetup.kt`；**写操作只在本地**，接进协议的本应该是最初的错误设计 |
| 服务端本地配置界面 | ✅ | `daemon setup`（终端交互式；无桌面也能用） |
| 手机 App：抽屉设备行的「+」+ 别名列表 | ✅ | 点一下就启动 |
| Windows 启动方式（PowerShell 探测） | ✅ | profile 路径按候选探测；**cmd 靠注册表，明确不做** |
| `install.sh` 补 macOS 便携 JRE | ✅ | 两个平台都自动准备 |
| 便携 JRE 走国内镜像 | ✅ | 顺带实测发现的：官方 ~54 KB/s vs 清华 ~2.1 MB/s，**差 40 倍** |
| 前端 computer use 实测 | ✅ | 模拟器上真点通：`+` → 别名 → 真 Claude Code 起来（`bypass permissions on`） |

**测试**：185 个单测 + 端到端实测（模拟器 + 真 tmux + 真 CLI）。

> **本阶段最值得记的两条**：
> 1. **「编译通过 ≠ 装机验证」**——改完 app 代码只跑了编译检查，
>    模拟器上还是旧包，表现为"服务端明明发了、界面就是空的"。
> 2. **tap 坐标靠肉眼估会偏**——别名行实际可点范围 y 395-500，
>    按截图估的 355 一直在空白处。最后靠**加调试背景色**才定位到。

### Phase B — 把「声称了但没做」的补上或改掉

**为什么单独列**：这些是对外说过的话，不能一直悬着。
**要么实现，要么改掉措辞——二选一，不要挂着。**

| 交付 | 状态 | 说明 |
|---|---|---|
| ~~「同一会话热切换智能体」~~ | ✅ | **已改判**：那是文档描述错误，不是未实现。真实设计是**一机多智能体**，见 §1.4 / §4.1 |
| **受管子进程 + JSON-RPC 通用核心**（B 的前置） | ✅ | `daemon/.../agent/`（`AgentProcess` + `JsonRpcPeer`）。**同一套核心同时带起 ACP 与 codex 两种真实协议**（测试里真握手验过，不是纸面主张）。设计 + 三张对照表见 [structured-agents.md](structured-agents.md) |
| Codex `app-server` 接入（L2 的另一半） | ⬜ | 现在只有 Claude hooks。**通用核心已就位**，增量主要是适配器 |
| **ACP 接入（L1）** | ✅ | 会话驱动（`AcpSession` / `AcpClient`）、`session/request_permission` **接到手机那个批准按钮**（复用已有审批卡，手机端一行没改）、转录视图（事件流滚动 + 自动跟到最新）、命令面板、成本/上下文条。**实测矩阵**（4 个 agent 握手 + 真 opencode 跑通完整一轮）见 [structured-agents.md](structured-agents.md) §10。<br>⚠️ **仍有缺口**：真 agent 默认策略不弹权限请求，所以"真人点一下批准"目前只有假 agent 的 E2E 覆盖，**没有真 agent 的现场证据** |
| L3 结构化输出（只读） | ⬜ | 无审批通道，只能读。`claude --output-format stream-json` 的 `result` 里**自带 token/成本** —— 顺带能交付 Phase C 的成本透明 |

> ⚠️ **协议版本升到 2**（见 §「术语与协议版本」）。重命名了三个线上类型
> （`brains`/`open_brain`/`brain_state` → `agents`/`open_agent`/`agent_state`），
> 所以 `MIN_SUPPORTED_CLIENT_PROTOCOL` 也升到 2 —— **协议 1 的旧 App 会被明确拒绝**
> （`E_CLIENT_TOO_OLD`，提示升级），而不是静默收不到那三条消息。

> **B 的关键是那条通用核心，而不是某一个协议。** 先做原型验过才敢定：
> 同一份代码同时吃下两种形状不同的真实协议，且协议差异只出现在各约 30 行的适配器里。
> **不做成每来一个 CLI 就特判一次** —— 那就不叫管道了。

### Phase C — 感知与透明

| 交付 | 状态 |
|---|---|
| 成本 / token 透明 | 🟡 | **结构化那条路已经有了**：`usage_update` → 手机上的上下文占用条与成本（拿不到就**不显示**，不显示 0）。终端/hooks 那条路还拿不到 |
| 流量透明化 | ⬜ |
| 离线推送（FCM / APNs） | ⬜ |

### Phase D — 体验增强

**三个视图的定位（定了，别再摇摆）**：

| 视图 | 定位 | 要什么 | **明确不要** |
|---|---|---|---|
| **终端** | **SSH 体感** | IME 直连（已有）、点按定位光标（已有）、字号/尺寸自适应（已有） | ❌ 富媒体输入、❌ 自建新终端 |
| **屏幕** | **最小远程桌面**：看得见 + 点得动 + 打得出字 | 点击注入（已有）、Unicode 文字注入（已有） | ❌ 拖拽 / 多指手势 / 窗口管理 / 剪贴板同步 |
| **转录** | **结构化 agent 的客户端**：像终端一样滚动的事件流 + 可点的审批 + 多媒体输入 | 事件流（已有）、自动跟到最新（已有）、点按批准（已有）、命令面板（已有）、成本/上下文条（已有）、**传图（待做）** | ❌ 复刻 CLI 自己的 TUI、❌ 自造协议 |

> **转录视图与终端是两条路，不是两个皮肤**：终端是"CLI 原样的界面 + 按键注入"，
> 转录是"事件流 + 可点的审批"。同一个 CLI 只能走其中一条 —— ACP 的进程是我们按协议
> 自己起的，**根本不在 tmux 里**。所以切到转录时终端那边不会有内容，这不是缺陷。
> 能力级降级：CLI 有已验证的 ACP 接入就走转录，没有就回落到终端，**两者都不减弱**
> 「任意 AI CLI 都能被手机指挥」这条承诺。带 ✦ 的芯片就是"这个走转录"。

> **为什么终端不做成富媒体**：终端是**标准接口**，所有 CLI/TUI 都对着它写；
> 自造富媒体终端 = 重新实现一整套转义序列与终端语义，工程量巨大且仍不如 xterm/tmux。
> 我们的差异化在「手机当屏幕和键盘」+ 结构化层，不在终端本身。
>
> **那"传文件 / 拍照"放哪**：放**结构化层**。上游协议自己就定义了 ——
> ACP 的 `promptCapabilities` 里就有 `image` / `audio` / `embeddedContext`
>（实测 gemini 三项都报 `true`）。所以那是**结构化 prompt 的输入类型**，
> 不是往终端里塞；而且它天然带能力协商，agent 不支持就不显示。

| 交付 | 状态 | 说明 |
|---|---|---|
| `@` 文件模糊搜索 | ⬜ | codex `app-server` **自带 `FuzzyFileSearch`**，接上就有 |
| 远程文件管理 + 在线编辑器 | ⬜ | |
| 屏幕编码阶梯完善 | 🟡 | 已有可协商基础（`caps=jpeg,webp,raw`）；WebP 未接，见 §4.1 |
| **屏幕输入注入：点击**（点哪点哪） | ⬜ | daemon 侧平台原生：macOS `CGEvent` / Windows `SendInput`。**坐标必须归一化到采集帧再传** —— 采集缩过一次、客户端又缩一次，传绝对像素必然错位 |
| **屏幕输入注入：Unicode 文字** | ⬜ | 用「Unicode 文字注入」原语（macOS `CGEventKeyboardSetUnicodeString` / Windows `KEYEVENTF_UNICODE`），**不是模拟按键序列** —— 否则中文打不出、非美式键盘全错 |
| **注入能力的权限与上报** | ⬜ | ⚠️ macOS 注入输入要**辅助功能权限**，与屏幕录制**不是同一个 TCC**。没授权时 `click` 能力报 `false`、UI 隐藏，而不是点了没反应（`integration-strategy.md` §4「能力必须可见」） |

### Phase E — 分发生态

| 交付 | 状态 |
|---|---|
| iOS 客户端 | ⬜ |
| 鸿蒙适配 | ⬜ |
| jpackage 打包 | ⬜ |
| Syncthing 同步引导 | ⬜ |

---

## 4. 重构与偏差

**这一节记的是「已实现的东西」与「我们的定位」之间的明面或潜在偏差。**
它们不是 bug，是**方向性的账**——不记下来，下次还会有人重新踩一遍。

### 4.1 声称与实现不符

| # | 声称 | 实际 | 处理 |
|---|---|---|---|
| **1** | **「同一会话里热切换智能体」**<br>（曾在 `feature-requirements.md:181`、`scope-and-differentiation.md`、`integration-strategy.md` 三处出现） | **是文档描述错了，不是代码没实现。** 真实设计是**一机多智能体**：每个会话对应一个 tmux 会话、跑一个 CLI；**切换智能体 = 选一套配置新开一个会话**。客户端注释写的本来就是「一机多智能体」 | ✅ **三处文档已改。** **不需要「实现热切换」**——多开才是设计；热切换会中断当前任务，反而更差 |
| 2 | **「远程桌面 WebP 单帧流」**<br>`roadmap-review.md:91` | 实际用 **JPEG**。`remote-desktop-design.md:113-116` **已解释原因**：WebP 在 JDK 里没有，要引 libwebp 的 JNI 原生依赖，所以改成可协商的编码阶梯 | ✅ **不是偏差**——设计文档已记录决策。**只需把那张汇总表同步过来** |
| 3 | **「Kuikly WebView + xterm.js 终端验证」**<br>`roadmap.md` Phase 0 | 实际用 `vendor/termux-terminal-emulator`；`app-client.md:49` 明写「**不用 xterm.js，已否决**」 | ✅ **不是偏差**——那是 Phase 0 的历史记录。**但措辞容易误读**，上面已加说明 |

> **这里有个教训值得留在文档里**：
> 第 2、3 条一开始被误判成"偏差"，实际是**设计文档早就说明了**，
> **只是汇总表没同步**。**汇总表与明细文档脱节，会制造假偏差。**

### 4.2 不足（已知，还没做）

| # | 不足 | 影响 |
|---|---|---|
| 1 | **Windows 上写别名这条路不通** | Windows 没有 `.zshrc`（原生是 PowerShell profile；装了 Git Bash 才有 `.bashrc`）。**Phase A 要抽象成"启动方式"** <br>→ 已部分落地：`ShellConfig` 已支持 PowerShell profile（pwsh 7 与 Windows PowerShell 5.1 是**两个不同文件**，候选表按此区分）。**剩下**：真 Windows 上端到端走一遍"写别名 → 快速启动" |
| 2 | ~~**tmux 在 Windows 上也没有**~~ **已做** | **降级方案已实现并真机实测**：无 tmux 时 `/term` 开一个登录 Shell（按平台选 pwsh/PowerShell/cmd），原始字节照常投屏。**代价**：无断线保持。另注：手机端"实时画面"依赖 tmux 的 `capture-pane`，**在 Windows 上不可用**，`pushLoop` 会明确报 E004 而不是静默崩 |
| 2.1 | **cmd 没有标准启动脚本** | zsh/bash/fish/pwsh 都有配置文件，**cmd 靠注册表 `AutoRun`**。改注册表比改文本文件危险得多，**待验证前不要动**。所以降级时**优先 PowerShell**，cmd 只是最后的保底 |
| 2.2 | **`onPath` 拼 PATHEXT 的坑** | 名字已带扩展名时不能再拼后缀，否则 `powershell.exe` → `powershell.exe.EXE` 永远找不到，**静默掉到 cmd**（cmd 不读 PS profile ⇒ 别名全失效，且不报错）。已修 + 回归测试。**教训：单元测试测不到它，因为 `onPath` 是被注入替代的 —— 只能真在 Windows 上连一次 `/term` 看回显的横幅** |
| 3 | **执行端可能在无桌面环境** | 云主机（Sealos / 轻量云）弹不出窗口。所以**界面入口只能放手机 App** |
| 4 | **`latest.json` 缺 `linux` 字段** | 只有 `android` / `macos`，但 Release 里明明有 Linux 包 |
| 5 | **`distribution.md` 不在 `docs/README.md` 索引里** | 文档导航漏项 |
| 6 | **`publish-public.sh` 写死「项目不开源」** | 三处（:307 / :321 / :371）。开源与否未定，先挂着 |
| 7 | ~~架构/部署文档的安装域名与实际不符~~ **已修** | 原写 `aircontrol.dev`（域名不存在）。已改成本地实际地址：公开仓（Gitee 国内直连 / GitHub 镜像）——**暂时没有网站** |
| 8 | ~~**平台包不全**~~ **已修** | 原状：只有 macOS arm64 与 Linux x64，macOS Intel 没有，Windows 借用 Linux 包。现在**四个平台都真出**：`macos-min11-arm64` / `macos-min11-x64` / `linux-x64` / `windows-x64`，命名与打包收敛到 `scripts/pack-daemon.sh` |
| 9 | **CI 从来没跑过，直到 0.1.47 周期** | 第一次跑立刻暴露两处：① `macos-13` 这个 runner 标签**2025-12-04 就被 GitHub 下线了**，表现是 job **永远排队**（不是报错）；已改 `macos-15-intel`。② CI 与本地拼的包名**不一致**（`macos-arm64-…` vs `macos-min11-arm64-…`），于是文档与线上产物对不上。**教训：配了 CI 不等于 CI 是好的 —— 没跑过的流水线等于没有** |
| 10 | **`macos-x64` 将来可能彻底没了** | GitHub 公告：Apple 已停 x86_64，**macOS 15 runner 退役后（2027 秋）不再提供 Intel runner**。届时 Intel 包只能靠本地 `clang -arch x86_64` 交叉编（已验证可行） |
| 11 | **国内镜像不能在 CI 上用**（插件的） | `app/settings.gradle.kts` 里那几行国内镜像是给**本机代理**准备的（代理劫持 `repo.maven.apache.org` / `dl.google.com` 的 TLS）。CI 上没代理，把它们排在官方仓库前面会让 **KSP 插件解析失败**（实测）。已改成：`pluginManagement` 在 CI 上只用官方仓库 |
| 12 | **但腾讯镜像必须留着**（依赖的） | **Kuikly 的包只在腾讯镜像上有**：`com.tencent.kuikly-open:core` 在腾讯 nexus 是 200，在 Maven Central / Google / 阿里云全是 404。去掉它 Android 就编不出来。所以两个块要**分开对待** —— 这是同一份文件里两个相反的结论，别再"统一"掉 |
| 19 | **配对扫码很可能撞同一个致命时序坑（未验证）** | 传图那条路实测崩过：在 **Activity 的结果回调**那条调用栈上碰任何 Kuikly API（**连 `setTimeout` 都算**）会 `Assertion failed` 直接 FATAL（栈顶 `BridgeManager.setTimeout`）。而扫码走的是**完全一样的形状**：`registerForActivityResult` → `ScanBridge.deliver` → Kuikly 回调里 `setTimeout(pagerId, 0)`（`ConsolePage` 内）。<br>对照：`DeepLink` 也是平台回调进 Kuikly，但它从 **`onNewIntent`** 来（Activity 已完全 resumed），那条路是好的 —— 差别就在"**ActivityResult 回调**"这个窗口。<br>→ **配对是首次使用就要走的路**。三条连接方式里还有 IP / 连接串兜着，所以坏了也不至于用不了，但值得优先查证。**修法与传图相同**：平台侧只存结果，Kuikly 侧用自己的 `setTimeout` 轮询去取。<br>⚠️ **本轮没改**：模拟器没有摄像头、扫不了真二维码，改了也验不了 —— 宁可不改，也不动首次使用的路径。 |
| 18 | **`promptCapabilities.image` 是 agent 说的，不是它的模型能做到的** | 实测把一张带文字的截图发给 opencode：**管道全通**（daemon 侧日志 `（附 1 张图）`，无报错），但它回的是「I can't read images — this model doesn't support image input」，并建议我自己去 OCR。也就是说它握手时报的 `image: true` 只代表**它会接受 image 块**，不代表**背后的模型看得懂**。<br>→ 这**不是我们这端的问题**（管道把图送到了，对端也确认收到了），但界面上那个「图片」按钮的能力门控**只是必要条件、不是充分条件**。目前不做预检（握手不提供"模型能不能看图"这个信息）；对端的原话会照实进转录，用户看得到真相 |
| 17 | ~~**发版脚本两处静默失败**~~ **已修**（第一次真跑预演抓到） | ① 不带 `--app` 时 `shasum ./*.zip ./*.apk` 的 `./*.apk` **不展开**，字面量喂给 shasum → 退出码 1 → 配上 `set -e` 就是**脚本静默死掉**（停在"生成 SHA-256"后面一个字不说，stderr 还被 `2>/dev/null` 吞了），而 `SHA-256SUMS` 已写了一半。② 有包没捎上 tmux 时，收尾只有一句"产物在 build/release"——而 `distribution.md` §2.5 承诺"装 tmux 完全不需要网络"。现在：只算实际存在的文件且**条数对不上就报错**；tmux 查版本号**重试 3 次**，缺失时命令行显眼警告 + `release.sh` **末尾**再汇总。**教训：这类问题不是"编译不过"，是"产物少了点东西却不出声"，只有真跑一次发版流程才暴露** |
| 16 | ~~**`CHANGELOG.md` 有结构性漂移**~~ **已修** | 已整平成**降序**（约定写进前言）、合并同版本的两条、**补写了缺失的 `0.1.46` / `0.1.47`**（那两版已发出，Release 说明一直是占位文本）、`0.1.48` 也写了。验收：`0.1.0 → 0.1.48` 连续无缺（49 个版本节），并用 `publish-public.sh` 里**同一段 awk** 试切过 `0.1.47`/`0.1.48`。另：把过期的 `## [未发布]`（三项里两项已做）改成「计划中」只留真正没做的 |
| 14 | ~~**「真人点一下批准」没有真 agent 的现场证据**~~ **已补上** | 用 opencode **真的弹出了一次权限请求**并**真人点了批准/看过卡片**，全链路实测通过（见 §2 那一行）。**做法**（下次验不用再摸索）：在一个临时项目目录里放 `opencode.json`，内容 `{"permission": {"bash": "ask"}}`，再用环境变量 `OPENCODE_CONFIG=<那个文件>` 起 daemon —— **不碰用户自己的 opencode 配置**。`permission` 的取值是 `ask` / `allow` / `deny`（对着 opencode 的 config schema 抄的）。⚠️ 拒绝那条路**没有**真机证据（第二次发提示时 App 被切到后台了），只有假 agent 的 E2E（断言 `reject_once` 真的到达对端） |
| 15 | **转录计数曾经看起来对不上**（已澄清） | 我曾拿 logcat 的原始事件条数（161）跟界面计数（140）对比，怀疑合并过宽。**那个对比本身是错的**：那几轮没在跑之前 `adb logcat -c`，原始条数是**跨轮累积**的，两者不可比。合并规则本身有测试（同 id 就地更新、不同 id 各留一张、标题不被抹掉）。**教训：要判断"合并对不对"该写确定性测试，不是数日志** |
| 13 | **打包绝不能就地改共享的 `installDist`** | 实测：`bundle_tmux` 曾把当前平台的 tmux 写进共享目录，于是打**任何**平台的包都会带上它 —— 一个 macos-arm64 包里躺着 `tmux-3.7c-linux-x86_64.tar.gz`。已改成所有平台一律先暂存，并加了平台一致性自检 |

### 4.3 待决策

| # | 事项 | 现状 |
|---|---|---|
| 1 | ~~「热切换智能体」实现还是改说法~~ | ✅ **已定**：是文档描述错误，三处已改成一机多智能体，不需要实现热切换 |
| 2 | 权限模式除 `auto` 外还有哪些 | 目前只定义了 `auto`（完全权限） |
| 3 | `auto` 是不是默认值 | 若默认，界面首次进入要明确提示 |
| 4 | dsh 的配置指定方式 | 未查到官方约定 |
| 5 | 开源与否 / 收费方式 | 明确说**先不谈** |
| 6 | ~~Windows 上没有 tmux，会话保持怎么办~~ | ✅ **已定：接受降级**。查证结论：**官方 tmux 不支持 Windows** —— 它自己的 README 明写 "runs on OpenBSD, FreeBSD, NetBSD, Linux, macOS and Solaris"，官方构建也只有 linux/macos；上游那个 Cygwin 支持的 PR 被关且未合并。旁路都各有代价：Cygwin/MSYS2 的 tmux 跑在 POSIX 层、**看到的是 MSYS2 进程而不是原生 Windows 程序**；WSL 的 tmux 完整但驱动的是 Linux；`psmux`（原生 Rust，★3.5k）宣称 tmux 兼容但属第三方、兼容度未实测。自己做会话保持可行（`PtySession` + 我们自己的 `TerminalScreen` 都在），但要把屏幕权威从 tmux 移到自己身上。**当前决定：不值得，先接受降级** |

---

## 5. Non-Goals

1. **不自建 Agent / 不造水源**——只做管道。
2. **不做后台限流**——流量只透明展示，控制权在用户。
3. **不为移动端私增上游协议之外的 RPC**；各 CLI 适配锁定已验证版本 tag。
4. **不在手机端存 AI 服务密钥**——API Key 只配在执行端。
5. **不搞异构 UI**——纯 Kuikly Kotlin DSL。
6. **不卖云服务器、不做数据中继**——「不经过第三方」这条定位的底线。
7. **不替用户选 AI CLI / 模型 / 服务商**——那是用户的决定，我们只负责装。
8. **多端工作区同步不阻塞 MVP**——远期优先"引导模式"，内嵌 Syncthing 属更远期。

> **原稿第 3 条已被 Phase 0 实践部分证伪**：「PoC 阶段不做工程化（不写 Gradle 多模块）」
> ——实测多模块是必需的。Kuikly 要 Kotlin 2.1.21、daemon 锁 2.0.21，不拆开互相牵制。
> 明细见 [roadmap-review.md](roadmap-review.md) §1。
