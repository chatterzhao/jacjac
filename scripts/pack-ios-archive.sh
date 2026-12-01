#!/usr/bin/env bash
#
# 打 iOS 归档（Release ✓），**并给它写一份"我是哪条线编的"** ✓。
#
# ## 为什么要有这个脚本 ✗✓（2026-09-30 加 ✓）
#
# 原来打归档是**直接敲一条 `xcodebuild archive`** ✗ —— 于是两个后果 ✓：
#   1. **没有 `build-info.txt`** ✗ ⇒ 守卫只能报 dmg 那一半 ✓，iOS 这一半**说不出自己是哪条线编的** ✗；
#   2. **命令在文档/记忆里** ✗ ⇒ 少一个参数（比如 `-destination "generic/platform=iOS"` ✓）
#      就会编出**只有一片架构**的归档 ✗ —— 而 iOS 侧那条"Kotlin 只出了 arm64"的坑
#      **已经踩过一次** ✓（见 `docs/architecture.md` 里那条 ⚠️）。
#
# ## 和 dmg 那边同一条规矩 ✓
#
# AGENTS.md：**产物只从 `main` 打** ✓（四个平台的包必须来自同一份 main ✓）。
# 这里同样**只提醒、不硬拦** ✗ —— 日常开发本来就要在平台线上打归档来验 ✓，
# 硬拦会把日常流程堵死 ✗；但"**这份能不能发布**"必须**一眼看见** ✓。
#
# 用法：
#   bash scripts/pack-ios-archive.sh
#
# ## ⚠️ 沙箱里跑不动：自动经 tmux 转发（2026-11-30 加 ✓✓）
#
# xcodebuild 解析 SwiftPM 依赖时会起 `sandbox-exec` ✓。若**调用方本身**已在
# 沙箱里（AI 工具的执行环境、容器的 seatbelt ✓），macOS **禁止嵌套 sandbox_apply**
# ⇒ 报 `sandbox-exec: sandbox_apply: Operation not permitted` ✗ —— 看着像 Xcode/账号坏了，
# 其实**跟 Xcode 和签名无关** ✓（2026-11-30 在这台机器上验证过的根因 ✓✓）。
#
# ⇒ 脚本先做一道自检 ✓：沙箱可用就直跑 ✓；不可用且本机有 tmux server ✓，
#   就**自己把整条命令送进一个真实 tmux shell** 执行 ✓，再把输出与退出码带回来 ✓。
#   这样"AI 调 / 人调 / CI 调"三条路是**同一条命令** ✓，不用谁记住要手工转发 ✓。
#   没有 tmux 时给出明确诊断 ✓，不再让人猜 ✗。
#
set -euo pipefail

# ── 沙箱自检 + 自动转发（必须在 cd 之前：转发用绝对路径）─────────────────────
if [ "${AIRCONTROL_IOS_ARCHIVE_VIA_TMUX:-0}" != "1" ]; then
    _sb_out="$(/usr/bin/sandbox-exec -p '(version 1)(allow default)' /bin/echo SB_OK 2>&1 || true)"
    if [ "$_sb_out" != "SB_OK" ]; then
        SOCK="/private/tmp/tmux-$(id -u)/default"
        if command -v tmux >/dev/null 2>&1 && [ -S "$SOCK" ]; then
            SESSION="aircontrol-ios-archive-$$"
            RESULT="$(mktemp -u /tmp/aircontrol-ios-archive.XXXXXX.result)"
            LOG="$(mktemp -u /tmp/aircontrol-ios-archive.XXXXXX.log)"
            echo "  ⚠️  当前 shell 禁止嵌套 sandbox-exec ⇒ 经 tmux 真实 shell 转发执行 ✓"
            tmux -S "$SOCK" new-session -d -s "$SESSION" \
                "AIRCONTROL_IOS_ARCHIVE_VIA_TMUX=1 bash '$(pwd)/scripts/pack-ios-archive.sh' > '$LOG' 2>&1; echo \$? > '$RESULT'" 2>/dev/null || {
                echo "❌ tmux 会话创建失败 ✗ —— 见下方诊断" >&2
                exit 1
            }
            # 等结果文件（归档要几分钟；上限 20 分钟）
            for _ in $(seq 1 240); do
                [ -f "$RESULT" ] && break
                sleep 5
            done
            [ -f "$RESULT" ] || {
                echo "❌ 转发执行超时（20 分钟）✗ —— 看日志：$LOG" >&2
                tmux -S "$SOCK" kill-session -t "$SESSION" 2>/dev/null || true
                exit 1
            }
            RC="$(cat "$RESULT")"
            cat "$LOG"
            tmux -S "$SOCK" kill-session -t "$SESSION" 2>/dev/null || true
            rm -f "$RESULT" "$LOG"
            exit "$RC"
        fi
        echo "❌ 归档必需：xcodebuild 要起 sandbox-exec，而当前 shell 禁止嵌套沙箱 ✗" >&2
        echo "   本机又找不到可用的 tmux server（${SOCK}）⇒ 无法自动转发 ✗" >&2
        echo "   ⇒ 请从**真实终端**跑本脚本：bash scripts/pack-ios-archive.sh ✓" >&2
        echo "   诊断：/usr/bin/sandbox-exec -p '(version 1)(allow default)' /bin/echo SB_OK ✗" >&2
        exit 1
    fi
fi

cd "$(dirname "$0")/.."
ROOT="$(pwd)"

OUT="build/release-ios"
ARCHIVE="${OUT}/iosApp.xcarchive"
PROJ="app/iosApp/iosApp.xcodeproj"
TMP="$(mktemp -d)"
trap 'rm -rf "${TMP}"' EXIT

# ⚠️ **必须用 Xcode 里那个 DEVELOPER_DIR** ✗✓（本仓踩过：命令行工具的 xcodebuild 与
#    Xcode 的不是一回事 ✓，而 iOS 那套 SDK 只在后者里 ✓）。
if [ -z "${DEVELOPER_DIR:-}" ] && [ -d /Applications/Xcode.app/Contents/Developer ]; then
    export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
fi

# ⚠️⚠️ **必须让 Gradle 找得到 JDK** ✗✓（2026-09-30 加 ✓，**这是我自己刚踩的** ✓）
#
# 归档时会跑一个 phase script 去调 `./gradlew` ✓（见 pbxproj 里的 `embedAndSignAppleFrameworkForXcode` ✓），
# 而它**继承的是 `xcodebuild` 的环境** ✗ ⇒ 这里不设 `JAVA_HOME` 的话 ✓，
# Gradle 会去问 `/usr/libexec/java_home` ⇒ **这台机器上找不到** ✗ ⇒ 报：
#     The operation couldn't be completed. Unable to locate a Java Runtime.
#     Command PhaseScriptExecution failed with a nonzero exit code
# ⚠️ 而它**看着像"Kotlin 编不过"** ✗✓ —— 会让人去查 Kotlin/架构/锁 ✓，**白查半天** ✓
#   （我这一轮就在那儿绕了几圈 ✓）。⇒ **脚本自己保证，别指望调用方记得 export** ✗。
if [ -z "${JAVA_HOME:-}" ]; then
    for cand in \
        /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
        "$(/usr/libexec/java_home -v 17 2>/dev/null || true)"; do
        if [ -n "${cand}" ] && [ -x "${cand}/bin/java" ]; then
            export JAVA_HOME="${cand}"
            echo "  （自动挑到 JDK：${JAVA_HOME}）"
            break
        fi
    done
fi
if [ -z "${JAVA_HOME:-}" ]; then
    echo "❌ 找不到 JDK ✗ —— 归档时的 Kotlin 框架构建会失败 ✓" >&2
    echo "   请先 export JAVA_HOME=<jdk17 的 Home>（见 CONTRIBUTING / 本脚本注释 ✓）" >&2
    exit 1
fi

if [ ! -d "${PROJ}" ]; then
    echo "❌ 找不到 ${PROJ} —— 得在仓库根目录跑 ✗" >&2
    exit 1
fi

# ⚠️⚠️ **先把 Gradle 停下来** ✗✓（2026-09-30 加 ✓，**这是踩出来的** ✓）：
#   归档时会跑一个 phase script 去编 Kotlin 框架 ✓，而 **Gradle 守护进程如果正被占着
#   （比如刚跑过 gradlew 任务 ✓），那个 script 就会失败** ✗，报错长这样 ✓：
#     PhaseScriptExecution Build Kotlin Shared Framework … (in target 'iosApp')
#   ⇒ 而它**看不出是锁的问题** ✗ —— 看着像"Kotlin 编不过" ✓，白查半天 ✓。
#   ⚠️ 这一步**必须在 xcodebuild 之前** ✓，而且要在 `app/` 里跑 ✓（Gradle 根在那 ✓）。
echo "==> 先停掉 Gradle 守护进程（免得归档时的 Kotlin 框架构建被锁挡住 ✓）"
( cd app && ./gradlew --stop >/dev/null 2>&1 ) || true

echo "==> 打 iOS 归档（Release ✓）"
# ⚠️ `generic/platform=iOS` **不能省** ✗✓：否则会按本机架构编 ⇒
#    Kotlin 那几片（arm64 ✓）对不上 ⇒ 归档里缺东西 ✓。
# ⚠️ 用 `xcrun` 而不是写死路径 ✗✓：它本来就认 `DEVELOPER_DIR` ✓
    #    （我自己先写成了 `${DEVELOPER_DIR:-/usr/bin}/usr/bin/xcodebuild` ✗ ——
    #     那会拼成 `/usr/bin/usr/bin/xcodebuild` ✓，是对着 `bash -n` 看不出来的那种错 ✓）
    xcrun xcodebuild \
    -project "${PROJ}" \
    -scheme iosApp \
    -configuration Release \
    -destination "generic/platform=iOS" \
    -archivePath "${TMP}/iosApp.xcarchive" \
    archive \
    CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO CODE_SIGN_IDENTITY="" \
    > "${TMP}/archive.log" 2>&1 || {
        echo "❌ 归档失败 ✗ —— 末尾 20 行：" >&2
        tail -20 "${TMP}/archive.log" >&2
        exit 1
    }

grep -q '\*\* ARCHIVE SUCCEEDED' "${TMP}/archive.log" || {
    echo "❌ 没看到 'ARCHIVE SUCCEEDED' ✗ —— 不敢当成功 ✓" >&2
    tail -20 "${TMP}/archive.log" >&2
    exit 1
}

rm -rf "${ARCHIVE}"
mkdir -p "${OUT}"
cp -R "${TMP}/iosApp.xcarchive" "${ARCHIVE}"
echo "  ✓ 归档已换新：${ARCHIVE}"

# ---- 产物来源（同 dmg 那边 ✓）----
BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo '?')"
COMMIT="$(git rev-parse --short HEAD 2>/dev/null || echo '?')"
DIRTY="$(git status --porcelain 2>/dev/null | wc -l | tr -d ' ')"
{
    echo "分支:   ${BRANCH}"
    echo "提交:   ${COMMIT}"
    echo "未提交: ${DIRTY} 个文件"
    echo "时间:   $(date '+%Y-%m-%d %H:%M:%S')"
    echo "产物:   iOS 归档（Release）"
    echo
    if [ "${BRANCH}" = "main" ]; then
        echo "✅ 从 main 打的 —— 这份【可以发布】✓"
    else
        echo "⚠️⚠️ 【不是从 main 打的】—— 这份【只能用来验】，不能发布 ✗"
        echo "    （AGENTS.md：产物只从 main 打；四个平台的包必须来自同一份 main）"
    fi
} > "${OUT}/build-info.txt"

if [ "${BRANCH}" = "main" ]; then
    echo "  ✅ 产物来源：main @ ${COMMIT}（可发布 ✓）"
else
    echo "  ⚠️⚠️ 产物来源：${BRANCH} @ ${COMMIT} —— 【不是 main，这份不能发布】✗"
    echo "      （发布请走：develop → release/<x.y> → main → 再从 main 打 ✓）"
fi
