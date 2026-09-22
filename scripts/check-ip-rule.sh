#!/usr/bin/env bash
#
# 守卫：IP 规则的五种输入必须判对。
#
# ## 为什么需要它
#
# 这条规则**真实拦住过一次发版**（0.1.54）—— 而那次是**误报**：
# jpackage 元数据里的 `version="17.0.20.1"`（JDK 版本号）被当成了真实 IP。
# 规则改了之后必须钉住：**该拦的还拦、误报的不再拦**。
#
# 规则本身在 scripts/scan-ips.sh（抽出来就是为了能单测）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fail=0

# check <说明> <内容> <期望：hit|clean>
check() {
    local what="$1" content="$2" want="$3"
    printf '%s' "$content" > "$TMP/x"
    if ./scripts/scan-ips.sh "$TMP/x" >"$TMP/out" 2>&1; then got=clean; else got=hit; fi
    if [ "$got" = "$want" ]; then
        echo "   ✓ $what"
    else
        echo "   ❌ ${what}（期望 ${want}，实际 ${got}）" >&2
        sed 's/^/        /' "$TMP/out" >&2
        fail=1
    fi
}

echo "── IP 规则"
# 该拦的
check "真实公网地址要拦"            '连接 116.169.71.200 试试'                       hit
check "Tailscale 地址也要拦"        'host=100.118.136.81'                           hit
# 不该拦的（两类误报 + 安全段）
check "JDK 版本号不算 IP（实测误报）" '<jpackage-state version="17.0.20.1">'        clean
check "压缩数据里的 0.x.x.x 不算"    $'\x00\x01 0.2.1.3 \x02'                        clean
check "RFC 5737 文档段是安全的"      '示例 192.0.2.10 与 198.51.100.7 与 203.0.113.9' clean
check "回环与通配地址是安全的"        '127.0.0.1 / 0.0.0.0 都是安全的'                 clean

[ "$fail" = "1" ] && { echo "❌ IP 规则判错了" >&2; exit 1; }
echo "✅ IP 规则六种输入都判对了"
