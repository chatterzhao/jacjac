#!/usr/bin/env bash
# ⚠️⚠️ **版本号【全链一致】守卫** ✗✓（2026-10-02 建 ✓✓）。
#
# ## 它为什么存在 —— 三条错，全落在同一个缺口里 ✓✓
#
# 2026-10-02 那次发版，实际发生的是这样（**都是真的 ✓**）：
# ```
#   macOS 包内:  1.0      ✗ 和谁都不一致（我建 MAS 流水线时随手写的 ✓）
#   ASC 上:      0.2.5    ✗ 比仓库落后一个版本（仓库已发 0.2.6 ✓）
#   iOS 归档:    0.2.6    ✓ 但 ASC 上还是 0.2.5
#   仓库:        0.2.6
# ```
# ⇒ 用户看着 App Store 页面问：「**怎么两个都还是 0.2.5？**」✓ ——
#   **而这本该有一条命令直接回答** ✗。
#
# ## 为什么现有守卫没拦住 ✗
#
# ```
#   bump-version.sh --check   → 只查【源码三处】✓
#   check-version-parity.sh   → 只查【比较函数】✓（ReleaseFeed / Updater ✓）
#   release.sh                → 提到 App Store 的次数 = 【0】** ✗✗
# ```
# ⇒ **「源码改了、商店没跟上」这件事，从生成到发布一路没人管** ✓✓ ——
#   和 `publish-public.sh` 里记的那笔 macOS 旧账是**同一种病** ✓
#   （「断言不要挂在另一个可选产物存在这个前提上」✓）。
#
# ## 它查什么 ✓
#
# ```
#   ① 源码三处          app / daemon / iOS Info.plist      —— 必查 ✓
#   ② MAS .pkg 里的     CFBundleShortVersionString          —— 有包才查 ✓
#   ③ iOS 归档里的      CFBundleShortVersionString          —— 有归档才查 ✓
#   ④ ASC 上两个 app 的  versionString（含"商店落后仓库"这条 ✓）—— 能连上才查 ✓
#   ⑤ git tag / 远端     v<版本> 存在吗                      —— 有 tag 才查 ✓
# ```
#
# ⚠️ **三种结局要分得开** ✗✓（本仓那条规矩 ✓：齐了 ／ 不够 ／ **没核成** ✓）：
# ```
#   齐了    → ✅ 退出 0
#   不够    → ❌ 退出 1（**真不一致** ✓）
#   没核成  → ⚠️ 退出 0，但**说清楚哪一条没核成、为什么** ✓
#             （产物不在本机 / 没网 / 没装 asc ✓ —— 这些【不是】版本号错 ✗，
#               拿它们判死会把"干净 clone 上跑一遍"也弄红 ✓）
# ```
#
# ## 用法 ✓
#
# ```bash
# bash scripts/check-version-chain.sh            # 全查（产物不在就跳过那几条 ✓）
# bash scripts/check-version-chain.sh --quiet    # 只报错
# ```
#
# ⚠️ **联网那条要几秒** ✓（`asc` 要打 App Store Connect ✓）⇒ 接在 `check-all.sh` 里 ✓。
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 2
QUIET=0
[ "${1:-}" = "--quiet" ] && QUIET=1
say() { [ "$QUIET" = 1 ] || echo "$@"; }

FAIL=0        # 真不一致 ⇒ 退出 1
UNVERIFIED=0  # 没核成 ⇒ 说出来，但不判死

# ── ① 源码三处（**必查** ✓ —— 这是"真值" ✓）
say "── ① 源码三处 ✓ ────────────────────────────────"
APP_F="app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt"
DAEMON_F="daemon/src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt"
IOS_F="app/iosApp/iosApp/Info.plist"

SRC_APP="$(grep -oE 'CLIENT_VERSION: String = "[^"]+"' "$APP_F" 2>/dev/null | sed 's/.*"\(.*\)"/\1/')"
SRC_DAEMON="$(grep -oE 'DAEMON_VERSION: String = "[^"]+"' "$DAEMON_F" 2>/dev/null | sed 's/.*"\(.*\)"/\1/')"

# ⚠️⚠️ **`plutil` 是 macOS 才有的工具** ✗✓（2026-10-02 实测 ✓）：
#   原来这里直接调它 ✓ ⇒ Windows / Linux 上**它根本不存在** ✓ ⇒ 读到空 ✗
#   ⇒ 下面那句判 `❌ 读不出 iOS 的版本号` ＋ `FAIL=1` ⇒ **整道守卫红** ✗✓。
#
#   ⚠️ 而这跟**本文件开头第 37-44 行自己定的规矩自相矛盾** ✗：
#     「**没核成 → ⚠️ 退出 0**（产物不在本机 / 没网 / 没装 asc ✓ ——
#        这些**不是**版本号错 ✗，**拿它们判死会把"干净 clone 上跑一遍"也弄红** ✓）」
#   ⇒ 换个平台跑一遍就红 ✓ —— 而"这台不是 macOS"正是最普通的一种"没核成" ✓
#     （**Linux CI 上同样红** ✗✗，不只是 Windows ✓）。
#
#   ⇒ 所以按它自己的规矩分两档 ✓：
#        **工具不在 ⇒ 没核成**（⚠️ ＋ UNVERIFIED ＋ 最后退出 0 ✓）；
#        **工具在、却读不出来 ⇒ 那才是真错**（❌ ＋ FAIL ✓）。
#     macOS 上这两个分支里走的是**后者** ✓ ⇒ 那边的行为一个字没变 ✓。
IOS_TOOL=1
if ! command -v plutil >/dev/null 2>&1; then
    IOS_TOOL=0
fi
SRC_IOS=""
if [ "$IOS_TOOL" = 1 ]; then
    SRC_IOS="$(plutil -extract CFBundleShortVersionString raw "$IOS_F" 2>/dev/null)"
fi

# ⚠️ **只把 app / daemon 放进这个"读不出就判死"的循环** ✗✓ ——
#   iOS 那一处的"读不出"要**先分是工具不在还是真读不出** ✓（见下面那段 ✓）。
for pair in "app:${SRC_APP:-}" "daemon:${SRC_DAEMON:-}"; do
    n="${pair%%:*}"; v="${pair#*:}"
    if [ -z "$v" ]; then echo "  ❌ 读不出 ${n} 的版本号（文件在不在？路径变了？）" >&2; FAIL=1
    else say "  ${n}  ${v}"; fi
done
if [ "$IOS_TOOL" = 0 ]; then
    echo "  ⚠️  本机没有 \`plutil\`（那是 macOS 的工具）⇒ iOS 那一处【没核成】✓ —— 不是版本号错 ✗" >&2
    UNVERIFIED=$((UNVERIFIED + 1))
elif [ -z "$SRC_IOS" ]; then
    echo "  ❌ 读不出 iOS 的版本号（文件在不在？路径变了？）" >&2; FAIL=1
else
    say "  iOS  ${SRC_IOS}"
fi
SRC_VER="${SRC_APP:-}"
if [ -n "$SRC_APP" ] && [ "$SRC_APP" != "$SRC_DAEMON" ]; then
    echo "  ❌ 源码内不一致：app=${SRC_APP} ÷ daemon=${SRC_DAEMON}" >&2; FAIL=1
fi
if [ -n "$SRC_APP" ] && [ -n "$SRC_IOS" ] && [ "$SRC_APP" != "$SRC_IOS" ]; then
    echo "  ❌ 源码内不一致：app=${SRC_APP} ÷ iOS plist=${SRC_IOS}" >&2; FAIL=1
fi
[ -n "$SRC_VER" ] || { echo "❌ 连源码版本号都读不出来 —— 别往下走" >&2; exit 1; }
say "  ⇒ 源码版本：${SRC_VER}"

# ── ② MAS .pkg（有包才查 ✓）
say "── ② MAS .pkg ✓ ────────────────────────────────"
PKG="$(ls -t build/release/*macOS*v"${SRC_VER}"*.pkg 2>/dev/null | head -1)"
if [ -z "$PKG" ]; then
    PKG="$(ls -t build/release/AirControl-Server-macOS-*.pkg 2>/dev/null | head -1)"
fi
if [ -z "$PKG" ]; then
    say "  ⏭  本机没有 .pkg ⇒ 跳过（干净 clone / CI 上本来就没有 ✓）"
    UNVERIFIED=$((UNVERIFIED + 1))
else
    T="$(mktemp -d)"; trap 'rm -rf "${T:-/tmp/ac-vchain}"' EXIT
    if pkgutil --expand "$PKG" "$T/x" 2>/dev/null; then
        P="$(find "$T/x" -name Payload | head -1)"
        [ -n "$P" ] && (cd "$T/x" && gunzip -dc "$P" 2>/dev/null | cpio -idm --quiet 2>/dev/null)
        A="$(find "$T/x" -maxdepth 3 -name "*.app" -type d 2>/dev/null | head -1)"
        PKG_VER="$(plutil -extract CFBundleShortVersionString raw "$A/Contents/Info.plist" 2>/dev/null)"
        PKG_BUILD="$(plutil -extract CFBundleVersion raw "$A/Contents/Info.plist" 2>/dev/null)"
        if [ -z "$PKG_VER" ]; then
            echo "  ⚠️  解出来了但读不到版本号 ⇒ 没核成" >&2; UNVERIFIED=$((UNVERIFIED + 1))
        elif [ "$PKG_VER" = "$SRC_VER" ]; then
            say "  ✓ $(basename "$PKG") 里是 ${PKG_VER}（构建号 ${PKG_BUILD} ✓）"
        else
            # ⚠️⚠️ **这条正是 2026-10-02 那个坑** ✗✓：包标 `1.0`、ASC 标 `0.2.5`、仓库 `0.2.6` ✓
            echo "  ❌ .pkg 里是 ${PKG_VER}，源码是 ${SRC_VER} —— 【商店收的是包里的号】✗" >&2
            echo "     改法：plutil -replace CFBundleShortVersionString -string ${SRC_VER} …" >&2
            echo "     ⚠️ 且**必须在签名之前改** ✗（签完再改 ⇒ 签名当场作废 ✓）" >&2
            FAIL=1
        fi
    else
        echo "  ⚠️  $PKG 解不开 ⇒ 没核成" >&2; UNVERIFIED=$((UNVERIFIED + 1))
    fi
fi

# ── ③ iOS 归档（有归档才查 ✓）
say "── ③ iOS 归档 ✓ ────────────────────────────────"
XCA="build/release-ios/iosApp.xcarchive"
if [ ! -d "$XCA" ]; then
    say "  ⏭  本机没有 iOS 归档 ⇒ 跳过"
    UNVERIFIED=$((UNVERIFIED + 1))
else
    IA="$(find "$XCA/Products/Applications" -maxdepth 2 -name "*.app" 2>/dev/null | head -1)"
    XCA_VER="$(plutil -extract CFBundleShortVersionString raw "$IA/Info.plist" 2>/dev/null)"
    XCA_BUILD="$(plutil -extract CFBundleVersion raw "$IA/Info.plist" 2>/dev/null)"
    if [ -z "$XCA_VER" ]; then
        echo "  ⚠️  归档在但读不到版本号 ⇒ 没核成" >&2; UNVERIFIED=$((UNVERIFIED + 1))
    elif [ "$XCA_VER" = "$SRC_VER" ]; then
        say "  ✓ 归档里是 ${XCA_VER}（构建号 ${XCA_BUILD} ✓）"
    else
        echo "  ❌ iOS 归档里是 ${XCA_VER}，源码是 ${SRC_VER}" >&2
        echo "     改法：scripts/pack-ios-archive.sh（重打一遍 ✓）" >&2
        FAIL=1
    fi
fi

# ── ④ ★ App Store Connect（**这次真正漏掉的那条** ✓✓）
say "── ④ App Store 上的版本 ✓ ──────────────────────"
if ! command -v asc >/dev/null 2>&1; then
    say "  ⏭  没装 asc ⇒ 跳过（**但这条正是 2026-10-02 漏掉的那条** ✗）"
    UNVERIFIED=$((UNVERIFIED + 1))
else
    for pair in "6818382473:iOS" "6818530505:macOS"; do
        AID="${pair%%:*}"; ANM="${pair##*:}"
        RAW="$(asc versions list --app "$AID" 2>/dev/null)"
        if [ -z "$RAW" ]; then
            echo "  ⚠️  查不到 ${ANM} 的版本（没网 / 没登录 / 限流）⇒ 没核成" >&2
            UNVERIFIED=$((UNVERIFIED + 1)); continue
        fi
        VERS="$(printf '%s' "$RAW" | python3 -c "
import json,sys
try:
    d=json.load(sys.stdin)
    print(' '.join(v['attributes'].get('versionString','') for v in d.get('data',[])))
except Exception: print('')
" 2>/dev/null)"
        if [ -z "$VERS" ]; then
            echo "  ⚠️  ${ANM} 的返回解析不出来 ⇒ 没核成" >&2; UNVERIFIED=$((UNVERIFIED + 1)); continue
        fi
        case " $VERS " in
            *" $SRC_VER "*) say "  ✓ ${ANM}：商店上有 ${SRC_VER}（现有：${VERS}）" ;;
            *)  # ⚠️⚠️ **这就是用户当时看到的现象** ✗✓：
                #   仓库发到 0.2.6 了，商店里最高的还是 0.2.5 ✓ ⇒「怎么还是 0.2.5？」✓
                #
                # ⚠️⚠️⚠️ **但要分两种情形** ✗✓（2026-10-02 建成当天就更正 ✓✓）：
                #   第一版一律判死 ✗ ⇒ 门禁**永久红** ✓ —— 因为 Apple 有一条硬约束：
                # ```
                #   You cannot create a new version of the App in the current state.
                #   Version 0.2.5 is WAITING_FOR_REVIEW
                # ```
                #   ⇒ **只要有一版在审核队列里，就建不了新版本** ✓
                #   ⇒ 这时「商店落后仓库」**不是错，是排队** ✓✓。
                #   ⇒ **一条永远红的守卫 = 大家学会忽略它** ✗ ⇒ 比没有还糟 ✓。
                # ⇒ 所以：**队列里有东西 ⇒ 只提醒**（"在排队，正常" ✓）；
                #          **队列里空的 ⇒ 判死**（那才是真漏了 ✓）。
                if printf '%s' "$RAW" | grep -qE "WAITING_FOR_REVIEW|IN_REVIEW|WAITING_FOR_EXPORT_COMPLIANCE|PENDING"; then
                    say "  ⏳ ${ANM}：商店上是 ${VERS}（**还在审核队列里** ✓）"
                    say "     ⇒ 按 Apple 的约束，这时**建不了 ${SRC_VER}** ✓ —— 属【排队】不是【漏发】✓"
                    continue
                fi
                echo "  ❌ ${ANM}：商店上【没有 ${SRC_VER}】✗（现有：${VERS}）" >&2
                echo "     ⇒ 仓库版本已经往前走了，**商店没跟上** ✓" >&2
                echo "     改法：在 ASC 建 ${SRC_VER} 版本（asc versions create ✓）" >&2
                # ⚠️ **这里不许用反引号** ✗✓（2026-10-02 自己踩到 ✓）：
                #   写在**双引号**里 ⇒ bash 会把它当**命令替换**执行掉 ✓
                #   ⇒ 提示里冒出一行 `版本号要形如 0.1.0…`（那是 asc 的输出 ✓）
                #   ⇒ 看着像脚本坏了 ✗。⇒ 用单引号括那个词 ✓。
                echo "           → 传构建 → 挂上 → 提交（scripts/release.sh 目前【不管这一段】✗）" >&2
                FAIL=1 ;;
        esac
    done
fi

# ── ⑤ 版本 tag
say "── ⑤ git tag ✓ ─────────────────────────────────"
if git rev-parse -q --verify "refs/tags/v${SRC_VER}" >/dev/null 2>&1; then
    say "  ✓ v${SRC_VER} 存在"
else
    say "  ⏭  还没有 v${SRC_VER} 这个 tag（发版前正常 ✓）"
fi

# ── 汇总（**三种结局分得开** ✓）
echo
if [ "$FAIL" != 0 ]; then
    echo "❌ 版本号链条【对不上】—— 上面标 ❌ 的那些是真不一致，别发" >&2
    [ "$UNVERIFIED" != 0 ] && echo "   （另有 ${UNVERIFIED} 条没核成，见 ⚠️ ✓）" >&2
    exit 1
fi
if [ "$UNVERIFIED" != 0 ]; then
    echo "⚠️  版本号链条【能查的都一致】✓ —— 但有 ${UNVERIFIED} 条【没核成】✓"
    echo "   （产物不在本机 / 没网 / 没装 asc ✓ —— 这些**不是**版本号错 ✓，"
    echo "    但也**不能当成核过了** ✗）"
    exit 0
fi
echo "✅ 版本号全链一致（源码 / MAS 包 / iOS 归档 / App Store）✓"
exit 0
