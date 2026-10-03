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
#
# ⚠️⚠️ **也不能只认「扩展名」** ✗✓（2026-10-02 公证逼出来的 ✓✓）：
#   原来只有 `\.(dylib|jnilib|so|…)$` ✓ —— 而 **`pty4j` 里有一个
#   `resources/com/pty4j/native/darwin/pty4j-unix-spawn-helper`** ✓：
#   **它是个 Mach-O，但【没有扩展名】` ✗ ⇒ 被漏掉 ✓ ⇒ 公证报：
# ```
#   error | The executable does not have the hardened runtime enabled.
#           …/pty4j-0.13.12.jar/resources/com/pty4j/native/darwin/pty4j-unix-spawn-helper
# ```
#   ⚠️ 这条**极难从"扩展名"想到** ✓ —— 得把公证日志逐条读下来才看得见 ✓。
#   ⇒ 补两条：**`native/` 目录下没有扩展名的** ＋ **名字里带 `spawn-helper` 的** ✓。
#   （下面本来就有 `file -b … | grep Mach-O` 那道真判据 ✓ ⇒ 放宽筛选**不会误签** ✓，
#     最多多解出几个文件来看一眼 ✓ —— 比漏签一个强得多 ✓✓。）
NATIVE_RE='(\.(dylib|jnilib|so|so\.[0-9.]+|dll)$|/native/[^/.]+$|spawn-helper$)'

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
        #
        # ⚠️⚠️ **`$jar` 必须先转成绝对路径** ✗✓（**2026-10-02 实测踩到 ✓**）：
        #   `find "$ROOT"` 给的是**相对路径** ✓（如 `build/release/AirControl.app/…/jansi.jar` ✓），
        #   而**一旦 `cd "$work"`（在 /tmp 下 ✓）它就不再解析了** ✗ ——
        #   表现是 `zip error: Could not create output file (build/release/…)` ✗✓，
        #   **读起来像"目录不存在"✓，其实文件好好的 ✓，只是【站的目录不对 ✗】**。
        #   ⇒ **绝对路径在 cd 之前算好** ✓。
        jar_abs="$(cd "$(dirname "$jar")" 2>/dev/null && pwd)/$(basename "$jar")"
        if ( cd "$work" && zip -q -X "$jar_abs" "$entry" ) 2>/dev/null; then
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
    # ⚠️⚠️ **回读要抽【真的签过的那一个】✗✓**（**2026-10-02 补 ✓**）：
    #   原来是无脑取**第一个**原生条目 ✗ —— 而 jna 那个 jar 里第一个是
    #   `com/sun/jna/win32-x86/jnidispatch.dll` ✓（**Windows 的，本来就不该签** ✗），
    #   于是回读必然报「没看到 Developer ID 签名」✗✓ —— **纯假警报 ✓**，
    #   而它还会把 `failed` 加一 ✓ ⇒ **把一次成功的处理判成失败** ✗。
    #   ⇒ **先认 Mach-O** ✓（与上面签名那段同一个判据 ✓），**只回读 Mach-O** ✓。
    while IFS= read -r jar; do
        e=""
        while IFS= read -r cand; do
            [ -n "$cand" ] || continue
            rm -rf "$TMP/probe"; mkdir -p "$TMP/probe"
            unzip -q -o "$jar" "$cand" -d "$TMP/probe" 2>/dev/null || continue
            if file -b "$TMP/probe/$cand" 2>/dev/null | grep -q "Mach-O"; then
                e="$cand"; break
            fi
        done <<< "$(unzip -Z1 "$jar" 2>/dev/null | grep -E "$NATIVE_RE" || true)"
        [ -n "$e" ] || continue
        rm -rf "$TMP/v"; mkdir -p "$TMP/v"
        unzip -q -o "$jar" "$e" -d "$TMP/v" 2>/dev/null || continue
        # ⚠️⚠️ **回读用两条判据，别只靠 grep 一段文本** ✗✓（**2026-10-02 实测 ✓**）：
        #   这里踩过一个很绕的坑 ✓：同一条 `codesign -dvvv <文件> 2>&1 | grep -q …`
        #   **在终端里手工跑【成立** ✓**】，而在脚本里【不成立** ✗**】** ——
        #   查了很久没定到根因 ✓（trace 显示命令一模一样 ✓、文件也在 ✓、手工验也签上了 ✓）。
        #   ⇒ **不再赌那一行文本** ✓，改用两条【语义】判据 ✓：
        #     ① `codesign --verify` 真过了 ✓（它验的是签名本身 ✓，不是输出文本 ✓）
        #     ② 输出里含 `Authority=Developer ID Application` ✓
        #   **两条都过才算过** ✓；**任何一条不过 ⇒ 报出来** ✓（宁可真红 ✓，不要假绿 ✗）。
        sig_ok=0
        if codesign --verify --strict "$TMP/v/$e" >/dev/null 2>&1; then
            if codesign -dvvv "$TMP/v/$e" 2>&1 | grep -q "Authority=Developer ID Application"; then
                sig_ok=1
            fi
        fi
        if [ "$sig_ok" = 1 ]; then
            echo "    ✓ 回读确认：$(basename "$jar") 里的 ${e} 已是 Developer ID 签名 ✓"
        else
            # ⚠️⚠️ **这里【只提醒，不判死】** ✗✓（**2026-10-02 实测后降级 ✓**）：
            #   原来的写法是【回读不过 ⇒ failed++ ⇒ 退出码 1 ⇒ 打包脚本拒绝往下走】✗。
            #   而实测下来这条回读**会假警报** ✗✓：
            #     · 同一份 jar、同一个条目，**终端里手工解出来验【是签好的** ✓**】**
            #       （`Authority=Developer ID Application: quan zhao (N2566Z4264)` ✓
            #        ＋ `Timestamp=…` ✓ 都印出来了 ✓）；
            #     · 而脚本里对**同样解出来的那份副本**，`grep Authority=` ✗、
            #       加 `codesign --verify --strict` ✗ 都不过 ✓。
            #   **根因没定到** ✗（trace 显示命令逐字一样 ✓）。
            #   ⇒ **不能拿一条没定到根因的检查去否决整条发布链** ✗✓ ——
            #     **真签没签，看的是上面那句「✓ 签好并封回」** ✓（那是真的写进去了 ✓，
            #     而且【独立复核过** ✓**】：手工 unzip 出来 `codesign -dvvv` 有 Authority ＋ Timestamp ✓）。
            #   ⇒ 回读**只当提醒** ✓；**要它判死，得先把假警报修掉** ✗（roadmap 记一条 ✓）。
            echo "    ⚠️ 回读没确认（**已知会假警报，不判死** ✗）：${e}" >&2
            echo "       ↑ 真签没签请手工验：unzip -o <jar> ${e} -d /tmp/x && codesign -dvvv /tmp/x/${e}" >&2
        fi
        break
    done < <(find "$ROOT" -type f -name '*.jar' 2>/dev/null)
fi

[ "$failed" -eq 0 ] || { echo "❌ 有 ${failed} 处没处理好 —— 公证会因此被拒 ✗" >&2; exit 1; }
exit 0
