# ACP 对照：本地 freely/Zed 参考、协议现状、AirControl 的差距

> 2026-10-23。目的不是“再抄一套 ACP”，而是回答三个问题：
> ① 本地 freely 里的 ACP 客户端是怎么做的；② 当前 ACP 协议有没有变；
> ③ AirControl 的 ACP 用法有没有已经过时/有问题的部分。

## 1. 本地参考：`my-freely/zed`

`/Users/zhaoyu/Downloads/code/my-freely/zed` 是 Zed 的 fork，里面有两层：

| 位置 | 作用 |
|---|---|
| `crates/agent_servers/src/acp.rs` | 真正起 ACP 子进程、收发 JSON-RPC、处理 `session/request_permission` |
| `crates/acp_thread/src/acp_thread.rs` | 把 ACP 的 tool call / permission / plan 变成线程里的 UI 事件 |
| `Cargo.toml` | `agent-client-protocol = "=1.0.1"`，`features = ["unstable"]` |

### 1.1 它怎么处理审批（关键差异）

Zed 的 `handle_request_permission`：

1. 拿到 `RequestPermissionRequest` 的 **完整 options**；
2. 交给 `request_tool_call_authorization`，UI 直接展示 agent 给的每个选项；
3. 用户选中哪个，就把 **那个选项的 `option_id`** 原样放进
   `SelectedPermissionOutcome`；
4. 没有“把选项压成 allow/reject 布尔”的一层。

也就是说：**ACP 的 option 是 agent 定义的，客户端不该自己重写语义**。
这和我们 `AcpSession.pickOptionId(options, allow)` 的“按 kind 挑最接近的”不同：
那层兜底能防“没有 allow_once”，但会把 agent 的真实选项/后果压扁。

### 1.2 它怎么处理取消/等待

Zed 用 `responder.cancellation()` 等客户端取消；只有用户取消或线程取消时才回
`Cancelled`。它**没有**在客户端里硬编码一个“45 秒必须作答”的 broker 超时；
超时策略由 UI/上层决定。

AirControl 现在是 `ApprovalBroker` 固定 45s，超时回 `null` → ACP `cancelled`。
这不是错，但它和 opencode 自己的超时/行为叠加时，用户会看到“点了批准还是取消”。

## 2. 协议现状（2026-10-23 查）

- ACP 当前稳定线仍是 **v1**；仓库里有 **v2 draft**，但不是我们现在该切的。
  AirControl 的 `protocolVersion = 1`、Zed 的 `1.0.1` 都还在 v1。
- `RequestPermissionOutcome` 的合法形状（官方 schema）：
  - `{"outcome":"cancelled"}`
  - `{"outcome":{"outcome":"selected","optionId":"..."}}`
  
  AirControl 的 `permissionOutcome()` 产出的就是第二种；**形状没写错**。
- 官方 schema：
  https://github.com/agentclientprotocol/agent-client-protocol/blob/main/docs/protocol/v1/schema.mdx
- opencode 自己有一个已记录的问题：发 `session/request_permission` 的同一批消息里
  又把 tool call 更新成 `in_progress`，客户端还没来得及回答，UI 就被覆盖/超时；
  讨论里还提到 pending permission 应保持 `pending`：
  https://github.com/anomalyco/opencode/issues/14301

### 2.1 我们实测到的 opencode 行为

```
[approval] 选项=[allow_once/once, allow_always/always, reject_once/reject] allow=true
[approval] decide acp-… allow=true hit=true
[approval] await acp-…：结果=true
ACP 事件 tool_call_update：echo hi
ACP 一轮结束：cancelled
```

- 按钮映射对：点「批准这次」→ `allow=true`；
- approvalId 命中：`hit=true`；
- 选中的 option 是 agent 自己给的 `once`；
- opencode 仍然以 `cancelled` 收尾。

⇒ 我们的 JSON 形状/映射不是根因；**opencode 自己的 permission/tool-call 时序**是。
这也和 issue #14301 描述一致。下一步用 Cline/Codex 对照，不要在我们这边瞎改 optionId。

## 3. AirControl 与 Zed 的能力差距

| 能力 | Zed/freely | AirControl 现状 | 建议 |
|---|---|---|---|
| 真实 optionId | 原样回传 | 按 kind 压成 allow/reject，选 `once` | P0：协议带上 `options[]`，UI 展示“一次/总是/拒绝” |
| pending 状态 | 有 | 只显示“工具 跑着呢”，审批卡与 tool 卡同时出现 | P0：pending approval 时 tool 状态显示“等待批准”，不要 `in_progress` |
| modes | 有 config options | 未解析/未显示 | P1：读 `modes`/`configOptions`，做选择器 |
| commands | 有 | 已有 `available_commands_update` | 保持 |
| plan | 有 | 已有 | 保持 |
| 图片/音频 | 按 capability | 图片已通，audio 未开放 | P1：按 `promptCapabilities` 决定入口 |
| session/load | 有 | 已有，实测杀 App 恢复 9 条 | 保持 |
| 协议版本 | 1.0.1 | 手写 v1 | 保持 v1；v2 draft 不切 |
| 取消 | responder cancellation | 固定 45s broker | P1：UI 显示倒计时/允许取消，不把 45s 当协议真理 |

## 4. 建议的 ACP 改造顺序

1. **P0 审批选项原样化**：`ApprovalRequest` 带 `options[]`（id/name/kind），
   App 按 options 画按钮，`ApprovalDecision` 带 `optionId`；broker 返回选中的 id，
   不再用 boolean。保留 boolean 兼容 Claude hook。
2. **P0 pending 状态**：收到 permission request 后，把对应 `toolCallId` 标成
   `pending/等待批准`；忽略同一批里提前到的 `in_progress`，直到用户作答。
3. **P1 modes/configOptions**：从 `initialize`/`session/new` 读，做下拉；
   不改协议核心。
4. **P1 prompt capabilities**：audio/embeddedContext 按 agent 自报开放，不硬编码。
5. **P2**：v2 draft 跟踪，不提前迁移。

## 5. 结论

- **本地 freely/Zed 是值得抄的“客户端分层”**：协议层只转发 options，UI 层决定展示；
  AirControl 现在在协议层做了 boolean 归一化，这是主要设计差距。
- **协议形状没坏**；opencode 的 `cancelled` 是它自己的权限/工具时序问题
  （#14301），不是我们把 `selected/optionId` 写错了。
- **下一步先做 P0 的 options 原样化 + pending 状态**，再谈 modes/config。

## 6. 首轮落地（2026-10-23）

- `ApprovalRequest` 现在带 `options[]`（id/name/kind）；
  `ApprovalDecision` 带 `optionId`；
- `ApprovalBroker` 的选择从 `Boolean?` 变成 `Answer(allow, optionId)`；
- ACP 的 `onApproval` 返回**原始 optionId**，`permissionOutcome` 只接受
  agent 真实给过的 id（不再在协议层按 kind 硬选）；
- App 按 kind 找到真实 id 回传（`pickApprovalOptionId`，单测钉住）；
- Claude hook / Codex 仍走 `bridgeBooleanApproval`，保持 boolean 兼容。

**UI 也补上了（同日）**：审批卡按 `options[]` 逐个画全宽按钮，
显示 agent 自己的名字（Allow once / Always allow / Reject）；
点哪个就回哪个 `optionId`。真机日志确认：
`decide ... option=always` → `Answer(allow=true, optionId=always)`。
opencode 仍 `cancelled`，是 #14301 的另一半，不是 UI 映射问题。
