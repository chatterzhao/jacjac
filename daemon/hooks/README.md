# 钩子桥：让手机批准 Claude Code 的工具调用

这是 L2 接入（[ADR-8](../../docs/architecture.md) / [接入策略](../../docs/integration-strategy.md)）的落地件：
把 Claude Code 的 `PreToolUse` 请求递给 daemon → 手机点批准/拒绝 → 结果回灌 CLI。

## 1. 装

```bash
chmod +x daemon/hooks/aircontrol-hook.sh

# 项目级（放在目标项目的 .claude/settings.json）
mkdir -p .claude
cat >> .claude/settings.json <<'JSON'
{
  "hooks": {
    "PreToolUse": [
      {
        "matcher": "Bash",
        "hooks": [
          { "type": "command", "command": "/绝对路径/daemon/hooks/aircontrol-hook.sh" }
        ]
      }
    ]
  }
}
JSON
```

`matcher` 决定哪些工具要经过手机：`Bash` 只拦命令执行；改成 `*` 则拦截全部工具。
建议先只拦 `Bash`，确认链路后再放宽。

> 也可以放 `~/.claude/settings.json` 全局生效；那样每个项目都会走手机审批。

## 2. 跑

```bash
# 终端 1：daemon（会打印它选了哪一层接入）
./daemon/build/install/daemon/bin/daemon --ws-port 8080 --pin 1234 --session mywork

# 终端 2：该会话里跑 Claude Code
tmux attach -t mywork
claude

# 手机：App 连上 8080
```

然后让 Claude Code 执行一条命令——手机上会弹出带**完整命令文本**的批准卡片。

## 3. 行为边界（重要）

| 情况 | 行为 |
|---|---|
| 手机点了批准 | 回灌 `permissionDecision: allow`，命令执行 |
| 手机点了拒绝 | 回灌 `permissionDecision: deny`，Claude Code 收到拒绝理由 |
| 手机没连 / 连了不给决定（45s 超时） | 回灌 `{}`（**没意见**），交还 Claude Code 自己的确认流程 |
| 手机中途断线 | 在途审批作废，同上——**不当作拒绝** |
| daemon 没起 / 网络不通 | 脚本输出 `{}`，不阻断用户 |

**管道永不替 CLI 裁决**：我们只负责把请求递到人面前、把回答送回去。
超时后的默认策略由 CLI 自己决定。

## 4. 排障

```bash
# 确认 daemon 的钩子端点活着（没有手机在线时应返回 {}）
curl -s -X POST -H 'Content-Type: application/json' \
  -d '{"hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"echo hi"}}' \
  http://127.0.0.1:8080/hook/permission
# 期望：{}
```

daemon 侧日志会打出 `接入层 claude-hooks：探测到智能体 'claude'，选 claude-hooks` 与
`[daemon] <- ApprovalDecision`。
