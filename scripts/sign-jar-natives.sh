#!/usr/bin/env bash
# 把【jar 里面】的原生库也签上 —— 否则 macOS 公证必被拒 ✗✓
#
# ════════════════════════════════════════════════════════════════════
# 为什么需要它（2026-10-02 实测换来的 ✓）
# ════════════════════════════════════════════════════════════════════
#
# v0.2.5 那次发版，公证被苹果拒了，理由是：
#
#   path: AirControl.app/Contents/app/jansi-2.4.1.jar/
#           org/fusesource/jansi/internal/native/Mac/arm64/libjansi.jnilib
#   · The binary is not signed.                            ✗
#   · The signature does not include a secure timestamp.   ✗
#   · not signed with a valid Developer ID certificate.    ✗
#
# ⚠️ **`codesign --deep` 【穿不进 jar** ✗**】** ——
#   它只走「bundle 里的嵌套代码」✓，而 `.jar` 在它眼里是**一个不透明的文件** ✗。
#   而苹果的公证**要求每一个原生二进制都签** ✓，**不管它装在哪儿** ✓（jar 里也算 ✓）。
#
# ⇒ 唯一的做法：**把 jar 解开 → 签那个原生库 → 原样封回去** ✓（就是本脚本 ✓）。
#
# ⚠️ 为什么敢改 jar ✗：这些 jar 是 Maven Central 来的**未签名** jar ✓，
#   往里面替换一个条目**不会破坏任何签名** ✓（它本来就没有 ✓）。
#   （如果哪天某个 jar 真带了 `META-INF/*.SF` ✗，那替换会让它失效 ✗ ——
#     所以下面遇到带签名的 jar 会**明确报出来** ✓，而不是默默改坏 ✓。）
#
# 用法：
#   scripts/sign-jar-natives.sh <app-dir-or-any-dir> <signing-identity> [--dry-run]
#
# 退出码：0 = 全部处理完（含"没有要签的"✓）；非 0 = 有 jar 没签成 ✗

set -uo pipefail

ROOT="${1:?用法：sign-jar-natives.sh <目录> <签名身份> [--dry-run]}"
IDENTITY="${2:?要签名身份（如 'Developer ID Application: …'）}"
DRY=0
[ "${3:-}" = "--dry-run" ] && DRY=1

[ -d "$ROOT" ] || { echo "❌ 不是目录：${ROOT}" >&2; exit 2; }
command -v codesign >/dev/null 2>&1 || { echo "❌ 没有 codesign（这脚本只在 macOS 上有意义 ✓）" >&2; exit 2; }
command -v zip      >/dev/null 2>&1 || { echo "❌ 没有 zip 命令（封回 jar 要用它 ✓）" >&2; exit 2; }

# 原生二进制的样子 ✓。⚠️ 别只认 .dylib ✗ —— jansi 用的是 **.jnilib** ✓✓
NATIVE_RE='\.(dylib|jnilib|so|so\.[0-9.]+|dll)$'

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

jars=0; libs=0; failed=0
while IFS= read -r jar; do
    jars=$((jars + 1))

    # 带签名的 jar 不能动 ✗（替换条目会让 META-INF/*.SF 失效 ✓）
    if unzip -l "$jar" 2>/dev/null | grep -qE 'META-INF/.*\.(SF|RSA|DSA)$'; then
        echo "  ⚠️ 跳过（这个 jar 【自带签名】✗，改它会破坏它）：$(basename "$jar")" >&2
        continue
    fi

    entries="$(unzip -Z1 "$jar" 2>/dev/null | grep -E "$NATIVE_RE" || true)"
    [ -n "$entries" ] || continue

    rel="${jar#"$ROOT"/}"
    echo "  ── $(basename "$jar")（${rel}）"

    while IFS= read -r entry; do
        [ -n "$entry" ] || continue

        work="$TMP/$(basename "$jar").d"
        rm -rf "$work"; mkdir -p "$work"
        if ! unzip -q -o "$jar" "$entry" -d "$work" 2>/dev/null; then
            echo "    ❌ 解不出来：${entry}" >&2; failed=$((failed + 1)); continue
        fi

        f="$work/$entry"
        # ⚠️⚠️ **只签 Mach-O** ✗✓（**2026-10-02 补 ✓**）：
        #   同一个 jar 里躺着**各平台**的原生库 ✓（jansi 就有 15 个 ✓：
        #   Linux/*.so ✓、Windows/*.dll ✓、FreeBSD/*.so ✓、Mac/*.jnilib ✓）。
        #   ⇒ 拿 Developer ID 去签 Linux 的 `.so` **必然失败** ✗（它不是 Mach-O ✓），
        #     而且 `--timestamp` 会**为每个文件去连一次苹果** ✗ ⇒ 白等十几分钟 ✓
        #     （本机实测：挂在那儿不动 ✓）。
        #   ⇒ 先 `file` 认一下 ✓：**不是 Mach-O 就跳过** ✓（苹果那边也只看 Mach-O ✓）。
        if ! file -b "$f" 2>/dev/null | grep -q "Mach-O"; then
            echo "    （跳过，不是 Mach-O ✓）：${entry}"
            continue
        fi

        if [ "$DRY" = 1 ]; then
            echo "    （预演）会签：${entry}"; libs=$((libs + 1)); continue
        fi

        libs=$((libs + 1))

        if ! codesign --force --sign "$IDENTITY" --options runtime --timestamp "$f" >/dev/null 2>&1; then
            echo "    ❌ 签不动：${entry}" >&2; failed=$((failed + 1)); continue
        fi

        # 封回 jar ✓：必须 cd 到 work 里，用【相对路径】当条目名 ✓
        if ( cd "$work" && zip -q -X "$jar" "$entry" ) 2>/dev/null; then
            echo "    ✓ 签好并封回：${entry}"
        else
            echo "    ❌ 封不回去：${entry}" >&2; failed=$((failed + 1)); continue
        fi
    done <<< "$entries"
done < <(find "$ROOT" -type f -name '*.jar' 2>/dev/null)

echo "  小结：扫了 ${jars} 个 jar ／ 签了 ${libs} 个原生库 ／ 失败 ${failed}"

# ⚠️ **当场回读** ✓：签完再抽出来验一次（"写了"必须有"读回来"配 ✓）
if [ "$DRY" = 0 ] && [ "$libs" -gt 0 ]; then
    echo "  ── 回读复核（抽第一个签过的 ✓）──"
    while IFS= read -r jar; do
        e="$(unzip -Z1 "$jar" 2>/dev/null | grep -E "$NATIVE_RE" | head -1 || true)"
        [ -n "$e" ] || continue
        rm -rf "$TMP/v"; mkdir -p "$TMP/v"
        unzip -q -o "$jar" "$e" -d "$TMP/v" 2>/dev/null || continue
        if codesign -dv "$TMP/v/$e" 2>&1 | grep -q "Developer ID Application"; then
            echo "    ✓ 回读确认：$(basename "$jar") 里的 ${e} 已是 Developer ID 签名 ✓"
        else
            echo "    ❌ 回读【没看到】Developer ID 签名 ✗：${e}" >&2
            failed=$((failed + 1))
        fi
        break
    done < <(find "$ROOT" -type f -name '*.jar' 2>/dev/null)
fi

[ "$failed" -eq 0 ] || { echo "❌ 有 ${failed} 处没处理好 —— 公证会因此被拒 ✗" >&2; exit 1; }
exit 0
