# 接入策略：能力分层 + 能力级降级

> 上游：[architecture.md](architecture.md) ADR-8、[scope-and-differentiation.md](scope-and-differentiation.md)（我们是管道）、
> [protocol.md](protocol.md) 第 1/2 节、[feature-requirements.md](feature-requirements.md) 第 4 节

## 1. 结论

「协议化接入」不是选一个协议，而是**根据环境自动决策的一个阶梯**：daemon 探测当前智能体（AI CLI）能提供什么，
在**已验证**的层里选能力最强的一层接入；探测不到就落到终端兜底层。

两条硬约束：

1. **兜底层是不变量**——任何情况下都不弱于今天的 PTY + tmux。这正是「任意 AI CLI 都能被手机指挥」这条核心承诺的保障。
2. **降级按能力，不按产品**——一个智能体可能「有结构化审批但没有成本上报」，手机 UI 要按能力适配，而不是整体退回终端。

## 2. 阶梯

| 层 | 接入方式 | 适用 | 能得到 | 代价 / 风险 |
|---|---|---|---|---|
| **L1** | **ACP**（Agent Client Protocol） | 原生支持或带 ACP adapter 的 CLI（约 37 个） | 结构化 prompt / 事件流 / **`session/request_permission` 审批** / `session/load` 恢复 | 传输 RFD 仍 Active；adapter 需逐个验证并锁版本 |
| **L2** | **CLI 自带机制** | Claude Code（hooks + `--output-format stream-json`）、Codex（`app-server` JSON-RPC） | 审批（`PreToolUse` / `PermissionRequest` / `execCommandApproval`）、工具事件、`Notification` / `Stop` 钩子 | 厂商私有，随版本变；必须逐版本验证 |
| **L3** | **结构化输出**（只读） | 支持 `stream-json` 一类输出的 CLI | 流式事件、可解析的工具调用 | **只能读、不能交互**——没有审批通道 |
| **L4** | **PTY + tmux**（兜底不变量） | 任意 CLI | 终端字节流、按键注入、断线保持 | 无结构化审批 / diff / 成本；TUI 变化会破 |

**选择规则**：在**已验证**的层里取能力最强的；**未验证的层不自动启用**，需显式开启。
这既满足「自由决策」，又不让未验证的集成悄悄接管。

## 3. 决策输入（确定性、可解释）

按顺序，先命中者胜：

1. **显式指定**——`--integration=acp|claude-hooks|codex-appserver|pty`。排障时用户要能强制某一层，这是必须的逃生口；
2. **该智能体的探测结果**——版本探测 + 能力握手（探测必须**廉价且无副作用**：不真起会话、不写文件）；
3. **已验证矩阵**——版本 tag 白名单（对应 roadmap §4.5「锁定已验证版本 tag」）；
4. **落到 L4**。

决策结果必须**可解释**：日志与界面都要能说明「为什么选了这层」。

## 4. 能力描述符（daemon → 手机）

接入层不直接暴露给 UI，暴露的是一组**能力**：

```kotlin
data class AgentCapabilities(
    val integration: String,      // "acp" | "claude-hooks" | "codex-appserver" | "pty"
    val verified: Boolean,        // 是否在已验证矩阵内
    val prompt: PromptMode,       // STRUCTURED | KEYSTROKE
    val output: OutputMode,       // EVENTS | PTY_BYTES
    val approvals: ApprovalMode,  // STRUCTURED | KEYSTROKE | NONE
    val questions: QuestionMode,  // STRUCTURED | NONE
    val cost: CostMode,           // REPORTED | NONE
)
```

Client客户端按能力适配 UI：

- `approvals = STRUCTURED` → 显示「批准 / 拒绝」按钮（带完整命令文本）；
- `approvals = KEYSTROKE` → 提示「此智能体无结构化审批，请在终端里确认」；
- `cost = NONE` → 不显示成本区，而不是显示 0。

**能力必须在界面上可见**：用户要知道当前是哪种接入，否则「批准按钮怎么没了」是无法自解的谜题。

## 5. 与已有机制的三个交互点

### 5.1 切换智能体 —— 接入层是「智能体」的属性，不是「会话」的

切换智能体后 tmux 会话复用，但智能体换了 → **接入层要重新决策**，能力描述符可能变化，手机 UI 随之更新。
这正是「一机多智能体」的技术前提：**切换智能体 = 新开一个会话**（不是在同一会话里替换进程），
所以新旧会话可以并存、并行，切换时体验允许不同，但不能断。

### 5.2 审批是有生命周期的（阻塞语义）

L1/L2 的审批是**阻塞**的：不回答，CLI 就挂在那里。所以必须定义：

- daemon 持有待决审批，通知手机；
- **超时**后落到 CLI 自身的默认策略（通常是拒绝或回到终端询问）——我们**不替 CLI 做裁决**（见 [scope-and-differentiation.md](scope-and-differentiation.md) §4.2）；
- **待决审批属于快照帧**（[protocol.md](protocol.md) 第 2 节已定义快照/增量分流）：手机重连后必须立刻知道「有一个审批在等我」，这不能靠回放增量帧得到。

### 5.3 与 Non-Goal 的关系

roadmap §4.5「不为Client客户端私增上游协议之外的 RPC」——本策略走的**正是上游自身协议**（ACP / hooks / app-server），
与该条 Non-Goal 同向，不是违逆。反过来，L4 的按键注入才是「协议之外」的手段，所以它只做兜底、不做主线。

## 6. 落地顺序（Phase 1 spike）

拿**两个智能体**验证阶梯的两边，比一次接四层更有说服力：

1. **上端**：Claude Code 走 hooks（`PreToolUse` / `PermissionRequest`）跑通一次真实审批往返
   ——daemon 注册 hook → CLI 抛批准请求 → daemon 阻塞 → 手机点「批准」→ 结果回灌 CLI；
2. **下端**：一个不提供任何结构化接口的 CLI（或临时脚本）走 L4，确认兜底路径不弱于今天。

产出：阶梯选择器的实现 + 能力描述符 + Client客户端按能力适配的 UI 分支。验收口径：
**同一条命令，从上端能拿到带完整命令文本的批准按钮，从下端仍能正常执行**。
