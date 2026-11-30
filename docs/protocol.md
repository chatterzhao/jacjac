# AirControl 通信协议

> 上游文档：[README.md](README.md)、[architecture.md](architecture.md)（ADR-3/5/7）
> 状态标记：`[原稿]` = 讨论稿既有定义；`[补充]` = 参考实现（见 [references.md](references.md)）吸收后新增，需评审转正
>
> **任务层（AHP，2026-11-27 更新）**：`host_runtimes_refresh` / `host_runtimes` / `host_tasks` /
> `task_new` / `task_prompt` / `task_cancel` / `task_attach` / `task_approve` 已并入 §1.2。
> P1 已实现独立 ACP 会话、流式事件与任务审批；边界见 [three-views-and-task-model.md](three-views-and-task-model.md) §7.1。
>
> 本文档体例对标 `references/deepseek-harness-mobile/docs/app-host-protocol.md`：区分“协议有”与“Client客户端已实现”，并维护“明确不接”清单。

## 1. 消息信封（IDL）`[原稿]`

Phase 0 首日必须定稿，纯 Kotlin data class：

```kotlin
enum class PayloadType { COMMAND, FILE_LIST, SCREEN_REQ, ERROR, STATUS, CAP_SCREEN_UNSUPPORTED }

data class AirControlMessage(
    val req_id: String,        // 追踪生命周期
    val session_token: String, // 绑定设备与 tmux
    val type: PayloadType,
    val payload: String        // JSON 或 Base64
)
```

`[补充]` 宽类型容错原则：`payload` 的内部结构由各业务包负责，解析端**不得假设所有帧严格符合固定 data class**——保留未知字段，解析失败时降级（记日志、跳过该帧），绝不让整条事件流中断。

### 1.1 接入能力与审批帧 `[补充]`

Phase 1 引入（见 [integration-strategy.md](integration-strategy.md) ADR-8）。实际线协议用 sealed + `type` 判别符，
下列为帧语义：

| 帧 | 方向 | 语义 |
|---|---|---|
| `capabilities` | daemon→Client客户端 | 认证通过后立即推送：`integration` / `verified` / `approvals` / `cost`。手机**按能力适配 UI** |
| `approval_request` | daemon→Client客户端 | 一个等待人工决定的批准请求，daemon 侧**阻塞**中。`detail` 必须是完整命令/改动文本，**不截断** |
| `approval_decision` | Client客户端→daemon | 对该请求的批准/拒绝 |
| `agent_state` | daemon→Client客户端 | 智能体起落：`running` / `command` / `atMs`。由 true 变 false 即「跑完或异常退出」——**只报事实，不判断成败** |

三条约定：

- **裁决权在 CLI**：daemon 只负责把请求递到人面前、把回答送回去。超时、无Client客户端、断线一律返回「没意见」，交还 CLI 自身策略；
- **待决审批是快照帧**：重连后Client客户端必须立刻知道「有一个审批在等我」，这不能靠回放增量帧得到（见第 2 节）；
- **接入层是智能体的属性**：切换智能体后能力会变，daemon 持续重估并**重推 `capabilities`**。

### 1.2 任务层（AHP）`[已实现]`

| 帧 | 方向 | 当前语义 |
|---|---|---|
| `host_runtimes_refresh` | Client客户端→daemon | 重新探测 PATH + `--version`；每个 CLI 最多 3 秒 |
| `host_runtimes` | daemon→Client客户端 | 运行时目录快照；`health=failed/unknown` 必须带可读原因 |
| `host_tasks` | daemon→Client客户端 | 任务列表快照；含 `state`、`attempts`、`canSwitchRuntime`、`pendingApprovalRequestId` |
| `task_new` | Client客户端→daemon | 校验运行时已安装且有真实 ACP 适配器后创建 `idle` 任务；**不启动 ACP，不增加 attempt** |
| `task_prompt` | Client客户端→daemon | 文本与图片不能同时为空；启动真实 attempt 与独立 ACP 会话；同一任务同时只允许一轮 |
| `task_cancel` | Client客户端→daemon | 停止当前轮次并清理该任务待审批；取消先于 prompt 写线时不会漏发 |
| `task_attach` | Client客户端→daemon | 返回任务快照；有会话时补发状态、历史与待审批 |
| `task_approve` | Client客户端→daemon | 必须匹配当前 pending request ID；同一请求只生效一次；拒绝会结束 attempt 并主动取消 agent 轮次 |

任务参数错误返回 `error(code="E_TASK_INVALID", message=可读原因, taskId=可选)`。未知 runtime、未安装、探测失败或没有 ACP 适配器的 runtime
都不能创建任务；后者界面显示“仅终端”。`running` 只在真实 attempt 启动后出现。任务执行的 `acp_state` / `acp_event` / `acp_history` /
`acp_turn_done` 与 `approval_request` 可带 `taskId`；为空时仍走原有转录视图。`task_approve` 显式传入的 `optionId`
必须存在且与 `allow` 的允许/拒绝语义一致，否则返回 `E_TASK_APPROVAL_STALE`，不改变任务状态。

| 错误码 | 语义 |
|---|---|
| `E_TASK_INVALID` | 任务不存在、参数无效、运行时不可用或没有 ACP 适配器 |
| `E_TASK_BUSY` | 同一任务已有未结束的轮次；不排队、不覆盖 |
| `E_TASK_FAILED` | ACP 启动、握手或执行失败 |
| `E_TASK_APPROVAL_STALE` | 审批请求不存在、已处理、已超时，或选项与决定矛盾 |

## 2. 通道与快照/增量分流 `[补充]`

双通道（SSH + WebSocket）之上，帧按语义分两类：

| 类别 | 例子 | 恢复策略 |
|---|---|---|
| 快照帧 | 会话队列、后台任务列表 | 整体覆盖本地状态；**不进事件日志**，断线重连不能靠回放恢复，必须重新请求最新快照 |
| 增量帧 | 终端输出、工具事件、审批请求 | 带 `seq` 序号；断线重连后按上次 `seq` 补拉遗漏 |

`session_token` 与 tmux 会话一一绑定；多设备/多会话模型在 Phase 2 定义（G4）。

## 3. 错误码字典 `[原稿]` + `[补充]` 分段扩容

分段规则：`E0xx` 通道/连接、`E1xx` CLI 生命周期、`E2xx` 系统能力。

| 码 | 含义 | UI 提示 | 分段 |
|---|---|---|---|
| E001 | CLI_NOT_FOUND | 未检测到 Claude Code，请安装或切换智能体 | E1xx |
| E002 | WORKSPACE_NO_PERMISSION | Daemon 无法写入工作目录 | E2xx |
| E003 | SCREEN_CAPTURE_PERMISSION_DENIED | 请授权屏幕录制权限 | E2xx |
| E004 | TMUX_NOT_FOUND | 当前环境无 tmux，已降级为裸 Shell，不支持断线保持 | E1xx |
| E005 | WS_DISCONNECTED | 连接已断开，正在重连… | E0xx |
| E006 | GENERATION_CANCELLED | 请求所属连接已失效，已自动放弃 | E0xx |
| E007 | CLI_EXIT_ABNORMAL | 智能体异常退出，可一键切换 CLI 重试 | E1xx |
| E008 | RELAY_UNREACHABLE | 无法连接中转服务，请检查网络 | E0xx |

## 4. 连接与重连状态机 `[补充]`

对标 DSH Mobile 的完整闭环（其源码见 `references/deepseek-harness-mobile`），AirControl 的 Remote Control 连接遵循同一套原则：

### 4.1 世代号（Generation）

- 每个连接世代持有单调递增的 `generation`，请求 ID 编入世代：`req_id = "ac-g{generation}-{seq}"`。
- 断线后 `generation++`；旧世代的在途请求统一以 `E006 GENERATION_CANCELLED` 结束回调，**绝不写入新世代的状态**。
- 页面/UI 层用连接守门类（对标 `DshConnectionCoordinator`，约 30 行）：回调带世代+模式双校验，防止旧连接、旧模式的异步回调串台。

### 4.2 就绪顺序（productReady 前缓冲一切）

1. 并行建立 SSH 与 WebSocket 双通道；
2. 执行握手（对标 `host.describe`）；
3. 并行拉取基线快照（会话列表、设备状态）；
4. READY 后冲刷缓冲帧、放行排队中的请求。

断开后延迟约 1 秒自动重连（SSH 断线视为假死，Phase 2 落地）。

### 4.3 重连 = 恢复观察，不是重新执行

断线期间智能体仍在 tmux 里跑。重连后：

1. 重建 SSH / 隧道；
2. 按上次 `seq` 补回遗漏的增量帧；
3. 拉一次会话历史对齐时间线；
4. 用最新快照覆盖队列/任务状态；
5. 若智能体仍在运行，**挂接（adopt）现有会话流继续观察**，不重发用户 Prompt。

### 4.4 前台保活

Client客户端网络切换、锁屏、切后台都会断流。参考实现用 Android 前台服务保活 SSH/隧道；AirControl 在 Phase 2 引入同等机制，并把“系统回收后自动重连 + 历史恢复”作为验收项（见 [roadmap.md](roadmap.md)）。

## 5. 流式渲染约定 `[补充]`

终端输出与流式文本共用一套增量渲染策略（对标 `DshIncrementalMarkdown`）：

- 已封口的块冻结 AST 快照，不再重解析；每帧只解析未封口尾部；
- 未闭合代码围栏只在解析副本中补闭合，display-only、永不真正封口；
- 已封口前缀失配时整段重同步（resync）；
- 16ms 合帧，避免每个小 chunk 触发一次刷新。

## 6. 明确不接清单 `[补充]`

对标参考实现体例，防止范围蔓延：

- 不为Client客户端自造官方协议之外的 RPC（切换智能体适配各 CLI 时，优先走 CLI 自身协议，并锁定已验证版本 tag）；
- 不做后台限流（知情即控制）；
- 不在Client客户端存储 AI 服务密钥；
- 多平台工作区同步协议不在 MVP 范围（远期，见 overview.md 第 6 节）。
