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
    echo "==> --dry-run：产物在 ${OUT_DIR}，未推送"
    ls -la "$OUT_DIR"
    exit 0
fi

# ---- 同步文档到公开仓 -------------------------------------------------------

echo "==> 同步用户文档到公开仓"
[ -d "$PUBLIC_DIR/.git" ] || { echo "公开仓本地克隆不存在：$PUBLIC_DIR" >&2; exit 1; }

# 兜底：确保 remote 走的是 SSH 别名（写死 github.com 会用错密钥）
# origin 挂了**两个 push 地址**（GitHub + Gitee），所以一条 push 两边都到。
# 没配就补上——不然文档只推到一半。
if ! git -C "$PUBLIC_DIR" remote get-url --push --all origin 2>/dev/null | grep -q "github"; then
    git -C "$PUBLIC_DIR" remote set-url --add --push origin "$PUBLIC_REMOTE"
fi
if [ -n "${AIRCONTROL_GITEE_REMOTE:-}" ] && ! git -C "$PUBLIC_DIR" remote get-url --push --all origin 2>/dev/null | grep -q "gitee"; then
    git -C "$PUBLIC_DIR" remote set-url --add --push origin "$AIRCONTROL_GITEE_REMOTE"
fi

rsync -a --delete --exclude '.git' "$REPO_ROOT/dist/public-repo/" "$PUBLIC_DIR/"
if git -C "$PUBLIC_DIR" diff --quiet && git -C "$PUBLIC_DIR" diff --cached --quiet; then
    echo "    文档无变化"
else
    git -C "$PUBLIC_DIR" add -A
    git -C "$PUBLIC_DIR" commit -q -m "docs: 同步用户文档（${TAG}）"
    git -C "$PUBLIC_DIR" push -q origin HEAD
    echo "    文档已推送（GitHub + Gitee）"
fi

# ---- 发布 -------------------------------------------------------------------

echo "==> 发布 ${TAG} 到 ${PUBLIC_REPO}"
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

# ---- 发到 Gitee（国内直连）---------------------------------------------------

# 为什么两边都发：GitHub 的下载会跳到 release-assets.githubusercontent.com，
# 国内常连不上（页面能开、下载没进度）。Gitee 是国内可达的那条路。
publish_gitee() {
    if [ -z "$GITEE_TOKEN" ]; then
        echo "    跳过：没有 Gitee 令牌。设 GITEE_ACCESS_TOKEN 环境变量后重跑即可。" >&2
        return 0
    fi

    local api="https://gitee.com/api/v5/repos/$GITEE_REPO"
    local rid
    rid="$(curl -sS -m 30 "$api/releases/tags/$TAG" 2>/dev/null | python3 -c 'import sys,json
try:
    d=json.load(sys.stdin); print(d.get("id",""))
except Exception: print("")' 2>/dev/null)"

    if [ -z "$rid" ]; then
        echo "    建 Release $TAG"
        rid="$(curl -sS -m 60 -X POST "$api/releases" \
            --data-urlencode "access_token=$GITEE_TOKEN" \
            --data-urlencode "tag_name=$TAG" \
            --data-urlencode "name=$TAG" \
            --data-urlencode "body=$(head -c 2000 "$NOTES_FILE")" \
            --data-urlencode "target_commitish=${GITEE_BRANCH:-main}" \
            2>/dev/null | python3 -c 'import sys,json
try:
    d=json.load(sys.stdin); print(d.get("id",""))
except Exception: print("")' 2>/dev/null)"
    fi

    if [ -z "$rid" ]; then
        echo "    ⚠️  Gitee Release 没建成，跳过附件" >&2
        return 0
    fi

    # Gitee 的 attach_files **不做覆盖**，重传会产生重复附件。所以先取已有名字跳过。
    local existing
    existing="$(curl -sS -m 30 "$api/releases/$rid" 2>/dev/null | python3 -c 'import sys,json
try:
    d=json.load(sys.stdin)
    print("\n".join(a.get("name","") for a in d.get("assets",[])))
except Exception: pass' 2>/dev/null)"

    # 只传**本版本**的产物。原先 glob 成 *.zip，会把上一次版本的包也传上去——
    # 每个 Release 只该装自己那一版。
    for f in "$OUT_DIR"/*-"$VERSION".zip "$OUT_DIR"/*-"$VERSION".apk "$OUT_DIR"/SHA-256SUMS; do
        [ -f "$f" ] || continue
        local name; name="$(basename "$f")"
        if printf '%s\n' "$existing" | grep -qxF "$name"; then
            echo "    跳过 ${name}（已存在）"
            continue
        fi
        printf "    传 %s … " "$name"
        curl -sS -m 600 -X POST "$api/releases/$rid/attach_files" \
            -F "access_token=$GITEE_TOKEN" -F "file=@$f" 2>/dev/null \
            | python3 -c 'import sys,json
try:
    d=json.load(sys.stdin); print("✅" if d.get("browser_download_url") else "⚠️ "+json.dumps(d,ensure_ascii=False)[:80])
except Exception as e: print("⚠️", e)' 2>/dev/null
    done
    echo "    Gitee: https://gitee.com/$GITEE_REPO/releases/tag/$TAG"
}

echo "==> 发布 ${TAG} 到 Gitee（${GITEE_REPO}）"
publish_gitee

echo
echo "==> 完成"
gh release view "$TAG" --repo "$PUBLIC_REPO" --json url,assets \
    --jq '"  " + .url + "\n" + ([.assets[].name] | map("  - " + .) | join("\n"))'
