#!/usr/bin/env bash
#
# AirControl 钩子桥（L2 接入，ADR-8）
#
# Claude Code 在 PreToolUse 时调用本脚本，把工具调用报文经 stdin 递过来；
# 本脚本转发给 daemon，daemon 再递给手机；手机点了批准/拒绝后原样回灌。
#
# 设计纪律：**任何异常都输出 `{}`（没意见），交还 Claude Code 自己的确认流程。**
# 管道永不替 CLI 裁决——见 docs/scope-and-differentiation.md §4.2。
#
# 环境变量：
#   AIRCONTROL_DAEMON_PORT   daemon 的 --ws-port，默认 8080
#   AIRCONTROL_HOOK_TIMEOUT  等待上限秒数，默认 60（应 > daemon 的 45s 审批超时）
#   AIRCONTROL_HOME          ~/.aircontrol 的位置，默认 $HOME/.aircontrol
set -u

PORT="${AIRCONTROL_DAEMON_PORT:-8080}"
TIMEOUT="${AIRCONTROL_HOOK_TIMEOUT:-60}"

# 钩子桥的共享密钥：daemon 启动时生成，只有属主可读。
#
# 为什么要有它：/hook/permission 以前**完全没有认证**，任何能碰到端口的东西
# （包括用户随手打开的网页——一个 text/plain 的简单请求就够，不需要预检）
# 都能伪造审批提示、改接入层状态、读走用户点的结果。
#
# 读不到密钥就照常输出 `{}`——**绝不阻断用户**，这是本脚本的第一纪律。
TOKEN_FILE="${AIRCONTROL_HOME:-$HOME/.aircontrol}/hook-token"
TOKEN=""
[ -r "$TOKEN_FILE" ] && TOKEN="$(cat "$TOKEN_FILE" 2>/dev/null || true)"

BODY="$(cat)" || { printf '{}'; exit 0; }

RESP="$(printf '%s' "$BODY" | curl -sS --max-time "$TIMEOUT" \
    -H 'Content-Type: application/json' \
    -H "X-AirControl-Hook-Token: ${TOKEN}" \
    --data-binary @- \
    "http://127.0.0.1:${PORT}/hook/permission" 2>/dev/null)" || RESP=""

if [ -z "$RESP" ]; then
    # daemon 没起、手机没连、网络不通——一律交还 CLI，不阻断用户
    printf '{}'
else
    printf '%s' "$RESP"
fi

exit 0
