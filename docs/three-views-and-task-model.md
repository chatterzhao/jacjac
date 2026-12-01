# 三视图与任务模型（通道视角）

> 上游：[overview.md](overview.md)、[architecture.md](architecture.md)、[protocol.md](protocol.md)、
> [structured-agents.md](structured-agents.md)、[acp-alignment-2026-10.md](acp-alignment-2026-10.md)、
> [remote-desktop-design.md](remote-desktop-design.md)
>
> 状态：**P0 与 P1（opencode ACP）已实现（2026-11-27 核对）**；P2 证据链与 P3 多端审批策略尚未实现。
> 本文同时记录当前线协议与能力边界，避免把设计稿误读成已交付功能。

## 0. 一句话

AirControl **只是通道**：不做规划、不做记忆、不做编排。
通道上有**三种会话维度**——**终端会话**、**屏幕**、**任务**——分别对应三个视图；
**任务视图**是新增的那一个：**任务就是会话**，而**运行时（agent harness）是任务的属性、可切换**。

## 1. 为什么不是"再加一个视图"就完事

之前的说法是"终端 + 远程桌面 + 转录"。那条说法有两个错：

1. **"远程桌面"这个名字错了** ✗ —— 我们传的是**一块屏幕**，不是一个"桌面环境"。
   它既可以是 agent 的 computer-use 观察口，也可以是人的直接操作面；叫**远程视图**才准确。
   （`remote-desktop-design.md` 里的实现不变，本文只纠正**定位**。）
2. **"转录"是单会话的** ✗ —— 一条连接只有一个 ACP 会话，撑不起"任务"这个概念：
   任务有开始/结束、有多个 attempt、有产物与证据、可以换运行时。

⇒ 三视图不是"三个页面"，是**三种会话维度**，彼此并列、互不拥有：

| 视图 | 会话维度 | 通道对面 | 我们提供 | 我们不提供 |
|---|---|---|---|---|
| **终端视图** | 一个 **PTY 会话**（tmux / pmux 的一个 session） | 任意 CLI ✓ | 字节流、键位、断线续连 | 语义、按钮、审批 ✗ |
| **远程视图** | **一块屏幕**（一台机器的显示 + 输入） | 显示与输入 | 画面流、**观察/操作**两种模式、手势与键位 | 窗口管理、应用感知 ✗ |
| **任务视图** | **一个任务** | 某个 **agent harness 运行时** | AHP（任务与状态）+ ACP（对话与工具调用）+ 审批 | 规划/记忆/上下文管理 ✗（那是 harness 的） |

⚠️ **引用而非拥有**：任务视图可以在卡片上引用"这一轮用的终端会话 / 在屏幕上点的位置" ✓，
但它**不创建、不销毁**那两者 ✗ —— 这是"通道"与"控制器"的分界线。

## 2. 任务模型

```
Task（任务）
 ├─ id / title          人给的，不是 agent 起的（agent 起的叫 attempt）
 ├─ host                哪台电脑（多机时必填）
 ├─ runtime             当前选择：一个"能说 ACP 的命令" + 模型
 ├─ state               idle | running | waiting-approval | done | failed | cancelled
 ├─ attempts[]          每次跑：runtime + model + 起止时间 + 交接摘要
 ├─ evidence[]          指向 terminalSessionId / screenFrame / 文件改动 / 日志行
 └─ approvals[]         谁批的、批了什么、什么时候（审计用）
```

### 2.1 "运行时可以切换"到底怎么切

| 时机 | 允许 | 语义 |
|---|---|---|
| 任务**还没开始** | ✓ | 换 runtime = 换引擎 ✓ |
| 上一个 attempt **已结束** | ✓ | **开新 attempt**，带上交接摘要（上轮结论 + 变更文件 + 失败原因）✓ |
| **活着的 ACP 会话中途** | ✗ | 协议状态/工具集/权限模型全不同，热切 = 骗人 ✗ |

⇒ 产品上表现为"任务里换个引擎"，实现上是**新 attempt** ✓；`attempts[]` 就是让人看见"换过"。

### 2.2 审批归任务，不归界面

审批策略是**任务属性**（`always-ask | ask-writes | read-only`），由 Host 裁决 ✓：
- 手机与桌面面板可能**同时**看着同一个任务 ⇒ 审批必须**单点生效** ✓（见 §3 AHP）；
- 策略变更要记录在 `approvals[]` 里（谁改的、从什么改成什么）✓。

## 3. 协议分层：AHP 管任务，ACP 管一轮对话

```
Client客户端 ──AHP──► Host（Server服务端） ──ACP──► runtime 进程（dsh / claude code / codex / opencode / …）
                     ├─ 运行时目录（探测/能力）
                     ├─ 任务与会话状态（多客户端同步的唯一真相）
                     └─ 审批裁决 + 审计
```

### 3.1 AHP（Agent Host Protocol）

定位：**把会话状态同步给多个客户端**。我们只用到其中"任务/运行时/审批"这一小块 ✓。

```jsonc
// Client → Host
{"type":"host/hello","client":{"id":"phone-1","version":"0.2.x"},"caps":["task.list","task.attach","screen.observe"]}

// Host → Client（快照 + 增量；多端一致靠它）
{"type":"host/tasks","tasks":[{"id":"t1","title":"修 Android 打字","host":"mac-air",
  "runtime":{"id":"opencode","model":"deepseek-v4-flash"},"state":"waiting-approval"}]}

// Host → Client（运行时目录；健康状态由 Host 探测）
{"type":"host/runtimes","host":"mac-air","items":[
  {"id":"opencode","name":"OpenCode","protocol":"acp","health":"ok","version":"0.4.2"},
  {"id":"kimi-code","name":"Kimi Code","protocol":"acp","health":"failed",
   "reason":"运行环境检测失败：未安装 node 依赖"}]}

// Client → Host
{"type":"task/new","host":"mac-air","title":"…","runtime":"opencode"}
{"type":"task/attach","taskId":"t1"}          // 之后走 ACP 的 session/update 流
{"type":"task/approve","taskId":"t1","requestId":"r7","decision":"allow"}
```

### 3.2 ACP（Agent Client Protocol）

只做"一轮轮对话"的那层：`session/new` / `session/prompt` / `session/update` / `session/request_permission` ✓。
**适配器表**（放 Host 侧，客户端不认识任何一个具体 CLI）：

| runtime id | 启动方式 | 协议 | 备注 |
|---|---|---|---|
| `opencode` | `opencode acp` | ACP | 已实测（`acp-session.json`）✓ |
| `qwen-code` | `qwen --experimental-acp` | ACP | 适配器已握手；任务完整链路未纳入 P1 验收 |
| `claude-code` | hooks / 终端 | PTY | 没有已验证原生 ACP；任务入口拒绝创建 |
| `codex` | `codex app-server` / 终端 | PTY | app-server 不是 ACP；任务入口拒绝创建 |
| `dsh` | 终端 | PTY | 尚未验证 ACP 适配器；任务入口拒绝创建 |

**降级规则**（和 `integration-strategy.md` 的能力阶梯一致 ✓）：
没有 ACP 适配器的运行时在目录中如实标记 `protocol: pty`，界面显示「仅终端」；
任务入口拒绝 `task_new` 并返回 `E_TASK_INVALID`，引导用户从终端视图使用该 CLI。
当前不会把结构化任务偷偷降级成 PTY 字节流 ✓。

## 4. 运行时目录（Runtime Catalog）

桌面 Host 负责、手机只展示：

- **列表**：名称、图标、`protocol`、`health`、版本；
- **健康**：`ok` / `failed(reason)` / `unknown`（探测超时）—— **失败必须能解释** ✓（截图里"运行环境检测失败"不够 ✗）；
- **"跟随 Agent 设置"**：任务默认用 Agent 配置里的 runtime ✓（用户不用每次选）；
- **每任务一次选择**：选择器是**任务级**的（不是全局）✓；换 runtime 走 §2.1。

## 5. 交互（移动端）

- **任务视图首页**：任务列表（运行中在顶）+「新建任务」（标题 → 选 runtime → 发第一条）。
- **任务详情**：消息流 + 工具调用卡片（批准/拒绝）+ 顶部状态（runtime/model/耗时）+ 底部输入。
- **证据链**：卡片上「看终端」「看屏幕」，跳到对应视图并**定位**（终端定位到那条命令，屏幕高亮那个点）✓。
- **切 runtime**：任务详情右上「换运行时」⇒ 说明"会新开一轮，保留上下文摘要"⇒ 确认 ✓。
- **远程视图**：观察/操作两模式（观察 = 绝不注入 ✓），全屏/小窗两级，手势两套（触屏手势 / 鼠标手势）。

## 6. 明确不做（通道的边界）

- 不做任务的规划/拆解/记忆 ✗（harness 的事）；
- 不做运行时安装包管理以外的"编排" ✗；安装/登录只做**引导** ✓；
- 不替 agent 做决定 ✗（只有展示、传话、收审批）；
- 不在客户端解析具体 CLI 的输出格式 ✗（只解析 ACP/AHP 帧）。

## 7. 落地阶段与验收

| 阶段 | 做什么 | 验收判据（可截图/可测） |
|---|---|---|
| **P0 已实现** | `host_runtimes_refresh` / `host_runtimes` / `host_tasks`；任务视图空态 + Runtime 选择器（含失败原因）+ `task_new` | 手机能列出 ≥3 个 runtime 及其 health；点选后创建 `idle` 任务；不可用 runtime 返回 `E_TASK_INVALID` |
| **P1 已实现（opencode）** | 每任务独立 ACP 会话 + `task_prompt` / `task_cancel`；事件带 `taskId` | 任务里发一句 → 收到流式回复 → 工具调用卡片可批；双任务审批互不阻塞 |
| **P2** | 证据链：任务 ↔ 终端/屏幕 跳转 | 卡片点「看终端」定位到命令；「看屏幕」高亮点击点 |
| **P3** | AHP 多客户端同步 + 审批策略化 | 手机与桌面面板同看一任务，审批只生效一次；策略可改且有审计 |

### 7.1 当前实现边界（2026-11-27）

- `task_new` 只创建 `idle` 任务元数据，**不会启动 agent，也不会伪装成 `running`**。
- `task_prompt` 启动真实 attempt 与独立 ACP 会话；`acp_state/event/history/turn_done` 通过可选 `taskId` 路由到任务详情。
- `task_cancel` 停止当前轮次并清理待审批；取消与 prompt 写线共用门闩，取消先到不会漏发。`task_approve` 必须匹配当前 pending request ID，拒绝/超时会主动取消 agent 轮次，双任务审批互不阻塞。
- `task_attach` 返回任务快照；有会话时补发状态、历史与仍待处理的审批。
- P1 的完整任务链路只对 opencode 做端到端验收；qwen-code 复用已验证 ACP 适配器，但未纳入该验收。Claude Code、Codex、DSH 没有 ACP 任务适配器，目录如实显示 `pty`，服务端拒绝 `task_new`，界面显示“仅终端”。
- 运行时可随时 `host_runtimes_refresh`：探测**真起进程**（PATH + `--version`，单个 CLI 上限 3 秒）。
  刷新与 `task_new` 的探测**都已移出收帧循环**（同一时刻只跑一轮，共用一道串行闸）——
  探测期间同一条连接的心跳、按键、审批、屏幕输入照常处理（判据：`AcpWiringE2ETest` 的
  「探测运行时期间同一条连接的心跳照常回」，旧实现实测被卡 2051ms）。
  ⚠️ **已知的剩余成本**：连接建立时那次首推仍在握手路径上，最坏 5×3 秒一次性等待；
  它不是"随时可能发生"的那类卡顿，但**会推迟首帧**，动它要连能力位一起重排（见 `DaemonServer` 里那段注释）。
- 架构图见 [design/three-views-architecture.html](design/three-views-architecture.html)；终端/屏幕与任务 ACP 链路分别标注。

## 8. 风险与坑

1. **"只做通道"≠没有状态**：任务/attempt/审批必须我们存 ✓，但那是**会话元数据** ✓，不是业务逻辑 ✓。
2. **多客户端抢答**：现有 `pending-approval` 文件方案两边都能答 ✗ ⇒ 必须走 Host 单点裁决 ✓。
3. **观察 ≠ 假安全**：观察模式必须**不发**输入事件 ✓（不是发出去再忽略 ✗）。
4. **热切运行时**：不做 ✗；换引擎 = 新 attempt ✓（见 §2.1）。
5. **探测失败的解释**：`运行环境检测失败` 不给原因 = 用户没辙 ✗。

## 9. 与既有文档的关系

| 文档 | 关系 |
|---|---|
| `protocol.md` | 线协议（连接/帧/错误码）仍是权威 ✓；本文的 AHP 帧是**新的一层**，需并入其 §边界说明 |
| `structured-agents.md` | 已给出"协议适配器"的原型 ✓；本文把它提升为 **runtime 目录 + 任务模型** |
| `acp-alignment-2026-10.md` | ACP 的用法/审批对照 ✓；本文不改其结论 |
| `remote-desktop-design.md` | 实现不变 ✓；**定位改名**为"远程视图"（见 §1） |
| `controlled-indicator.md` | 浮窗与"关窗口/停服务"的口径 ✓；本文不涉及 |

## 10. 架构图与交互图

两张都是**自包含 HTML**（离线可开、可搜索/聚焦/导出），源 JSON 同目录，改图只改 JSON 再 `deliver`：

| 文件 | 内容 | 源 |
|---|---|---|
| [design/three-views-architecture.html](design/three-views-architecture.html) | 三视图 ↔ Host ↔ runtime/PTY/屏幕 的组件与通道 | `design/three-views-architecture.json` |
| [design/three-views-flow.html](design/three-views-flow.html) | 从"打开任务视图"到"审批 / 证据链"的操作流 | `design/three-views-flow.json` |

重新生成（archify 在当前机器上可用 ✓）：

```bash
cd ~/.agents/skills/archify
node bin/archify.mjs deliver architecture <repo>/docs/design/three-views-architecture.json \
     <repo>/docs/design/three-views-architecture.html --quality showcase
node bin/archify.mjs deliver workflow     <repo>/docs/design/three-views-flow.json \
     <repo>/docs/design/three-views-flow.html --quality showcase
```

**UI/UX 线框图**放 [design/lunacy/](design/lunacy/)（Lunacy 源文件与导出一并入库，见该目录 README）。
