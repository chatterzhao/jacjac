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

if [ -n "$APP_PATH" ]; then
    [ -f "$APP_PATH" ] || { echo "APK 不存在：$APP_PATH" >&2; exit 1; }
    cp "$APP_PATH" "$OUT_DIR/aircontrol-app-${VERSION}.apk"
    echo "    已带上 APK：aircontrol-app-${VERSION}.apk"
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
    echo "==> --dry-run：产物在 $OUT_DIR，未推送"
    ls -la "$OUT_DIR"
    exit 0
fi

# ---- 同步文档到公开仓 -------------------------------------------------------

echo "==> 同步用户文档到公开仓"
[ -d "$PUBLIC_DIR/.git" ] || { echo "公开仓本地克隆不存在：$PUBLIC_DIR" >&2; exit 1; }

# 兜底：确保 remote 走的是 SSH 别名（写死 github.com 会用错密钥）
if ! git -C "$PUBLIC_DIR" remote get-url origin | grep -q "$(basename "$PUBLIC_REMOTE")"; then
    git -C "$PUBLIC_DIR" remote set-url origin "$PUBLIC_REMOTE"
fi

rsync -a --delete --exclude '.git' "$REPO_ROOT/dist/public-repo/" "$PUBLIC_DIR/"
if git -C "$PUBLIC_DIR" diff --quiet && git -C "$PUBLIC_DIR" diff --cached --quiet; then
    echo "    文档无变化"
else
    git -C "$PUBLIC_DIR" add -A
    git -C "$PUBLIC_DIR" commit -q -m "docs: 同步用户文档（$TAG）"
    git -C "$PUBLIC_DIR" push -q origin HEAD
    echo "    文档已推送"
fi

# ---- 发布 -------------------------------------------------------------------

echo "==> 发布 $TAG 到 $PUBLIC_REPO"
# Release 说明取 CHANGELOG 里对应版本那一节；没有就退回一句占位
NOTES="$(awk -v ver="$VERSION" '
    $0 ~ "^## \\[" ver "\\]" {f=1; next}
    f && /^## \[/ {exit}
    f {print}
' "$REPO_ROOT/dist/public-repo/CHANGELOG.md")"
[ -n "$NOTES" ] || NOTES="版本 $VERSION"

NOTES_FILE="$OUT_DIR/release-notes.md"
{
    echo "$NOTES"
    echo
    echo "---"
    echo
    echo "**校验**：下载后请核对 \`SHA-256SUMS\`："
    echo
    echo '```bash'
    echo 'shasum -a 256 -c SHA-256SUMS'
    echo '```'
    echo
    echo "安装步骤见 [安装执行端](https://github.com/$PUBLIC_REPO/blob/main/docs/install-server.md)。"
} > "$NOTES_FILE"

if gh release view "$TAG" --repo "$PUBLIC_REPO" >/dev/null 2>&1; then
    echo "    Release 已存在，追加/覆盖产物"
    gh release upload "$TAG" --repo "$PUBLIC_REPO" --clobber "$OUT_DIR/$ARTIFACT" "$OUT_DIR/SHA-256SUMS"
    [ -f "$OUT_DIR/aircontrol-app-${VERSION}.apk" ] && \
        gh release upload "$TAG" --repo "$PUBLIC_REPO" --clobber "$OUT_DIR/aircontrol-app-${VERSION}.apk"
else
    gh release create "$TAG" --repo "$PUBLIC_REPO" \
        --title "$TAG" --notes-file "$NOTES_FILE" \
        "$OUT_DIR/$ARTIFACT" "$OUT_DIR/SHA-256SUMS" \
        ${APP_PATH:+"$OUT_DIR/aircontrol-app-${VERSION}.apk"}
fi

echo
echo "==> 完成"
gh release view "$TAG" --repo "$PUBLIC_REPO" --json url,assets \
    --jq '"  " + .url + "\n" + ([.assets[].name] | map("  - " + .) | join("\n"))'
