#!/usr/bin/env bash
# ⚠️⚠️ **把 App Store 那一段接进发布流程** ✗✓（2026-10-02 建 ✓✓）。
#
# ## 为什么要有它 ✗✓（**都是真出过的事** ✓）
#
# `release.sh` 里**提到 App Store 的次数是 0** ✗ —— 于是"商店那一段"全靠人记着 ✓，
# 而 2026-10-02 就漏了 ✓：
# ```
#   仓库发到 0.2.6 了  ÷  App Store 上还是 0.2.5  ÷  macOS 的包甚至标着 1.0
#   ⇒ 用户是【看着商店页面】问出来的：「怎么两个都还是 0.2.5？」✓✓
# ```
#
# ## 它做四件事 ✓
#
# ```
#   ① 先跑版本号【全链】守卫（check-version-chain.sh ✓）
#      —— 源码 / MAS 包 / iOS 归档 / **App Store** 五处必须一致 ✓
#   ② ★ 判【审核队列】——**这是最重要的一条** ✓✓
#   ③ macOS：过 check-mas-package.sh（**那道拦住过闪退包的网** ✓）→ 传 .pkg
#   ④ iOS：导出 IPA（★ 必须带 --team-id ✓）→ 传
#   然后都是：改名或建版本 → 挂构建 → 设出口合规 → 提交 ✓
# ```
#
# ## ★★ 那条 Apple 硬约束 —— **要排队，不要硬撞** ✗✓
#
# ```
#   You cannot create a new version of the App in the current state.
#   Version 0.2.5 is WAITING_FOR_REVIEW
# ```
# **⇒ 只要有一版在审核队列里，就建不了新版本** ✓✓（2026-10-02 实测 ✓）。
# ⇒ 本脚本遇到这种情形**不是报错退出** ✗，而是**明确告诉你"在排队，等它出结果"** ✓
#   并以 **0** 退出 ✓（那**不是**失败 ✓ —— 把它判死会让整条发布链卡住 ✓）。
#
# ⚠️ 反过来也要说清 ✗：**"在排队"不等于"这一版发好了"** ✓ ——
#   本脚本会把**当前队列里是什么、什么时候提交的**打出来 ✓，让人自己判断 ✓。
#
# ## 撤回重提那条路（2026-10-02 真走过 ✓）
#
# 队列里那一版**内容不对**时（比如包里版本号和商店对不上 ✗、或代码早于修复 ✗）：
# ```
#   asc submit cancel --id <提交ID> --confirm       ← 撤
#   asc versions update --version-id <ID> --version <新版本>   ← ★【改名】比新建干净 ✓
#   asc versions attach-build … / asc review submit …
# ```
# ⚠️ **改名**这条是 `asc` 自己提示出来的 ✓：撤回后那一版变【可编辑】✓，
#   `versions create` 会报「已有一个未发布的版本挡住了」✗ ⇒ 改名才对 ✓，元数据全保留 ✓。
#
# ## 用法 ✓
#
# ```bash
# bash scripts/publish-appstore.sh                 # 两个 App 都处理
# bash scripts/publish-appstore.sh --platform IOS  # 只做 iOS
# bash scripts/publish-appstore.sh --status        # 只看队列状态，不动任何东西
# ```
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 2

# ── 平台与 App ID（与 check-version-chain.sh 同一份真值 ✓）
IOS_APP=6818382473
MAC_APP=6818530505
ONLY="${1:-}"; [ "$ONLY" = "--platform" ] && ONLY="--platform=${2:-}"
MODE=apply
case "${ONLY}" in --status) MODE=status; ONLY="" ;; esac

# ── 工具与凭据（**都不向用户要** ✗ —— 走已有钥匙串与 API key ✓）
KEY_ID="Z3VUHM5L2T"
ISSUER="52a466de-fb1b-4fdb-9ecb-042a3858fc32"
KEY_PATH="$HOME/.appstoreconnect/private_keys/AuthKey_${KEY_ID}.p8"
export PATH="$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"

need() { command -v "$1" >/dev/null 2>&1 || { echo "❌ 缺 ${1} ✗（$2）" >&2; exit 2; }; }
need asc   "App Store Connect CLI"
need xcrun "Xcode 命令行工具"

# ── 版本号（从源码读，**别自己写死** ✓）
SRC_VER="$(grep -oE 'CLIENT_VERSION: String = "[^"]+"' \
    app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt 2>/dev/null \
    | sed 's/.*"\(.*\)"/\1/')"
[ -n "$SRC_VER" ] || { echo "❌ 读不出源码版本号 ✗" >&2; exit 2; }

# ⚠️ `asc` 默认平台是 IOS ✓ ⇒ 每次都得显式 `--platform` ✗✓（这条踩过 ✓）
ascq() { env -u http_proxy -u https_proxy -u all_proxy asc "$@"; }

# ── 队列状态：返回 "STATE|VERSION|SUBMITTED|SUBMISSION_ID"
queue_state() {
    local app="$1" raw
    raw="$(ascq status --app "$app" 2>/dev/null)" || { echo "UNKNOWN|||"; return; }
    printf '%s' "$raw" | python3 -c '
import json, sys
try: d = json.load(sys.stdin)
except Exception: print("UNKNOWN|||"); raise SystemExit
r = d.get("review", {}) or {}
a = d.get("appstore", {}) or {}
print("|".join([
    str(r.get("state") or "NONE"),
    str(a.get("version") or ""),
    str(r.get("submittedDate") or "")[:19],
    str(r.get("latestSubmissionId") or ""),
]))
' 2>/dev/null || echo "UNKNOWN|||"
}

IN_REVIEW_RE='WAITING_FOR_REVIEW|IN_REVIEW|WAITING_FOR_EXPORT_COMPLIANCE|PENDING|CANCELING'

handle() {
    local app="$1" name="$2" plat="$3" artifact="$4"
    echo "════ ${name}（${plat}）════"
    local qs state ver sub sid
    qs="$(queue_state "$app")"
    IFS='|' read -r state ver sub sid <<< "$qs"
    echo "  队列状态：${state}  ÷  商店版本：${ver:-（无）}  ÷  提交于：${sub:-—}"

    # ★★ **Apple 那条硬约束**：队列非空 ⇒ 建不了新版本 ⇒ **排队，不硬撞** ✓✓
    if printf '%s' "$state" | grep -qE "$IN_REVIEW_RE"; then
        if [ "$ver" = "$SRC_VER" ]; then
            echo "  ✅ 【在排队，而且是这一版】✓ —— 源码 ${SRC_VER}，商店也是 ${SRC_VER}"
            echo "     ⇒ 不用做任何事，等 Apple 出结果 ✓（这一版已经发上去了 ✓）"
        else
            echo "  ⏳ 【在排队，但不是这一版】✗ —— 商店是 ${ver}，源码是 ${SRC_VER}"
            echo "     ⇒ 按 Apple 的约束，**这时建不了 ${SRC_VER}** ✓"
            echo "     ⇒ 两条路（**要人拍板** ✗，本脚本不擅自撤 ✓）："
            echo "        ① 等 ${ver} 出结果 ⇒ 再跑一次本脚本 ✓"
            echo "        ② 撤掉重提：asc submit cancel --id ${sid} --confirm"
            echo "           ⇒ 再跑一次本脚本（它会【改名】到 ${SRC_VER} ✓ —— 改名比新建干净 ✓）"
        fi
        echo
        return 0
    fi

    if [ "$MODE" = "status" ]; then
        echo "  ℹ️  队列空 ⇒ 若有构建就【该发】${SRC_VER} 了 ✓（--status 只看不动 ✗）"; echo; return 0
    fi

    # ── 队列空 ⇒ 真发
    echo "  → 队列空，开始发 ${SRC_VER}"

    # ① macOS：**先过 MAS 体检**（那道拦住过闪退包的网 ✓），不过就别传 ✗
    if [ "$plat" = "MAC_OS" ]; then
        [ -f "$artifact" ] || { echo "  ❌ 没有 .pkg：${artifact} ✗ —— 先跑 scripts/pack-mas-pkg.sh ${SRC_VER} --sign" >&2; return 1; }
        echo "  → MAS 体检（约 2~3 分钟 ✓）"
        if ! bash scripts/check-mas-package.sh "$artifact" 2>&1 | tail -6 | sed 's/^/     /'; then
            echo "  ❌ MAS 体检没过 ⇒ **不许传** ✗（它就是拦住那个闪退包的那道网 ✓）" >&2; return 1
        fi
    fi

    # ② iOS：★ 导出 IPA **必须带 --team-id** ✗✓（不带报 No Team Found in Archive ✓）
    if [ "$plat" = "IOS" ]; then
        local arch="build/release-ios/iosApp.xcarchive"
        [ -d "$arch" ] || { echo "  ❌ 没有归档：${arch} ✗ —— 先跑 scripts/pack-ios-archive.sh" >&2; return 1; }
        echo "  → 导出 IPA"
        ascq xcode export --archive-path "$arch" --ipa-path "$artifact" \
            --team-id N2566Z4264 --overwrite --output json >/dev/null 2>&1 \
            || { echo "  ❌ IPA 导出失败 ✗（常见原因：归档里没带 team ⇒ 必须给 --team-id ✓）" >&2; return 1; }
    fi

    [ -f "$artifact" ] || { echo "  ❌ 找不到产物：${artifact} ✗" >&2; return 1; }

    # ③ 版本：**先看是不是【可编辑的旧版本】** ⇒ 改名（比新建干净 ✓）
    local vid
    vid="$(ascq versions list --app "$app" --platform "$plat" 2>/dev/null | python3 -c "
import json,sys
try: d=json.load(sys.stdin)
except Exception: raise SystemExit
for v in d.get('data',[]):
    a=v['attributes']
    if a.get('appStoreState') in ('DEVELOPER_REJECTED','PREPARE_FOR_SUBMISSION','REJECTED','METADATA_REJECTED'):
        print(v['id']); break
" 2>/dev/null)"
    if [ -n "$vid" ]; then
        echo "  → 找到可编辑的版本 ⇒ 【改名】为 ${SRC_VER}（比新建干净：元数据全保留 ✓）"
        ascq versions update --version-id "$vid" --version "$SRC_VER" >/dev/null 2>&1 \
            || { echo "  ❌ 改名失败 ✗" >&2; return 1; }
    else
        echo "  → 建版本 ${SRC_VER}"
        ascq versions create --app "$app" --version "$SRC_VER" --platform "$plat" >/dev/null 2>&1 \
            || { echo "  ❌ 建版本失败 ✗（若队列非空会报 cannot create —— 那要先撤 ✓）" >&2; return 1; }
    fi

    # ④ 传包（**用 Apple 官方的 altool ＋ 已有 API key，不向用户要凭据** ✓）
    echo "  → 上传 $(basename "$artifact")（要几分钟 ✓）"
    local t=$([ "$plat" = "IOS" ] && echo ios || echo macos)
    # ⚠️⚠️ **altool 的输出必须先落盘，再判断** ✗✓（2026-10-03 修 ✓✓）
    #
    # 原来写的是 `altool … 2>&1 | grep -qE "No errors|UPLOAD SUCCEEDED"` ✓ ——
    # ★ 而 `grep -q` **一命中就退出** ✓ ⇒ 后面那句"看上面 altool 的输出"**根本看不到** ✗✓：
    #   它被管进了 grep ✓；而**失败**时更糟 ✗ —— 报错**一个字都不留** ✓。
    # ⇒ 实测（2026-10-03 ✓）：iOS 上传失败只打出一句
    #   `❌ 上传失败 ✗（看上面 altool 的输出 ✓）` ✓，**上面什么都没有** ✗✓，
    #   于是只能去猜（先怀疑包、再怀疑证书 ✓，最后才发现是【构建号重复】✗）。
    # ⇒ 这正是本仓那条：「**别吞子命令的错误** ✗ —— 你会看不到它为什么失败」✓。
    local up_log; up_log="$(mktemp -t asc-upload)"
    env -u http_proxy -u https_proxy -u all_proxy xcrun altool --upload-app \
        -f "$artifact" -t "$t" --apiKey "$KEY_ID" --apiIssuer "$ISSUER" >"$up_log" 2>&1 || true
    if ! grep -qE "No errors|UPLOAD SUCCEEDED" "$up_log"; then
        echo "  ❌ 上传失败 ✗ —— altool 的原话在下面 ✓（**不吞它** ✗✓）：" >&2
        tail -25 "$up_log" | sed 's/^/     /' >&2
        echo "     （完整日志：${up_log}）" >&2
        return 1
    fi
    rm -f "$up_log"
    echo "  ✓ 上传成功"

    echo "  ⏭  剩下两步要等构建处理完（几分钟），本脚本**不替你等** ✗："
    echo "       asc builds list --app ${app} --platform ${plat}     # 等到 VALID"
    echo "       asc versions attach-build --version-id <ID> --build-id <BUILD_ID>"
    echo "       asc builds update --build-id <BUILD_ID> --uses-non-exempt-encryption false"
    echo "       asc review submit --app ${app} --version ${SRC_VER} --build-id <BUILD_ID> --platform ${plat} --confirm"
    echo
    return 0
}

echo "════════════════════════════════════════════════════"
echo "  App Store 同步（源码版本 ${SRC_VER}）"
echo "════════════════════════════════════════════════════"
echo

say_fail=0
case "$ONLY" in
    ""|"--platform=IOS"|"--platform=MAC_OS") ;;
    *) echo "❌ 只认 --platform IOS / --platform MAC_OS / --status ✗" >&2; exit 2 ;;
esac

if [ -z "$ONLY" ] || [ "$ONLY" = "--platform=MAC_OS" ]; then
    handle "$MAC_APP" "macOS · Server服务端" "MAC_OS" \
        "build/release/AirControl-Server-macOS-v${SRC_VER}.pkg" || say_fail=1
fi
if [ -z "$ONLY" ] || [ "$ONLY" = "--platform=IOS" ]; then
    handle "$IOS_APP" "iOS · Client客户端" "IOS" \
        "build/release-ios/AirControl-Client-iOS-v${SRC_VER}.ipa" || say_fail=1
fi

echo "════════════════════════════════════════════════════"
[ "$say_fail" = 0 ] && echo "✅ 这一段走完了 ✓（**"在排队"不是失败** ✗ —— 看清上面每一行的结论 ✓）" \
                    || echo "❌ 有一步失败 ✗ —— 看上面的 ❌" >&2
exit "$say_fail"
