# 结构化智能体：受管子进程 + 协议适配器

> 上游：[integration-strategy.md](integration-strategy.md)、[roadmap.md](roadmap.md) §3 Phase B
>
> **本文的结论是先做原型验出来的**，不是纸上设计：核心（`daemon/.../agent/`）已在
> `main` 上并有测试；三个协议的报文都是在本机**真实抓取**的（原始报文见 `/tmp/spike/`，
> 关键片段抄在 §4）。

## 1. 要解决什么问题

今天Server服务端**只会用一种方式驱动 AI CLI**：把它跑在 tmux 的窗口里，靠**终端字节**来回传。

这条路的好处是**通用**——任意 CLI 都能被手机指挥，它是兜底不变量。代价是**不透明**：

- 看不见一次工具调用（只有滚动的屏幕）
- 给不出可点的「批准 / 拒绝」——只能往终端里注入按键
- 拿不到 token / 成本

核心承诺是「手机指挥 AI CLI，**并且能审批**」。今天只有 **Claude Code** 做到了结构化审批，
而且是**一事一议**写出来的。每来一个 CLI 就特判一次，那就不是管道了。

## 2. 目标（这份 spike 要回答什么）

**不是**"实现 ACP"或"实现 Codex 接入"，而是回答：

> 能不能有**一层通用的东西**，让结构化交互（事件 / 审批 / 成本）走同一条管道，
> 而**协议只是插上去的适配器**？

判据（三个都成立才算成）：

1. **通用**：同一份核心代码，同时带得动 ≥2 种真实协议；
2. **协议无关**：核心不认识 ACP、也不认识 codex —— 只认"行分隔 JSON + 请求/响应/通知"；
3. **可降级**：接不上就回落今天的 PTY 路，**不弱于现状**。

## 3. 非目标

- 不做完整 ACP Client客户端（只验证到"能握手 + 能收发"这一层）
- 不改产品行为（原型跑在独立 worktree，`main` 不受影响）
- **不自建协议**：只用上游自己的协议（Non-Goal §5.3）

## 4. 实证：三个候选协议的真实报文

都在本机抓的（原始报文见 `/tmp/spike/*.out`）。

### 4.1 ACP —— 严格 JSON-RPC 2.0，且**自带能力协商**

请求：

```json
{"jsonrpc":"2.0","id":1,"method":"initialize",
 "params":{"protocolVersion":1,"clientCapabilities":{"fs":{"readTextFile":true,"writeTextFile":true}}}}
```

响应（`gemini --experimental-acp`，真实抓取）：

```json
{"jsonrpc":"2.0","id":1,"result":{
  "protocolVersion":1,
  "authMethods":[{"id":"oauth-personal",...},{"id":"gemini-api-key",...},{"id":"vertex-ai",...}],
  "agentCapabilities":{"loadSession":false,
    "promptCapabilities":{"image":true,"audio":true,"embeddedContext":true}}}}
```

**关键**：ACP 的 `initialize` 就是一次**能力协商** —— 这和我们
`integration-strategy.md` §4 的「能力描述符」是同一个思路。协议自己就长这样，
说明方向是对的（不用我们发明）。

**而且协议已稳定**：ACP README 明写 *"The current stable ACP protocol version is `1`"*
—— 这修正了 roadmap 里"传输 RFD 仍 Active"的旧说法。

### 4.2 Codex `app-server` —— JSON-RPC **形似**，但不严格符合

响应：

```json
{"id":1,"result":{"userAgent":"aircontrol-spike/0.153.4 (Mac OS 26.3.0; arm64) tmux/3.6a …",
  "codexHome":"/Users/zhaoyu/.codex","platformFamily":"unix","platformOs":"macos"}}
{"method":"remoteControl/status/changed","params":{…},"emittedAtMs":1789992519871}
```

⚠️ **两个必须记住的差异**：

1. **省略了 `jsonrpc:"2.0"` 字段** —— 按严格 JSON-RPC 解析会失败；
2. 通知里多带 `emittedAtMs`。

但它的**形状**仍是"id/result/error + method/params"，所以**同一套传输层能吃**，
只是适配器要容忍字段缺失。

**它还有完整的协议 schema**：`codex app-server generate-json-schema --out DIR`
能机械生成 41 个 schema 文件，里面审批能力很全：

```
CommandExecutionRequestApproval  FileChangeRequestApproval  ExecCommandApproval
ApplyPatchApproval  PermissionsRequestApproval  McpServerElicitation  ToolRequestUserInput
FuzzyFileSearch*        ← 顺带：Phase D 想要的「@ 文件模糊搜索」它自带
```

### 4.3 Claude Code `stream-json` —— 最朴素的一种：JSONL 事件，没有 JSON-RPC 外壳

```json
{"type":"system","subtype":"init","cwd":"…","model":"…","tools":[…],"apiKeySource":"none"}
{"type":"assistant","message":{"content":[{"type":"text","text":"…"}]}}
{"type":"result","subtype":"success","is_error":true,"total_cost_usd":0,"num_turns":1,
 "usage":{…token 明细…},"session_id":"…"}
```

- **成本/token 就在 `result` 里**（`total_cost_usd` / `usage`）→ Phase C 的「成本透明」顺带有
- `--input-format stream-json` 支持**流式输入**，所以不只是"一次性任务"
- ⚠️ 实测：**把错误放在带内**（`subtype:"success"` 但 `is_error:true`）——
  只看 JSON-RPC 式的 error 字段会漏掉失败

> 本机的 Claude Code **没登录**（`apiKeySource:"none"`），所以只能拿到协议形状、
> 拿不到真实模型输出。这不影响本 spike 的结论。

## 5. 结论：通用核心长什么样

三种协议的**共同形状**是：

```
起子进程 → 双向管道 → 每行一个 JSON 对象
   ├─ 请求：有 id，期待一个同 id 的响应
   ├─ 响应：有 id 和 result / error
   └─ 通知：没有 id，单向
```

差别只在**信封的宽容度**（要不要 `jsonrpc` 字段）和**方法名/语义**。

所以分层是：

```
         ┌────────────────────────────────────────────┐
         │  我们的协议（daemon ↔ 手机）：能力描述符 + 事件 + 审批 │
         └────────────────────────────────────────────┘
                              ▲
         ┌────────────────────┴───────────────────────┐
         │  通用智能体运行时（协议无关）                    │
         │   · 受管子进程：起 / 收 / 优雅停 / 超时 / stderr  │
         │   · 行分隔 JSON 编解码（宽容信封）              │
         │   · JSON-RPC 管路：id 关联、通知、**Server服务端发起的请求** │
         └────────────────────┬───────────────────────┘
                    ┌─────────┼─────────┐
                 ACP 适配器  codex 适配器  stream-json 适配器
```

**「Server服务端发起的请求」是审批能落地的关键**：审批不是Client客户端问、Server服务端答，
而是**Server服务端反过来问Client客户端**「这条命令能跑吗」。ACP 叫 `session/request_permission`，
codex 叫 `CommandExecutionRequestApproval` —— 形状一样，所以核心统一处理，
适配器只做方法名映射。

**核心不认识任何一个具体协议** —— 这就是"通用"的验收点。

## 6. 选型（基于以上证据）

| | ACP | codex app-server | claude stream-json |
|---|---|---|---|
| 协议稳定度 | ✅ **v1 已稳定** | ⚠️ 标注 experimental | 🟡 参数稳定、语义随版本变 |
| 严格 JSON-RPC | ✅ 严格 | ⚠️ 形似（省 `jsonrpc`） | ❌ 不是 RPC |
| 结构化审批 | ✅ `session/request_permission` | ✅ 多种审批 | ❌ 只读 |
| 覆盖广度 | ✅ **约 37 个 agent** | 只有 Codex | 只有 Claude |
| schema 可得 | ✅ 官方 JSON Schema | ✅ 可机械生成 | 🟡 靠实测 |
| 官方 SDK | Kotlin/Java 等（**但不在 Maven Central**） | — | — |

**倾向：以 ACP 为**主**适配器，codex 作第二个**（两者共用同一套 JSON-RPC 核心，
增量成本很小）；`stream-json` 作为**只读事件源**补成本透明。**

理由：ACP 是**标准**（不是厂商私有）、**已稳定到 v1**、**覆盖最广**，且它自己的
`initialize` 就是能力协商 —— 与我们的设计同构。**不自建协议**这条 Non-Goal 也满足。

保留意见（落地前必须验的）：

1. **官方 Kotlin SDK 不在 Maven Central** → 要么自己实现薄薄一层 JSON-RPC（本 spike 走的就是这条），
   要么引出非中央仓库依赖 —— 对国内分发不友好。**倾向自己实现**（核心本来就要通用）。
2. **adapter 需逐个验证并锁版本**（ACP 生态里适配器质量参差）。
3. 未验证的层**不自动启用** —— 沿用 `integration-strategy.md` §2 的规则。

## 7. 这一层不改变什么

- **PTY 兜底仍在**：接不上、没登录、协议不认识 → 回落今天那条路，能力不减。
- **不替 CLI 做裁决**：审批超时后交给 CLI 自己的默认策略。
- **不做后台限流 / 不存密钥**（Non-Goals）。

---

## 7.5 这台机器上没有 ACP CLI 时，**界面上写着什么**（2026-09-26 截图实证 ✓✓✓✓）

**结论先说** ✓：**界面【如实写了** ✓，**而且给了替代路径** ✓ —— **不是"点了没反应"** ✓。

**证据** ✓（**`docs/testing.md` §87 那张全屏图** ✓）：**转录视图右栏**原文照抄：

> 还没有结构化会话
> 结构化会话需要事件流：它的输出是一块一块地来，而我看的是最终结果，
> 看不到中间过程的状态。而现在的 CLI 已经能支持（带 ⏵），点一下就开：
> **这台机器还没有已被验证支持结构化的 CLI。用「打开」里的其它 CLI 会走终端 —— 一样能用。**

### 这段话做对了三件事

| 它做了什么 | 为什么重要 |
|---|---|
| **说清"为什么需要这件事"** ✓ | **"输出是一块一块地来，而我看的是最终结果"** ✓ —— **用户知道自己缺的是什么** ✓ |
| **说清"现在缺什么"** ✓ | **"这台机器还没有已被验证支持结构化的 CLI"** ✓ —— **不是"不可用"，是"这台机器上还没有"** ✓ |
| **给一个能马上做的事** ✓ | **"用「打开」里的其它 CLI 会走终端 —— 一样能用"** ✓ |

⇒ **这与项目那条「说明 ＋ 一个直达下一步的入口」是同一个写法** ✓
（**`ConsolePage:437` 那条原则** ✓，**`docs/testing.md` §58 那个截图空态也是它** ✓）。

### ⚠️ 而它【什么时候出现】也是设计的一部分

**转录视图不会自己弹出来** ✗ —— **它是被"打开一个 CLI"带出来的** ✓
（**`ConsolePage:2767`：`showTranscript = true`** ✓，**§78 读明** ✓）。
⇒ **所以用户看到这段话的时刻，正是他"点了某个 CLI、想知道为什么没反应"的时刻** ✓ ——
**时机和内容是对上的** ✓。

### ⭐ 还有一条：**这台机器上"没有"是可验证的**

**Server服务端连着两次回答同一个问题** ✓（**`docs/testing.md` §79** ✓）：

```
[daemon] <- ListAiProfiles
[daemon] -> AiProfiles 0 个：
```

⇒ **`AiProfiles` 这个接口就是那条数据来源** ✓ ——
**要验"转录能不能用"，先看它返回几个** ✓：**0 个 ⇒ 界面上就该是上面那段话** ✓。
\n## 8. 原型验证结果（实测，不是设计）

8 条测试全过。**确定性那半**打在一个假 agent 上（不起网络、不看登录状态），
**真实那半**打 gemini 与 codex。

### 8.1 三条判据的结论

| 判据 | 结论 | 证据 |
|---|---|---|
| **通用** | ✅ | **同一份** `LineJsonTransport` + `JsonRpcPeer` 同时带起了 ACP 与 codex 两种真实协议 |
| **协议无关** | ✅ | 核心那两层不认识任何一个协议；两个适配器各只做两件事（拼 `initialize` 参数 / 取能力），约 30 行 |
| **可降级** | ✅ | 原型在独立 worktree，`main` 与 PTY 兜底路径**一个字节没动** |

### 8.2 假 agent 覆盖到的四种形状（都过）

| 形状 | 断言 |
|---|---|
| 正常响应 | 能拿到同 `id` 的响应 |
| **并发 id 关联** | 12 条并发请求**不串**（串了就是把 A 的响应当成 B 的） |
| JSON-RPC 错误 | 抛出 `JsonRpcException`，**且 `data` 不丢**（排障全靠它） |
| 通知（有 method 没 id） | 能收到 |
| **Server服务端发起的请求（审批）** | 能收到，**且我们的答复真的回到了对方**（假 agent 把收到的答案落盘作证） |
| 不认识的方法 | 回 `-32601` 而**不是静默丢掉**（静默会让对方一直等，审批就挂住） |
| 非 JSON 行 | 单独分类，不判成"通道坏了" |

### 8.3 真实握手（带外打印）

```
[带外] ACP：ACP v1；认证方式 [oauth-personal, gemini-api-key, vertex-ai]；
             会话恢复 false；提示能力 image=true audio=true embeddedContext=true
[带外] codex：aircontrol-spike/0.153.4 (Mac OS 26.3.0; arm64) tmux/3.6a；
              home=~/.codex；unix/macos
```

### 8.4 落地时会踩到的三个真坑（都已实证）

> **2026-09-23 补记（做适配器时又踩到三个，全部来自真跑）**
>
> 1. **`thread/start` 的 `sandbox` 是字符串**（`read-only` / `workspace-write` /
>    `danger-full-access`），写成 `{"type":"readOnly"}` 会被顶回来：
>    `unknown variant \`type\`, expected one of …`。⚠️ schema 里 **`SandboxPolicy` 与
>    `SandboxMode` 是两个类型**（前者才是对象）—— 看 schema 也要看清是哪一个。
> 2. **threadId 在 `result.thread.id`**，不是 `result.threadId`。
> 3. **审批的答复字段是 `{"decision": …}`**，取值 `accept` / `acceptForSession` /
>    `decline` / `cancel`（**`cancel` 会连这一轮一起打断**；`acceptForSession` 是
>    "这个会话里都允许"，所以界面上必须同时给出"仅此一次"的那两个，否则用户
>    以为是一次性决定、实际后果是永久的 ✗）。
>
> 另：**协议 schema 本机就能生成** —— `codex app-server generate-json-schema --out DIR`
> （实测 39 个文件、4.2MB，`ClientRequest` 99 个方法 / `ServerRequest` 10 个 /
> `ServerNotification` 81 个）。**别靠印象猜字段，直接查它。**

1. **codex 省略 `jsonrpc` 字段** → 严格 JSON-RPC 解析会直接失败。核心的判据只能是
   "有没有 `id` + 有没有 `result`/`error`"。**已经这么实现了。**
2. **ACP 的 `clientCapabilities.fs` 必填**，且 `readTextFile`/`writeTextFile` 都必填
   —— 少了报 `-32602`，且 details 里明说是 Required。
3. **给子进程发 EOF 再收尾**：实测 `gemini --experimental-acp` 在 stdout 是管道时
   **会缓冲输出**，直接 SIGTERM 会把最后那段丢掉（第一次抓取抓了个空就是这么来的）。
   `LineJsonTransport.close()` 的顺序是"关 stdin → 等 → 杀"。

---

## 9. 通用性需要什么、每种实现解决什么、App 换来什么

### 9.1 「通用」到底需要哪些东西

这些是**不含任何协议**的地基。原型里每一条都实现了、都有断言：

| # | 要什么 | 为什么（都是实证出来的） |
|---|---|---|
| 1 | **子进程管理**：逐参数启动（**不经 shell**）、优雅停（**先关 stdin → 等 → 再杀**）、stderr 单独收 | 经 shell 会把路径空格/引号问题引进来；而 **EOF 顺序错了会丢最后一段输出**（gemini 缓冲，SIGTERM 直接丢） |
| 2 | **行分隔 JSON 编解码**，且**宽容** | codex **省略 `jsonrpc` 字段**、通知里带私有字段 `emittedAtMs`；严格解析直接挂 |
| 3 | **非 JSON 行单独分类** | 有些 CLI 往 stdout 混横幅/警告。判成"通道坏了"就白丢一条活通道 |
| 4 | **请求/响应 id 关联**（数字与字符串都认）+ **并发不串** | 串了就是把 A 的响应当成 B 的 |
| 5 | **请求必须带超时** | 对方不答时会**永远挂着** —— "看起来在跑其实早挂了"最难查 |
| 6 | **通知分流**（有 method、没 id） | 事件流全靠它 |
| 7 | **Server服务端发起的请求**（有 id 且有 method）—— **审批的载体** | 审批不是我们问它答，而是**它反过来问我们**。核心不回错（`-32601`）就会让对方一直等 |
| 8 | **能力描述符映射** | 各协议都自报能力，但字段名全不一样；要给手机一个**统一的**能力视图 |
| 9 | **反向能力面的开关** | 见 9.4 —— ACP 默认要我们提供**文件 + 终端**。必须显式决定开不开 |

> 前 7 条是"能把话说通"，第 8、9 条是"能安全地用起来"。

### 9.2 每种实现解决什么

| 实现 | 需要什么（前置） | 解决什么问题 | 拿到什么 | 代价 / 风险 |
|---|---|---|---|---|
| **通用核心**<br>（传输 + RPC 管路 + 假 agent 测试） | 无外部依赖（纯 JVM） | **不让我每来一个 CLI 就特判一次** | 让下面三个适配器共用同一套代码；已验证约 150 行够用 | 无（原型已验证） |
| **ACP 适配器** | agent 支持 ACP 或装 adapter；`initialize` + 能力协商 | 覆盖 **约 37 个 agent** 的结构化交互 | 结构化**审批**、结构化**事件流**、会话 `load/resume/list`、**结构化提问**（`elicitation`） | adapter 质量参差、要逐个锁版本；**反向能力面**（见 9.4） |
| **codex app-server 适配器** | codex ≥ 0.153；**它省 `jsonrpc`**；标注 experimental | 让**第二大 CLI** 也有结构化审批 | 命令执行审批、**文件改动审批**、工具事件、`FuzzyFileSearch`（Phase D 想要的那个） | experimental，字段可能变 |
| ↑ **token 用量（2026-09-23）** | — | **Phase C 的成本透明**：认 `thread/tokenUsage/updated` → 手机上的「上下文 N%（used/size）」。取舍：`usedTokens` 取 **`last.totalTokens`**（最近一轮 ≈ 当前占用；取 `total` 会涨过窗口、界面上出现 4700% 这种一眼假的数 ✗）；`contextSize` 取 `modelContextWindow`；**通知里没有金额 → 成本那条就不显示**（拿不到就 null，显示 0 等于撒谎） | `CodexSession.handleNotification` + `Main.pushCodexEvent` | 真机（模型那半）仍没验到 |
| ↑ **落地进度（2026-09-23）** | — | **已接进主流程**：`AgentSpec.appServerArgs` + `hasStructured` 决定分流，`openCodexClient` 把状态/事件/审批走**和 ACP 完全相同的那条通道**（Client客户端一行没改）；**WS 端到端验到**：手机点"允许" → codex 收到 `accept`，点"拒绝" → `decline` 且这一轮照样收尾（`CodexWiringE2ETest` 5 条 ✓，故意改坏映射会红 ✓）。**真机的模型那半仍验不到**：这台机器的 codex 模型凭据是坏的（`codex exec` 直接 401 ✗） | `CodexSession` / `CodexWiringE2ETest` / `CodexSessionTest` / `CodexLiveTest` | `fuzzyFileSearch` 已封装、**未接 UI**（Phase D 的 `@` 补全）；`fileChange` 审批的卡片文案还没实机看过 |
| **claude stream-json 适配器** | claude **已登录**；`-p --output-format stream-json`（可 `--input-format stream-json` 流式输入） | 补**只读事件 + 成本** | 工具调用事件、**`total_cost_usd` / token 明细** | **没有审批通道**（只读）；语义随版本变 |
| **PTY + tmux**（已有，不动） | tmux | 任意 CLI 都能用 | 终端字节流、按键注入、断线保持 | 无结构化审批 / diff / 成本 |

### 9.3 实现之后，App 会多出哪些能力 / 体验

| 体验 | 来自 | 说明 |
|---|---|---|
| **可点的「批准 / 拒绝」按钮** | ACP `session/request_permission`、codex `CommandExecutionRequestApproval` | 而且**带完整命令文本** —— 用户能看清要跑什么再决定。这是相对"在终端里按 y"的实质提升 |
| **覆盖范围从 1 个 CLI 扩到几十个** | ACP | 今天只有 Claude Code 有结构化审批 |
| **结构化事件流**（工具调用 / 文件改动 / 分段输出） | ACP `session/update`、codex 通知 | 手机上以**列表**呈现，而不是刷屏的终端 |
| **成本 / token 显示** | claude `stream-json` 的 `result` | **顺带交付 Phase C 的「成本透明」** |
| **结构化提问** | ACP `elicitation/*` | 对应 `integration-strategy.md` 里 `questions` 那一栏 |
| **会话恢复** | ACP `session/load` / `resume` / `list` | ⚠️ **绝不能假设有** —— 实测 gemini 报 `loadSession: false`。能力要按 agent 自报的来 |
| **按能力开放的输入** | ACP `promptCapabilities` | 实测 gemini 报 `image/audio/embeddedContext = true` → UI 才开放图片/音频输入 |
| **「当前是哪种接入」可见** | 我们自己的能力描述符 | `integration-strategy.md` §4 已定：**能力必须可见**，否则"批准按钮怎么没了"是无法自解的谜题 |
| **接不上也不变差** | PTY 兜底 | 降级回落，能力不减 |

### 9.4 ⚠️ 反向能力面：ACP 默认要我们当「执行环境」

这是读官方 v1 schema 才看清的一件事。ACP 的方法分两侧：

**我们调 agent**：`session/new` / `prompt` / `cancel` / `load` / `resume` / `list` / `set_mode` …

**agent 反过来调我们**：

```
session/request_permission   ← 审批（我们要的）
elicitation/create           ← 结构化提问（我们要的）
fs/read_text_file            ← 让我们读文件
fs/write_text_file           ← 让我们写文件
terminal/create              ← 让我们起命令
terminal/output / wait_for_exit / kill / release
```

也就是说 ACP 假设**Client客户端（编辑器）提供工作环境**（Zed 就是那个模型）。

**对我们的影响**：`fs/*` 和 `terminal/*` 是**新的信任面** —— 接受它们等于
"agent 通过我们读写宿主文件、执行宿主命令"。

**建议：先只开最小面** —— 声明 `clientCapabilities.fs = false`，只实现
`session/request_permission` + `elicitation` + `session/update`。

理由：**我们不是编辑器**，agent 自己有磁盘与命令工具，不需要我们代劳；
而我们只想要"把审批和事件带出来"。这样**新增的信任面为零**，
却拿到了绝大部分价值。将来若真要让 agent 用我们的终端，再单独评估。

**已实测**：`clientCapabilities.fs = {readTextFile:false, writeTextFile:false}`
能被 gemini 接受 —— 握手照常成功，协商到的 `protocolVersion` 与
`agentCapabilities` **完全一样**。所以"只开最小面"不牺牲任何能力，
却把新增信任面降为零。原型里已经按这个改掉了。

（另一个实测细节：`fs` 这个键**必须存在**，整个省掉会被拒 `-32602`。
所以是"存在但为 false"，不是"不给"。）

---

## 10. 实测矩阵：哪些 agent 真的支持 ACP（2026-09-21）

**「`--help` 里有 ACP 参数」不算证据** —— 版本、依赖、登录态都能让它起不来。
所以这里的每一行都对应一次**真的 `initialize` 握手**，以及（标 ✅ 的）一次
**完整一轮** `session/new` → `session/prompt`。

### 10.1 握手结果

| CLI | 启动参数 | 结果 | `promptCapabilities` | `loadSession` |
|---|---|---|---|---|
| gemini 0.8.2 | `gemini --experimental-acp` | ✅ v1 | image ✅ audio ✅ embedded ✅ | false |
| qwen 0.0.13 | `qwen --experimental-acp` | ✅ v1 | image ✅ audio ✅ embedded ✅ | false |
| opencode 1.18.31 | `opencode acp` | ✅ v1 **完整一轮跑通** | image ✅ audio ❌ embedded ✅ | **true** |
| cline 3.0.29 | `cline --acp` | ✅ v1 | image ✅ audio ❌ embedded ❌ | **true** |
| claude 2.1.278 | `claude --acp` | ❌ **退出码 1** | — | — |
| codex 0.153.4 | — | 无 ACP（走 `app-server`，L2） | — | — |
| amp 0.0.1774936733 | — | `--help` 无 ACP 参数 | — | — |

**结论：能力必须按 agent 报的来。** cline 报 `audio:false`、opencode 压根不报
`audio` —— 照"协议支持 image/audio"去写界面，就会给出两个点不动的按钮。

**qwen 是 gemini-cli 的分支**：它 `authMethods` 里报的环境变量名是
`gemini-api-key`。排障时这条能省很多时间。

### 10.2 ⚠️ 未登录是最常见的拦路虎

gemini 在未登录时 `session/new` 直接回：

```json
{"code": -32000, "message": "Authentication required"}
```

`-32000` 是官方 `ErrorCode` 里定义的 **Authentication required** ——
所以按 code 判定是**有依据的**，不是猜的。`AcpSession` 把它翻成
`AcpAuthRequiredException`，并且**带上 agent 自己报的登录方式**，界面才能给出
一条可走的路，而不是把错误码甩给用户。

登录方式有两种类型（官方 schema）：

| `type` | Client客户端要做什么 |
|---|---|
| 缺省（按 `agent` 处理） | 传 `methodId` 给 `authenticate`，agent 自己走登录流程 |
| `"terminal"` | **禁止**传给 `authenticate`；Client客户端要**另起一个交互式进程**（我们这边 = 开一个 tmux 窗口跑登录 TUI） |

所以「登录」这件事在我们这套架构里**可以复用终端视图** —— 不是额外功能。

### 10.3 `session/update` 官方 v1 一共 **11 个**变体

对着 schema 抄全的（认不出的会被兜成 `unknown`，那样界面就少一块信息，
而且**没人知道少了什么**）：

```
user_message_chunk   agent_message_chunk   agent_thought_chunk
tool_call            tool_call_update      plan
available_commands_update                  current_mode_update
config_option_update session_info_update   usage_update
```

实测 opencode 一轮里真的推出了 `available_commands_update`（**76 个**斜杠命令）、
`agent_thought_chunk` ×5、`agent_message_chunk`、`usage_update`。

### 10.4 两个"看起来能用其实没有"的坑

1. **`session/prompt` 的 `usage` 不是协议字段。** 官方 `PromptResponse` 只有
   `stopReason`；`usage` 是 opencode 自己的扩展（实测确实会回
   `{inputTokens, outputTokens, totalTokens, cachedReadTokens}`）。
   所以只能**机会性解析** —— 当成必需字段的话 gemini / qwen / cline 全炸。
2. **`usage_update` 是收尾时**异步**推来的**，`prompt()` 返回那一刻常常还没到。
   所以成本/上下文条必须**事件驱动地更新**，不能在 `session/prompt` 返回时读一次
   —— 那样那个表永远不会亮，而它看起来就像"这个 agent 不支持成本"。

   （`cost.amount` 可能是真实的 `0.0`，与"拿不到"的 `null` 是两件事：
   显示 0 是照实报，显示"未知"是不编。`AcpUsage` 把两者分开。）

## 10.3 真 CLI 复测：opencode 跑通完整一轮（2026-10-23）

`AcpRealCliProbeTest` 在本机重跑（不是假 agent）：

```
[probe] 这台机器上支持 ACP 的：[gemini, qwen, opencode, cline]
[probe] ❌ gemini：等了 70 秒没有任何结果（stderr 有登录提示）
[probe] ❌ qwen：等了 70 秒没有任何结果（stderr: REFRESH_FAILED）
[probe] ✅ opencode 握手成功（5 秒）：image=true audio=false
[probe] ✅ 带图那轮有回音：22 条事件（最后是 AcpEvent）
```

结论：

- **ACP 真 CLI 链路成立**：握手、session、prompt、图片、事件流都走通；
- gemini/qwen 的失败原因通过 **stderr tail** 能看见，不再是“点了没反应”；
- **2026-10-23 手机 UI 已接通**：空态点 OpenCode → 握手 → 输入 `hello` →
  收到 “Hello! 👋 …”，`end_turn`，转录 7 条、上下文 7%；
- 仍未验：会话恢复/切换的 UI。
