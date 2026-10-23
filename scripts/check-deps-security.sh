#!/usr/bin/env bash
#
# 依赖安全闸：**解析后的** Netty / Ktor 版本里，不许留已知有漏洞的版本。
#
# 为什么不是"看 build.gradle.kts 里写了啥" ✗：
#   真正跑起来的是**解析后**的版本 —— 传递依赖会把版本拉回去。
#   2026-10-23 实测：Ktor 2.3.12 会把 netty 4.1.111.Final 拉进来，
#   而 OSV 对 4.1.111 报了 8 条 codec-http2 / 6 条 handler / 2 条 common
#   的已知漏洞（HTTP/2 与 TLS 处理器那几类 DoS / 信息泄露）。
#   ⇒ 只在 build 文件里写 BOM 不够，必须有一步**读解析结果**。
#
# 已知必须满足：
#   · io.netty:netty-* 4.1.x ≥ 4.1.139（OSV 对该版本 0 条）
#   · io.ktor:ktor-server-* / ktor-client-* 2.x ≥ 2.3.13
#     （2.3.12 有 CVE-2024-49580，HttpCache 响应信息泄露）
#   · App 侧 io.ktor:ktor-client-* 3.x ≥ 3.2.3
#
# 版本一升级就改这里的最小值；不要改成"包含某个字符串"（那会漏掉 4.1.39 这种）。
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
[ -x "$JAVA_HOME/bin/java" ] || {
    echo "❌ 找不到 JDK：${JAVA_HOME}（先 export JAVA_HOME=…）" >&2
    exit 2
}

fail=0
tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT

echo "==> 解析 daemon 的运行时依赖…"
if ! ./gradlew :daemon:dependencies --configuration runtimeClasspath --console=plain >"$tmp" 2>&1; then
    echo "❌ 解析依赖失败（不是"没漏洞"，是这一步没跑成）：" >&2
    tail -20 "$tmp" >&2
    exit 2
fi

# ── Netty 4.1.x 必须 ≥ 4.1.139 ──────────────────────────────────
# 依赖树会写成 `…:4.1.111.Final -> 4.1.139.Final`（前面是"请求的"，后面才是"解析到的"）
netty_versions="$(grep -oE 'io\.netty:netty-[a-z0-9-]+:[0-9]+\.[0-9]+\.[0-9]+\.Final( -> [0-9]+\.[0-9]+\.[0-9]+\.Final)?' "$tmp" \
    | sed -E 's/.* -> //' | grep -oE '[0-9]+\.[0-9]+\.[0-9]+' | sort -V | uniq)"
if [ -z "$netty_versions" ]; then
    echo "⚠️  一条 netty 都没解析到 —— 检查本身可能失效了（依赖改名了？）" >&2
    exit 2
fi
for v in $netty_versions; do
    case "$v" in
        4.1.*)
            patch="${v#4.1.}"
            if [ "$patch" -lt 139 ]; then
                echo "❌ Netty $v 是已知有漏洞的版本（要求 4.1.x ≥ 4.1.139）" >&2
                fail=1
            fi
            ;;
        *) : ;;   # 4.2+ / 5.x：更新的大版本，放行
    esac
done
[ "$fail" -eq 0 ] && echo "  ✓ Netty 版本：$(printf '%s ' "$netty_versions")（4.1.x 要求 ≥ 139）"

# ── Ktor 2.x 必须 ≥ 2.3.13 ─────────────────────────────────────
ktor_versions="$(grep -oE 'io\.ktor:ktor-(server|client)-[a-z0-9-]+:2\.[0-9]+\.[0-9]+(-[A-Za-z0-9.]+)?( -> [0-9]+\.[0-9]+\.[0-9]+(-[A-Za-z0-9.]+)?)?' "$tmp" \
    | sed -E 's/.* -> //' | grep -oE '[0-9]+\.[0-9]+\.[0-9]+' | sort -V | uniq)"
if [ -n "$ktor_versions" ]; then
    bad_ktor=0
    for v in $ktor_versions; do
        # 小于 2.3.13 的版本排完序会在最前面；等于/大于则 2.3.13 在最前
        if [ "$(printf '%s\n2.3.13\n' "$v" | sort -V | head -1)" != "2.3.13" ]; then
            echo "❌ Ktor 2.x 解析到 ${v}（< 2.3.13，有 CVE-2024-49580）" >&2
            bad_ktor=1
            fail=1
        fi
    done
    [ "$bad_ktor" -eq 0 ] && echo "  ✓ Ktor 2.x 版本：$(printf '%s ' "$ktor_versions")"
else
    echo "⚠️  没解析到 Ktor 2.x（daemon 不应该）—— 检查本身可能失效了" >&2
    exit 2
fi

# ── App 侧 Ktor 3.x 必须 ≥ 3.2.3（静态检查；app 是独立构建）────
if grep -RqE 'io\.ktor:ktor-client-(core|cio|websockets|darwin):3\.[01]\.' \
    app/shared/build.gradle.kts app/androidApp/build.gradle.kts 2>/dev/null; then
    echo "❌ App 侧还在用 Ktor 3.0.x / 3.1.x（要求 ≥ 3.2.3）" >&2
    grep -RhnE 'io\.ktor:ktor-client-' app/shared/build.gradle.kts app/androidApp/build.gradle.kts >&2
    fail=1
else
    echo "  ✓ App 侧 Ktor 3.x 已 ≥ 3.2.3（静态）"
fi

if [ "$fail" -ne 0 ]; then
    echo "" >&2
    echo "→ 升级到 daemon/build.gradle.kts 里 BOM 钉住的版本；别只改 Ktor（传递依赖会把 Netty 拉回去）。" >&2
    exit 1
fi

echo "依赖安全闸通过"
