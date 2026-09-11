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
set -u

PORT="${AIRCONTROL_DAEMON_PORT:-8080}"
TIMEOUT="${AIRCONTROL_HOOK_TIMEOUT:-60}"

BODY="$(cat)" || { printf '{}'; exit 0; }

RESP="$(printf '%s' "$BODY" | curl -sS --max-time "$TIMEOUT" \
    -H 'Content-Type: application/json' \
    --data-binary @- \
    "http://127.0.0.1:${PORT}/hook/permission" 2>/dev/null)" || RESP=""

if [ -z "$RESP" ]; then
    # daemon 没起、手机没连、网络不通——一律交还 CLI，不阻断用户
    printf '{}'
else
    printf '%s' "$RESP"
fi

exit 0
