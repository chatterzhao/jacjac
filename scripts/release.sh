#!/usr/bin/env bash
#
# 构建执行端 → 打包 → 发到**公开仓**的 Release，并同步用户文档。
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

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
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

ARTIFACT="aircontrol-daemon-${OS}-${ARCH}-${VERSION}.zip"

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
    cp "$APP_PATH" "$OUT_DIR/aircontrol-app-${VERSION}.apk"
    echo "    已带上 APK：aircontrol-app-${VERSION}.apk（内含版本 $APK_VER ✅）"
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
