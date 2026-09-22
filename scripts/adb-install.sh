#!/usr/bin/env bash
#
# 构建 + 装到模拟器，**并且告诉你这个包是不是最新提交构建的**。
#
# ## 为什么需要它（真实事故）
#
# 我做"改动密集期之后的回归复看"时，发现屏幕上还是**旧的文案** ✗ —— 查了半天
# 源码有没有被改回去 ✓，最后才发现：**模拟器上装的是几小时前构建的包** ✗。
# 也就是说，那几轮的"真机验证"有一部分是在**旧包**上做的 ✗ —— 而
# **"验的是旧包"比"没验"更危险**：它会给你一个"通过"，而那个通过不属于你的改动 ✗✓。
#
# 所以把"构建 + 装 + 核对版本"合成一条命令，并且**主动比对时间**。
set -euo pipefail
cd "$(dirname "$0")/.." || exit 2

APK="app/androidApp/build/outputs/apk/debug/androidApp-debug.apk"
export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
ADB="$ANDROID_HOME/platform-tools/adb"

# `--no-build`：只装 + 核对（想快速重装时用）
SKIPPED_BUILD=0
if [ "${1:-}" = "--no-build" ]; then
    SKIPPED_BUILD=1
    echo "==> 跳过构建（--no-build）"
else
    echo "==> 构建"
    (cd app && ./gradlew :androidApp:assembleDebug --console=plain -q)
fi
[ -f "$APK" ] || { echo "❌ 没有 APK：$APK" >&2; exit 1; }

echo "==> 装到设备"
"$ADB" install -r "$APK" | tail -1

# ── 装完**必须杀掉旧进程** ────────────────────────────────────────────────────
#
# ⚠️ `adb install -r` **不会**重启一个正在跑的应用 ✗ —— 旧进程继续跑**旧代码** ✓。
# 于是你会对着"新包"验半天，其实验的是上一个版本 ✗。
#
# 这一族我这个月撞了**三次**（旧包 / 没重新构建 / 旧进程上装新包）✓，
# 前两次靠"核对时间戳"堵住了，这次把最后一条也堵上：**装完就杀**。
PKG="dev.aircontrol.app"
"$ADB" shell am force-stop "$PKG" 2>/dev/null || true
sleep 1
PID="$("$ADB" shell pidof "$PKG" 2>/dev/null | tr -d '\r' || true)"
if [ -z "$PID" ]; then
    echo "==> ✓ 旧进程已杀（下次启动跑的就是这个新包）"
else
    echo "==> ⚠️ 还有进程没死：$PID —— 你验的可能还是旧代码 ✗" >&2
fi

# ── 报告"设备上现在装的到底是哪个版本" ───────────────────────────────────────
DEV_VER="$("$ADB" shell dumpsys package "$PKG" 2>/dev/null | grep -m1 -E 'versionName=' | sed 's/.*versionName=//' | tr -d '\r')"
SRC_VER="$(grep -rhoE 'CLIENT_VERSION[^"]*"[^"]+"' app/shared/src/commonMain/kotlin/dev/aircontrol/app/ 2>/dev/null | grep -oE '"[^"]+"' | tr -d '"' | sort -u | tr '\n' ' ')"
echo "==> 设备上的版本：${DEV_VER:-（读不到）}"
echo "    源码里的版本：${SRC_VER:-（读不到）}"
case " $SRC_VER " in
    *" $DEV_VER "*) echo "    ✓ 两边一致" ;;
    *) echo "    ⚠️ **不一致** —— 设备上装的不是你源码里的版本 ✗" >&2 ;;
esac

APK_T=$(stat -f %m "$APK" 2>/dev/null || stat -c %Y "$APK")
HEAD_T=$(git log -1 --format=%ct)
HEAD_S=$(git log -1 --format='%h %s' | cut -c1-60)

# ── 核对：这个包比**源码**新吗 ──────────────────────────────────────────────
#
# ⚠️ **不要拿 APK 的 mtime 和 HEAD 的提交时间比** —— 我第一版就是这么写的 ✗，
# 结果**误报**：源码没变时 gradle 增量构建**不会重写 APK**，于是"刚构建完"
# 也会被判成旧包 ✓。**会误报的守卫比没有守卫更糟**（人会学会忽略它 ✓）。
#
# 真正的不变式是：**没有任何源码比 APK 新**。gradle 判"要不要重编"用的也是这个。
# ⚠️ **只在 `--no-build` 时核对** —— 构建过了就轮到 gradle 说话。
#
# 我第二版是"构建之后也核对"，结果又**误报**了一次 ✗：`touch` 一个源码文件
# （内容没变）→ 源码比 APK 新 ✓，但 gradle 判定"不需要重编" → APK 时间戳不变 ✗
# → 永远消不掉的警告 ✓。**消不掉的警告等于没有警告。**
# ⚠️ **写成 if，不要写成 `cond && VAR=…`** —— 条件为假时整行的退出码是 1 ✗，
# 而 `set -e` 会因此**直接把脚本杀掉** ✓（我实测踩到：正常构建那条路整个失败了 ✗）。
NEWER=""
if [ "$SKIPPED_BUILD" = "1" ]; then
    NEWER="$(find app/shared/src app/androidApp/src -name '*.kt' -newer "$APK" 2>/dev/null | head -3)"
fi
if [ -n "$NEWER" ]; then
    echo ""
    echo "⚠️  **有源码比这个 APK 新，而你跳过了构建** —— 你正要装的是旧包 ✗"
    echo "    APK 构建于：$(date -r "$APK_T" '+%H:%M:%S')"
    echo "    比它新的源码（前几个）："
    printf '%s\n' "$NEWER" | sed 's/^/      /'
    echo "    重跑一次（不带 --no-build）就会重新编。"
    exit 1
fi
echo "==> ✓ 包是最新的（没有源码比它新；HEAD $(date -r "$HEAD_T" '+%H:%M:%S')）"
echo "    $HEAD_S"
