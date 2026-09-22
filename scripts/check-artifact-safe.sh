#!/usr/bin/env bash
#
# 构建期的**产物内容**敏感数据检查。
#
# ## 为什么要在构建时也扫一遍（发布脚本那一道不够）
#
# 发布脚本的安全闸只能扫"能解开的东西"：
#   - `*.zip` / `*.apk` → 解开扫，**完整**；
#   - `*.dmg` / `*.deb` / `*.msi` → 压缩格式，只能扫**未压缩的部分**，等于漏大半。
#
# 而**安装器的内容，就是它被打出来之前的那份 app-image**（一堆 jar）。
# 所以在构建时扫那份目录，等于把安装器的内容**完整**扫了一遍 ——
# 不需要去解 dmg/deb/msi，也不用在每种平台上装额外的解包工具。
#
# ## 规则只有一份
#
# 与发布脚本共用 `scripts/sensitive-patterns.txt`。**规则文件不在就中止**，
# 绝不"因为找不到规则而通过" —— 那等于把防线变成装饰。
#
# 用法：scripts/check-artifact-safe.sh <路径...>（文件或目录）
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

PATTERNS="scripts/sensitive-patterns.txt"
if [ ! -f "$PATTERNS" ]; then
    echo "❌ 找不到敏感规则文件：${PATTERNS} —— 不许跳过放行" >&2
    exit 2
fi
if [ "$#" -eq 0 ]; then
    echo "用法：scripts/check-artifact-safe.sh <路径...>" >&2
    exit 2
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

failed=0
scanned=0

# scan_file <要报出来的名字> <实际文件>
scan_file() {
    local name="$1" f="$2"
    while IFS= read -r pattern; do
        case "$pattern" in ''|'#'*) continue ;; esac
        # -a：当文本处理（class / jar 里的字符串就是 UTF-8 明文）
        if grep -aqE -- "$pattern" "$f" 2>/dev/null; then
            echo "    ❌ $name 命中敏感规则：$pattern" >&2
            failed=1
        fi
    done < "$PATTERNS"
    scanned=$((scanned + 1))
}

# 递归看一个路径：目录里挑 jar/zip 解开扫，普通文件直接扫
walk() {
    local path="$1"
    if [ -d "$path" ]; then
        # ① 目录里的 jar / zip：解开扫（这是安装器内容的主体）
        while IFS= read -r arc; do
            [ -n "$arc" ] || continue
            local base; base="$(basename "$arc")"
            rm -rf "$TMP/x"; mkdir -p "$TMP/x"
            if command -v unzip >/dev/null 2>&1 && unzip -q -o "$arc" -d "$TMP/x" 2>/dev/null; then
                while IFS= read -r inner; do
                    [ -n "$inner" ] || continue
                    scan_file "${path} → ${base} → ${inner#"$TMP/x"/}" "$inner"
                done < <(find "$TMP/x" -type f 2>/dev/null)
            else
                # 解不开就**明确说**（而不是当它干净）—— 但 jar/zip 解不开通常意味着包本身坏了
                echo "    ⚠️  $arc 解不开（unzip 不在或包损坏），改为按原始字节扫" >&2
                scan_file "$arc" "$arc"
            fi
        done < <(find "$path" -type f \( -name '*.jar' -o -name '*.zip' \) 2>/dev/null)
        # ② 目录里的其它文件（配置、脚本、原生库…）
        while IFS= read -r f; do
            [ -n "$f" ] || continue
            case "$f" in *.jar|*.zip) continue ;; esac
            scan_file "$f" "$f"
        done < <(find "$path" -type f 2>/dev/null)
    elif [ -f "$path" ]; then
        case "$path" in
            *.jar|*.zip|*.apk)
                rm -rf "$TMP/x"; mkdir -p "$TMP/x"
                if command -v unzip >/dev/null 2>&1 && unzip -q -o "$path" -d "$TMP/x" 2>/dev/null; then
                    while IFS= read -r inner; do
                        [ -n "$inner" ] || continue
                        scan_file "${path} → ${inner#"$TMP/x"/}" "$inner"
                    done < <(find "$TMP/x" -type f 2>/dev/null)
                else
                    echo "❌ $path 解不开（unzip 不在或包损坏）—— 不能当它干净" >&2
                    failed=1
                fi
                ;;
            *)
                scan_file "$path" "$path"
                ;;
        esac
    else
        echo "    ⚠️  $path 不存在，跳过" >&2
    fi
}

echo "==> 构建期安全闸：扫 $(printf '%s ' "$@")"
for p in "$@"; do walk "$p"; done

# ── IP 规则也要跑 ────────────────────────────────────────────────────────────
#
# ⚠️ 这条是补的：发布闸（`publish-public.sh`）除了规则文件，还会跑
# `scan-ips.py` 找"看起来像真实主机 IP"的串；而**本脚本原来只跑规则文件** ——
# 于是两边**能力不对等**：实测 0.1.54 的 dmg 被发布闸拦下（jpackage 元数据里的
# JDK 版本号误报），而本脚本报"干净" ✗。
#
# **两边必须能拦住同一件事**，否则"构建期扫过了"就是一句空话。
# 这里对**传入的顶层路径**跑（和发布闸一样是"整份产物"），不逐个小文件跑 ——
# 逐文件跑会把 class 文件里的噪声当 IP（压缩数据里常有）。
for p in "$@"; do
    [ -e "$p" ] || continue
    if ! ips="$(python3 scripts/scan-ips.py "$p" 2>/dev/null)"; then
        rc=$?
        if [ "$rc" -gt 1 ]; then
            echo "❌ 安全闸：IP 扫描器执行失败（退出码 ${rc}）—— 扫描没跑成 ≠ 没问题" >&2
            failed=1
            continue
        fi
        if [ -n "$ips" ]; then
            echo "    ❌ $p 里有看起来像真实 IP 的地址：" >&2
            printf '%s\n' "$ips" | sed 's/^/         /' >&2
            failed=1
        fi
    fi
done

if [ "$failed" = "1" ]; then
    echo "❌ 安全闸拦截：产物里含敏感数据（规则来自 ${PATTERNS} 与 scan-ips.py）" >&2
    exit 1
fi
echo "✅ 扫了 ${scanned} 个文件，没发现敏感数据"
