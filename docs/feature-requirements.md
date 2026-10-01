# 功能需求：对标业界手机Client客户端

> 调研时间 2026-09-09。对标 Claude Code Remote Control / Dispatch / Agent View、OpenAI Codex Remote + Cloud、
> Cursor iOS、GitHub Copilot coding agent、Devin、Replit Agent 4、Google Jules、Amp、Factory，
> 以及第三方「通用管道」生态（Happy、Paseo、VibeTunnel、purplemux、MobileCLI、OpenACP 等）。
> 上游：[overview.md](overview.md)、[architecture.md](architecture.md)、[protocol.md](protocol.md)、[roadmap-review.md](roadmap-review.md)
> ⚠️ 本文第 2–4 节是「业界有什么」的客观调研；**要不要做，以
> [scope-and-differentiation.md](scope-and-differentiation.md)（我们是管道）为准**。
> 第 5 节已按该边界过滤。

## 1. 一句话结论

**手机Client客户端的核心不是「把终端搬到手机上」，而是「结构化事件 + 审批 + 通知」。**
我们文档目前的骨架偏终端渲染，恰恰把这三件最重要的事写得最薄。

## 2. 行业共识：合格产品都有的八件事

| # | 能力 | 谁在做 | 我们的文档 |
|---|---|---|---|
| 1 | **扫码/免端口转发配对**（出站中继或 E2E 隧道） | Claude Code、Codex(QR)、Cursor、Happy、Factory | ✅ ADR-5 已写 |
| 2 | **推送通知**：需输入 / 完成 / 失败，且能**深链回会话** | 几乎全部 | ❌ **完全没有** |
| 3 | **远程批准/拒绝**工具调用与命令 | 全部（含第三方管道） | ⚠️ 仅作为帧类型提及（protocol §2），无交互设计 |
| 4 | 发指令 / 中途干预 / 回答追问 | 全部 | ⚠️ 有「Prompt」帧，追问无设计 |
| 5 | **看结果**：diff、文件改动、终端输出、截图 | 全部（深度差异大） | ⚠️ 终端✅、截图✅、**diff/文件无**（overview 明确「大段 Diff 属于桌面」） |
| 6 | **会话列表 + 挂接已有会话**（不是只能新建） | 全部 | ⚠️ protocol §2 有「会话队列」快照帧，无功能设计；G4 推到 Phase 2 |
| 7 | 实时进度 | 全部 | ✅ 流式渲染（protocol §5） |
| 8 | 锁屏/切网后重连 | 全部 | ✅ 已实现（protocol §4.1-4.3，本轮已落地） |

## 3. 差异化：有它才「好用」

| # | 能力 | 代表 | 价值 |
|---|---|---|---|
| 1 | **通知里直接带 Approve/Deny 按钮** | MobileCLI、purplemux、OpenACP | 人不在电脑前时，通知本身就是操作入口 |
| 2 | **批准前能看到完整命令/diff**（可展开，不截断） | Copilot/Cursor 原生 diff；Claude Code iOS 截断到 ~100 字符是公认痛点 | 盲批 = 安全漏洞 |
| 3 | 多会话 / 多机器切换 | Codex(hosts+chats)、Claude Code(device cards, capacity 32)、Happy | 一机多智能体、多机并存 |
| 4 | 任务队列 / 看板 | Copilot Agents tab、Replit Agent 4、Vibe Kanban | 「一屏看所有在跑的东西」 |
| 5 | **计划审批门**（先批计划再写码） | Devin、Jules、Cursor Plan Mode | 大任务先对齐再动手 |
| 6 | 成本 / token / 用量可见 | VibeTunnel、Codex `turn/completed`、OpenACP | 自主 agent 否则是张空白支票 |
| 7 | 每会话 worktree 隔离 | Claude Code、Conductor、Paseo | 并行 agent 不互相踩 |
| 8 | 笔记本休眠后的云端逃生舱 | Cursor local↔cloud、Codex cloud、Claude Code web | 厂商独占，第三方只能驱动 |
| 9 | 自动批准规则 / 允许清单 | Copilot firewall、Claude Code hooks、Happy `--permission-mode` | 减少卡壳 |
| 10 | 文件浏览 / 裸终端逃生口 | 第三方管道普遍有；Claude Code 官方Client客户端只有聊天 | 兜底 |

**新兴**：语音（Happy/Paseo/Replit）、图片附件入会话（Claude Code/Cursor）、Live Activities 锁屏状态（Replit/Cursor/Copilot）、多人协作（Amp/Devin）、定时/触发器（Amp/Devin/Paseo）、编排 agent（Devin/Amp）。

## 4. 最要紧的一条：行业走的是「结构化协议」，不是「抓终端」

调研里对 PTY/tmux 抓屏的评价很直接：

> *"PTY/tmux wrapping — the fallback when there's no protocol: attach to the terminal, parse ANSI, inject keystrokes.
> Works universally, **breaks on TUI changes, gives no structured diff or cost data**."*

而业界正在收敛到**带审批语义的协议**：

| 协议/接缝 | 关键能力 |
|---|---|
| **ACP（Agent Client Protocol）** | JSON-RPC 2.0，`session/request_permission` 审批；**Streamable HTTP + WebSocket 传输 RFD 已 Active**，明确面向远程/Client客户端，支持 `session/load` 恢复。约 37 个 agent 实现 |
| **Codex `app-server`** | JSON-RPC over stdio/WS，`execCommandApproval` / `applyPatchApproval` **不答就挂起**——第三方Client客户端的标准接缝 |
| **Claude Code hooks** | `PreToolUse`（allow/deny/ask）、`PermissionRequest`、`Notification`（`permission_prompt`/`idle_prompt`/`elicitation_dialog`）、`Stop` |

**对我们的直接冲击**：
1. 我们文档的 `SSH + tmux + xterm.js` 是**兜底层**，不是主线；主线应该是「能协议化就协议化，协议不到再抓终端」。
2. **审批**在协议里是**一等公民**（`session/request_permission`），而我们只把它当一种帧类型。
3. **成本/token** 只有协议层才拿得到；抓终端永远拿不到。
4. 我们自称的差异化「切换智能体机制兼容任意 CLI」**已被削弱**：ACP 已覆盖 37 个 agent、Paseo 号称 30+，通用管道生态本身就是「切换智能体」。

## 5. 差距清单（已按「是不是管道的活」过滤）

> ⚠️ 上一版这里把「业界有什么」直接当成「我们要做什么」，偏离了管道定位。
> 现按 [scope-and-differentiation.md](scope-and-differentiation.md) 第 4 节重新过滤。

### 5.1 管道的活 —— 要补的（按优先级）

| 优先级 | 缺什么 | 现状 | 建议落点 |
|---|---|---|---|
| P0 | ~~**通知**（CLI 在等输入/跑完/异常退出 → 摇醒人）~~ | ✅ **已实现** | 见 5.1.2 |
| P0 | ~~**审批转达**（带完整命令文本）~~ | ✅ **已实现** | 见下 |
| P0 | ~~**协议化接入** + PTY 兜底~~ | ✅ **L2 已打通** | 见下 |
| P1 | **追问转达**（elicitation / AskUserQuestion） | 无 | Phase 1（与审批同一套交互） |
| P1 | ~~会话列表 / 挂接已有会话 / 多机器~~ | ✅ **已实现**（见 5.1.3 / 5.1.4） | 完成 |
| P1 | 成本/token **显示**（照实显示 CLI 报的数） | 无 | Phase 2（协议化后自然可得） |
| P2 | 语音、图片附件 | 无 | Phase 3+ |

### 5.1.1 已完成：审批转达 + 协议化接入（2026-09-10）

阶梯（[integration-strategy.md](integration-strategy.md)）已落地到**两边**并真机验证：

- **L2 已打通**：Claude Code `PreToolUse` 钩子 → daemon `/hook/permission` → 手机弹出的审批卡片（带**完整命令文本**）→ 点批准 → 钩子拿到 `permissionDecision: allow`；
- **L4 兜底不弱于今天**：原有终端链路 29 个用例全绿，任何情况下不弱于实施前；
- **能力级降级**：daemon 下发 `capabilities`，手机按 `approvals` 决定是否显示批准入口；
- **接入层对用户可见**：状态栏显示 `已连接 · claude-hooks` / `· pty`；
- **不替 CLI 裁决**：无手机、断线、超时一律返回 `{}`（没意见），交还 CLI 自身策略；
- 依赖探测未完成的部分（ACP、Codex app-server）仍在阶梯上方待接。

> 真机实测：emulator-5554 上点「批准」，钩子返回
> `{"hookSpecificOutput":{"permissionDecision":"allow",...}}`。

### 5.1.2 已完成：通知 + 前台保活（2026-09-10）

业界共识里排第一的能力（带深链的可操作通知），也是「人不必一直盯着屏幕」的兑现点：

- **通知**：智能体在等批准（高优先级，展开可见完整命令）/ 智能体已退出。信号源分别是审批帧与 `agent_state`（ADR-6 的进程观测）；
- **深链**：点通知回到 App，审批卡片就在首页；
- **前台保活**（protocol.md §4.4）：连接时起前台服务保住进程，断开时收掉；
- **会话提到应用级**：这是保活的实质——会话原归页面持有，Activity 被系统回收再回来就「未连接、终端空、待批审批丢失」，尽管进程还活着。现在页面只是订阅者。

> 真机实测：按 Home 进后台 → 钩子触发 → 通知栏出现「智能体在等你批准 Bash：
> terraform apply -auto-approve」→ 点通知回到 App，**连接与待批审批都还在** →
> 点批准 → 钩子拿到 allow。

### 5.1.3 已完成：一机多智能体（2026-09-10）

会话清单 + 切换。用 protocol.md §2 定义的**快照帧**承载（整体覆盖、不进事件日志）。

- daemon：`tmux list-windows` 生成清单，连接时推一次、变化时重推；处理 `switch_session`
- App：会话芯片条，显示每个会话里跑的是什么智能体，当前会话高亮

**术语按文档走**：对用户暴露的是「会话」，tmux 窗口是实现细节——
去 SSH 化要求界面不出现 tmux 概念。

> 实测：`tmux new-window` 开出第二个会话 → 手机出现两个芯片 → 点击切换 →
> **tmux 状态栏也跟着切了**（0:zsh 变蓝），终端画面随之更新。

**没做的**：多机器（一台手机连多台Server服务端）——见 5.1.4，已完成。

### 5.1.4 已完成：多机器（2026-09-10）

一台手机连多台Server服务端。两个层次的模型：

| 层 | 是什么 | 行为 |
|---|---|---|
| **设备** | 一台跑着 daemon 的电脑 | **同时**保持连接 |
| **会话** | 某台设备上的一个智能体 | 见 5.1.3 |

**为什么必须同时连、而不是切来切去**：通知要来自所有设备——
A 机器上的智能体跑完了、或卡在审批上，你正在看 B 机器，**也该被摇醒**。
这是多机器的全部价值。

> 实测：当前设备是 A 时，从 B 触发的审批**照样弹出通知**
> （「智能体在等你批准 Bash：rm -rf /srv/prod-data」）。
> 切换设备时终端也跟着换（daemon 日志可见 attach→detach→再 attach）。

**细节**：daemon 在 `capabilities` 里自报主机名，手机靠「主机名:端口」区分设备（比 IP 友好）；
`addDevice` 幂等（同一个 host:port 重复连接不会建立两条）。
**未做**：设备清单只在内存里，重启 App 会丢——持久化留给下一步。

> 说明：**不为Client客户端私增上游协议之外的 RPC**（roadmap §4.5、protocol §6）——
> 协议化接入走的正是 CLI 自身协议（ACP / app-server / hooks），与该条 Non-Goal 同向，不是违逆。

### 5.2 只是「转达」——CLI 有就暴露，我们不实现

| 能力 | 我们的位置 |
|---|---|
| 计划审批门 | CLI 有 → 转达成手机上的一个动作 |
| 自动批准规则 / 允许清单 | 把 CLI 的开关暴露成手机上的开关，**裁决在 CLI** |

### 5.3 划掉 —— 不是管道的活

| 能力 | 归属 |
|---|---|
| 云端沙箱执行、draft PR、CI 流水线 | 厂商（Codex Cloud / Copilot / Jules）——我们只驱动本地/自有算力节点 |
| 每会话 worktree 隔离 | CLI 自身（Claude Code `--spawn worktree`） |
| diff 深度解析与在线编辑 | 桌面（overview §5 明确） |
| 成本/token 计算与限额 | CLI 的账——我们只显示 |
| 多人协作 / 编排 agent / 定时触发 | Agent 层 |
| OS 级 Live Activities | 平台壳；我们做到本地通知 + 深链即可 |

## 6. 对我们的三条红线的影响

| 红线 | 冲击 | 处置建议 |
|---|---|---|
| 管道与水源（不造 Agent） | 不变，但「管道」要会**说协议**，不能只会抓屏 | 保留红线，升级管道能力 |
| Vibe 化操作（去 SSH 化） | 得到强验证：业界全是「通知 + 一键批准」，不是敲终端 | 强化，审批交互是主界面 |
| 知情即控制（流量透明） | 业界把「成本/token 可见」当作刚需，我们只统计链路流量 | **扩展为「流量 + 成本」双透明** |

## 7. 差异化要重新定义

原差异化「任意 CLI + 终端级透明渲染」被行业追平/削弱后，可守的点变成：

1. **协议化 + 抓终端双模**：能协议的走结构化审批，不能协议的仍能用（业界多数只做其一）；
2. **一机多智能体**：不是「支持 30 个 agent 的列表」，而是**多个会话并行，各跑各的 CLI**——
   一个会话里跑 claude、另一个跑 codex，**互不影响**；
   **切换智能体 = 选一套配置新开一个会话**，而不是在同一个会话里把 AI 换掉。
   > ✅ **现状：已实现。** 旧文档把这条写成「同一会话里热切换智能体」，**那是描述错了**。
   > 之所以是多开而不是热切换，是**设计上就要这样**：每个会话独立才能并行；
   > 热切换会中断当前任务，反而更差。见 [roadmap.md](roadmap.md) §4.1 第 1 条。
3. **Server服务端自持**：不依赖厂商云（Codex/Cursor/Jules 的云端能力是厂商独占，我们做不到，但也不受其限）；
4. **成本 + 流量双透明**：比「只显示 token」更贴「知情即控制」。

---

## 附：主要来源

- Claude Code：[mobile](https://code.claude.com/docs/en/mobile)、[remote-control](https://code.claude.com/docs/en/remote-control)、[agent-view](https://code.claude.com/docs/en/agent-view)、[hooks](https://code.claude.com/docs/en/hooks)
- Codex：[remote-connections](https://learn.chatgpt.com/docs/remote-connections)、[cloud](https://learn.chatgpt.com/docs/cloud)
- Cursor：[iOS changelog](https://cursor.com/changelog/ios-mobile-app)
- Copilot：[cloud agent on mobile](https://docs.github.com/en/copilot/how-tos/use-copilot-agents/cloud-agent/use-cloud-agent-on-mobile)、[firewall](https://docs.github.com/en/copilot/how-tos/use-copilot-agents/coding-agent/customize-the-agent-firewall)
- Devin：[Slack](https://docs.devin.ai/integrations/slack)
- ACP：[Streamable HTTP + WebSocket transport RFD](https://agentclientprotocol.com/rfds/streamable-http-websocket-transport)
- 第三方管道：[Happy](https://github.com/slopus/happy)、[Paseo](https://github.com/getpaseo/paseo)、[VibeTunnel](https://docs.vibetunnel.sh/docs/spec)、[purplemux](https://subicura.com/purplemux/docs/permission-prompts/)、[OpenACP](https://www.npmjs.com/package/@openacp/cli)
