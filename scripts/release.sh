#!/usr/bin/env bash
#
# 构建执行端 → 打包 → 发到**公开仓**的 Release，并同步用户文档。
#
# ══ 发布到底该执行哪个文件（路径都相对项目根目录）══════════════════════
#
#   正式发版     不执行任何文件。打 tag 触发 CI：
#                  git tag v0.1.x && git push origin v0.1.x
#                流程定义在 .github/workflows/release.yml —— 它在 CI 上
#                matrix 构建，**可复现、不依赖本机环境**，这是正式路径。
#
#   本地发一版   scripts/release.sh <版本号> [--app <APK 路径>]
#                ← 本文件。适合"我就想现在发一版"或在本机预演。
#                **不加 --dry-run 就是真发布**（会推到 GitHub + Gitee）。
#
#   只发已有产物 scripts/publish-public.sh <版本号> --dir <产物目录>
#                ← 不构建，只发布。本文件和 CI 内部都调它。
#                **「发布到公开仓」的实现只有这一份。**
#
#   前置：版本号要先改好再构建（app / daemon / client 三处 CLIENT_VERSION）。
#         本脚本会校验 APK 内部版本 == 发布版本，不一致直接中止。
#
# 用法：
#   scripts/release.sh 0.1.0                 # 构建当前平台并发布
#   scripts/release.sh 0.1.0 --app out.apk   # 顺手带上移动端 APK
#   scripts/release.sh 0.1.0 --dry-run       # 只构建打包，不推送（先看产物）
#
# 环境变量：
#   AIRCONTROL_PUBLIC_REPO   默认 chatterzhao/aircontrol
#   AIRCONTROL_PUBLIC_DIR    公开仓的本地克隆，默认 ../aircontrolpublicrepo
#
# 设计约束（都是踩过坑才这么定的）：
#   1. **源码仓私有、分发仓公开**。这个脚本是两者之间唯一的桥，
#      所以它只往公开仓推「文档 + 构建产物」，**不推任何源码**。
#   2. **产物必须带 SHA-256**。用户是侧载安装，没有应用商店的签名背书，
#      得让他们能验证自己下到的东西没被掉包。
#   3. **remote 必须走 SSH 别名**（本机有多个 GitHub 账号，各用独立密钥）。
#      写死 `git@github.com` 会用到一个没授权的默认 key——直接 Permission denied。
#
set -euo pipefail

VERSION="${1:-}"
APP_PATH=""
DRY_RUN=0

shift || true
while [ $# -gt 0 ]; do
    case "$1" in
        --app) APP_PATH="${2:?--app 需要路径}"; shift 2 ;;
        --dry-run) DRY_RUN=1; shift ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

[ -n "$VERSION" ] || { sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.-].+)?$ ]] || {
    echo "版本号要形如 0.1.0（可带 -beta.1）：$VERSION" >&2; exit 2
}

# ── 脚本自检：中文紧邻变量的坑 ──
#
# `$VAR` 后面紧跟全角字符时，shell 把多字节字符的字节当成变量名的一部分，
# 报 `VAR（: unbound variable` 然后死掉。本项目**在 publish-public.sh 和
# release.sh 里各踩过一次**，所以两个脚本都装上这个自检。
self_check() {
    local bad
    # ⚠️ 先剔掉注释行：注释里写 `$VAR（` 是在**说明这个坑**，不是代码。
    #    第一版没剔，结果自检把解释它自己的注释当成了违规（实测踩到）。
    bad="$(sed 's/#.*$//' "$0" | perl -ne 'print "$.: $_" if /\$[A-Za-z_][A-Za-z0-9_]*(?=[^\x00-\x7F])/' 2>/dev/null | head -3 || true)"
    if [ -n "$bad" ]; then
        echo "❌ 本脚本有裸变量紧跟中文（必须写 \${VAR}）：" >&2
        printf '%s\n' "$bad" >&2
        exit 2
    fi
}

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

self_check
PUBLIC_REPO="${AIRCONTROL_PUBLIC_REPO:-chatterzhao/aircontrol}"
PUBLIC_DIR="${AIRCONTROL_PUBLIC_DIR:-$REPO_ROOT/../aircontrolpublicrepo}"
PUBLIC_REMOTE="${AIRCONTROL_PUBLIC_REMOTE:-git@github-chatterzhao:chatterzhao/aircontrol.git}"
GITEE_REPO="${AIRCONTROL_GITEE_REPO:-zhaoquan/aircontrol}"
# Gitee 没有像 gh 那样的官方 CLI，只能走 REST API + 令牌。
# 令牌从环境变量读；没有就退回那个已有的凭据文件（会提示，不静默）。
GITEE_TOKEN="${GITEE_ACCESS_TOKEN:-}"
if [ -z "$GITEE_TOKEN" ] && [ -f "$HOME/.config/freely/credentials.env" ]; then
    GITEE_TOKEN="$(grep -m1 '^GITEE_ACCESS_TOKEN=' "$HOME/.config/freely/credentials.env" | cut -d= -f2- | tr -d '"'"'"' \r\n')"
    [ -n "$GITEE_TOKEN" ] && echo "==> 注意：Gitee 令牌取自 ~/.config/freely/credentials.env（另一个项目的凭据）"
fi
TAG="v$VERSION"
OUT_DIR="$REPO_ROOT/build/release"

cd "$REPO_ROOT"
mkdir -p "$OUT_DIR"

# ---- 平台标识 ---------------------------------------------------------------

case "$(uname -s)" in
    Darwin) OS=macos ;;
    Linux)  OS=linux ;;
    MINGW*|MSYS*|CYGWIN*) OS=windows ;;
    *) echo "不支持的平台：$(uname -s)" >&2; exit 1 ;;
esac
case "$(uname -m)" in
    arm64|aarch64) ARCH=arm64 ;;
    x86_64|amd64)  ARCH=x64 ;;
    *) ARCH="$(uname -m)" ;;
esac

# ── 产物命名：把「谁能装」写进文件名 ──
#
# 侧载场景下用户是**对着文件名挑包**的，所以文件名必须回答两个问题：
#   「哪个系统」+「最低哪个版本」
# 只写 `aircontrol-daemon-macos-arm64-0.1.12.zip` 回答不了第二个——
# 用户下完在旧系统上跑不起来，只会以为包坏了（实测踩到：原生库声明 minos 26.0，
# 而文件名里完全看不出来）。
#
# 最低版本从**产物自己身上读**，不靠人记：
#   macOS → 原生库 LC_BUILD_VERSION 的 minos
#   Linux → 留空（glibc 兼容性靠用户自己判断，不写猜的数）
MACOS_MIN=""
if [ "$OS" = "macos" ]; then
    DYLIB="$(find "$REPO_ROOT/daemon/build/native" -name 'libaircontrol_capture.dylib' 2>/dev/null | head -1)"
    if [ -n "$DYLIB" ]; then
        MACOS_MIN="$(otool -l "$DYLIB" 2>/dev/null \
            | awk '/LC_BUILD_VERSION/{f=1} f&&/minos/{print $2; exit}')"
    fi
fi

case "$OS" in
    macos)
        # 把 11.0 缩成 11（文件名里带小数点看着像版本号的一部分）
        SUFFIX="${MACOS_MIN%%.*}"
        [ -n "$SUFFIX" ] || SUFFIX="x"
        # ⚠️ 名字里**不能有 `+`**：Gitee 的附件上传走表单编码，`+` 会被解码成**空格**，
        # 于是线上文件名变成 `macos11 -arm64-…`，而 latest.json 里写的直链带 `+` →
        # **404**。实测踩到。用 `min` 前缀表示"最低版本"更明确，也没有编码问题。
        ARTIFACT="aircontrol-daemon-macos-min${SUFFIX}-${ARCH}-${VERSION}.zip"
        ;;
    linux)
        ARTIFACT="aircontrol-daemon-linux-${ARCH}-${VERSION}.zip"
        ;;
    windows)
        ARTIFACT="aircontrol-daemon-windows-${ARCH}-${VERSION}.zip"
        ;;
    *)
        ARTIFACT="aircontrol-daemon-${OS}-${ARCH}-${VERSION}.zip"
        ;;
esac

echo "==> 目标：$ARTIFACT"

# ---- 构建 -------------------------------------------------------------------

echo "==> 构建执行端（:daemon:installDist）"
./gradlew :daemon:installDist --console=plain

DIST="$REPO_ROOT/daemon/build/install/daemon"
[ -d "$DIST" ] || { echo "构建产物不存在：$DIST" >&2; exit 1; }

# macOS 的原生采集 shim 必须打进去，否则屏幕功能会降级成慢速的 AWT 方案
if [ "$OS" = macos ]; then
    ls "$DIST/lib/libaircontrol_capture.dylib" >/dev/null 2>&1 || {
        echo "⚠️  没找到 libaircontrol_capture.dylib —— 屏幕采集会走降级路径" >&2
    }
fi

# ---- 打包 -------------------------------------------------------------------

# 统一把 daemon/ 目录打成 zip（解压出来就是 bin/ + lib/）
pack() {
    local src="$1" out="$2"
    rm -f "$out"
    if command -v zip >/dev/null 2>&1; then
        (cd "$(dirname "$src")" && zip -qr "$out" "$(basename "$src")")

        # 执行端是**纯 JVM**——同一份产物在 macOS / Linux / Windows 上都能跑
        # （差别只在启动脚本，而 Gradle 生成的 POSIX 脚本三平台通用）。
        # 所以**一次构建、按平台各打一个名字**，而不是"在本机才产本机的包"。
        #
        # 这修的是实测踩到的问题：以前在 macOS 上发版**只产 macOS 包**，
        # Linux 用户拿不到东西 ✗ —— 而代码本来就是同一份。
        case "$OS" in
            macos)
                LINUX_OUT="$OUT_DIR/aircontrol-daemon-linux-x64-${VERSION}.zip"
                rm -f "$LINUX_OUT"
                (cd "$(dirname "$src")" && zip -qr "$LINUX_OUT" "$(basename "$src")")
                echo "    另存一份 Linux 包：$(basename "$LINUX_OUT")"
                ;;
        esac
    else
        # Windows 的 Git Bash 没有 zip
        powershell -NoProfile -Command \
            "Compress-Archive -Path '$(cygpath -w "$src")' -DestinationPath '$(cygpath -w "$out")' -Force"
    fi
}

echo "==> 打包"
pack "$DIST" "$OUT_DIR/$ARTIFACT"

# ── 版本一致性闸 ────────────────────────────────────────────────────────────
#
# ## 为什么必须有（真实事故）
#
# 实测发现发布的 APK **文件名和内容整体错位一位**：
#
#     aircontrol-app-0.1.11.apk  里面 versionName 是 0.1.10
#     aircontrol-app-0.1.10.apk  里面 versionName 是 0.1.9
#     aircontrol-app-0.1.9.apk   里面 versionName 是 0.1.8
#
# 原因是：改了 `AirMessage.kt` 里的版本号，但**中间没重新构建 APK**，
# 而 release.sh 只是把旧包**改个名复制**过去——它从不看包里到底是什么。
#
# 用户的症状：App 说"有 0.1.10"，下载装上却是 0.1.9。
# 这比"没更新"更糟——**它让人以为更新成功了**。
#
# ## 怎么读版本
#
# 优先用 aapt2（最权威，读的是 AndroidManifest 的 versionName）。
# 没有 SDK 时退回读 classes.dex 里的字符串常量——`CLIENT_VERSION` 是编译期常量，
# 一定会进 dex 的字符串池。两条都拿不到就**中止**：
# 一个读不出自己版本的产物，本来就不该发出去。
apk_version() {
    local apk="$1" v=""
    local aapt
    for cand in "${ANDROID_HOME:-}/build-tools"/*/aapt2 "${ANDROID_HOME:-}/build-tools"/*/aapt; do
        [ -x "$cand" ] && aapt="$cand" && break
    done
    if [ -n "$aapt" ]; then
        case "$aapt" in
            *aapt2) v="$("$aapt" dump badging "$apk" 2>/dev/null | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -1)" ;;
            *)      v="$("$aapt" dump badging "$apk" 2>/dev/null | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -1)" ;;
        esac
    fi
    if [ -z "$v" ]; then
        # 退回 dex 字符串池：形如 0.1.11 的常量
        v="$(unzip -p "$apk" 'classes*.dex' 2>/dev/null | strings 2>/dev/null \
             | grep -oE '^0\.[0-9]+\.[0-9]+$' | head -1)"
    fi
    printf '%s' "$v"
}

# 读 APK 的 minSdk（同 apk_version：优先 aapt2，退回 dex —— 不过 minSdk 只在
# AndroidManifest 里，dex 读不到，所以没有 aapt2 时**直接报错**，不猜）
apk_min_sdk() {
    local apk="$1" v=""
    local aapt
    for cand in "${ANDROID_HOME:-}/build-tools"/*/aapt2 "${ANDROID_HOME:-}/build-tools"/*/aapt; do
        [ -x "$cand" ] && aapt="$cand" && break
    done
    [ -n "$aapt" ] || return 0
    v="$("$aapt" dump badging "$apk" 2>/dev/null | sed -n "s/.*sdkVersion:'\([0-9]*\)'.*/\1/p" | head -1)"
    printf '%s' "$v"
}

if [ -n "$APP_PATH" ]; then
    [ -f "$APP_PATH" ] || { echo "APK 不存在：$APP_PATH" >&2; exit 1; }
    APK_VER="$(apk_version "$APP_PATH")"
    if [ -z "$APK_VER" ]; then
        echo "❌ 读不出 APK 的版本号：$APP_PATH" >&2
        echo "   读不出自己版本的产物不该发出去（装个 Android SDK 的 build-tools 再试）。" >&2
        exit 1
    fi
    if [ "$APK_VER" != "$VERSION" ]; then
        cat >&2 <<EOF

❌ 版本不一致，已中止发布。

   APK 里的版本：$APK_VER
   要发布的版本：$VERSION

   说明这个 APK 是**改版本号之前**构建的（实测踩过：发出去的包名和内容
   整体错位一位，用户看到"有 0.1.10"、装上却是 0.1.9）。

   先重新构建再发布：
       cd app && ./gradlew :androidApp:assembleDebug
       scripts/release.sh $VERSION --app app/androidApp/build/outputs/apk/debug/androidApp-debug.apk

EOF
        exit 1
    fi
    # Android 最低版本从 **APK 自己**读 minSdk，不靠人记（minSdk 24 → Android 7.0）
    MIN_SDK="$(apk_min_sdk "$APP_PATH")"
    ANDROID_MIN=""
    case "$MIN_SDK" in
        21) ANDROID_MIN="5" ;; 22) ANDROID_MIN="5.1" ;; 23) ANDROID_MIN="6" ;;
        24) ANDROID_MIN="7" ;; 25) ANDROID_MIN="7.1" ;; 26) ANDROID_MIN="8" ;;
        27) ANDROID_MIN="8.1" ;; 28) ANDROID_MIN="9" ;; 29) ANDROID_MIN="10" ;;
        30) ANDROID_MIN="11" ;; 31) ANDROID_MIN="12" ;; 32) ANDROID_MIN="12L" ;;
        33) ANDROID_MIN="13" ;; 34) ANDROID_MIN="14" ;; 35) ANDROID_MIN="15" ;;
        *)  ANDROID_MIN="" ;;
    esac
    if [ -z "$ANDROID_MIN" ]; then
        cat >&2 <<'EOF'

❌ 读不出 APK 的最低 Android 版本（minSdk），已中止发布。

   文件名要回答「哪个系统 + 最低哪个版本」——用户是对着文件名挑包的，
   写不出最低版本的名字等于没写（实测踩到：macOS 包声明 minos 26.0
   而文件名完全看不出来，用户在旧系统上装完跑不起来）。

   装 Android SDK 的 build-tools（aapt2 在 $ANDROID_HOME/build-tools/*/aapt2）
   再重试。

EOF
        exit 1
    fi
    # 同上：不用 `+`（Gitee 会把它变成空格）
    APK_NAME="aircontrol-app-android-min${ANDROID_MIN}-${VERSION}.apk"
    cp "$APP_PATH" "$OUT_DIR/$APK_NAME"
    echo "    已带上 APK：${APK_NAME}（内含版本 $APK_VER / minSdk $MIN_SDK ✅）"
fi

# ---- 校验和 -----------------------------------------------------------------

echo "==> 生成 SHA-256"
# 用 sha256sum 兼容格式（`shasum -a 256 -c SHA-256SUMS` 能直接校验）
( cd "$OUT_DIR" && rm -f SHA-256SUMS && \
  if command -v sha256sum >/dev/null 2>&1; then sha256sum ./*.zip ./*.apk 2>/dev/null > SHA-256SUMS
  else shasum -a 256 ./*.zip ./*.apk 2>/dev/null > SHA-256SUMS; fi )
sed 's/^/    /' "$OUT_DIR/SHA-256SUMS"

if [ "$DRY_RUN" = 1 ]; then
    echo
    echo "==> --dry-run：产物在 ${OUT_DIR}，未推送"
    ls -la "$OUT_DIR"
    exit 0
fi

# ---- 发布到公开仓 -----------------------------------------------------------
#
# 发布的实现**只有一份**，在 scripts/publish-public.sh 里。
# 本地和 GitHub Actions 都调它——「同一个脚本，两条路，结果一样」。
# 早先本地一套、CI 一套，那正是"每次结果不一样"的根源。

exec "$REPO_ROOT/scripts/publish-public.sh" "$VERSION" --dir "$OUT_DIR"
