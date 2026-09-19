#!/usr/bin/env bash
#
# 把**用户文档**和**构建产物**发到公开仓（GitHub + Gitee）。
#
# 这是「发布到公开仓」的**唯一实现**。本地 `release.sh` 调它，
# GitHub Actions 也调它——**同一个脚本，两条路，结果一样**。
# 之前本地一套、CI 一套，正是"每次结果不一样"的根源。
#
# 用法：
#   scripts/publish-public.sh <版本号> --dir <产物目录> [--notes <说明文件>] [--dry-run] [--no-docs]
#
# 例：
#   scripts/publish-public.sh 0.1.2 --dir build/release
#   scripts/publish-public.sh 0.1.2 --dir dist --dry-run
#
# 环境变量：
#   AIRCONTROL_PUBLIC_DIR     公开仓本地目录；不存在就按下面的 remote 克隆
#   AIRCONTROL_PUBLIC_REMOTE  GitHub 侧（默认本机的 SSH 别名）
#   AIRCONTROL_GITEE_REMOTE   Gitee 侧
#   GITEE_ACCESS_TOKEN        Gitee 令牌（发 Gitee Release 用）
#   GH_TOKEN / gh 登录         发 GitHub Release 用
#
set -euo pipefail

VERSION=""
ART_DIR=""
NOTES_FILE=""
DRY_RUN=0
SYNC_DOCS=1

while [ $# -gt 0 ]; do
    case "$1" in
        --dir)      ART_DIR="${2:?--dir 需要路径}"; shift 2 ;;
        --notes)    NOTES_FILE="${2:?--notes 需要路径}"; shift 2 ;;
        --dry-run)  DRY_RUN=1; shift ;;
        --no-docs)  SYNC_DOCS=0; shift ;;
        -h|--help)  sed -n '2,26p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        -*)         echo "未知参数：$1" >&2; exit 2 ;;
        *)          VERSION="$1"; shift ;;
    esac
done

[ -n "$VERSION" ] || { echo "用法：$0 <版本号> --dir <产物目录>" >&2; exit 2; }
[ -n "$ART_DIR" ] || { echo "缺少 --dir" >&2; exit 2; }
[ -d "$ART_DIR" ] || { echo "产物目录不存在：$ART_DIR" >&2; exit 1; }

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TAG="v$VERSION"
PUBLIC_REPO="${AIRCONTROL_PUBLIC_REPO:-chatterzhao/aircontrol}"
GITEE_REPO="${AIRCONTROL_GITEE_REPO:-zhaoquan/aircontrol}"
PUBLIC_REMOTE="${AIRCONTROL_PUBLIC_REMOTE:-git@github-chatterzhao:chatterzhao/aircontrol.git}"
GITEE_REMOTE="${AIRCONTROL_GITEE_REMOTE:-git@gitee-zhaoquan:zhaoquan/aircontrol.git}"

# Gitee 没有官方 CLI，只能走 REST + 令牌。环境变量没有就退回本机已有的凭据文件。
GITEE_TOKEN="${GITEE_ACCESS_TOKEN:-}"
if [ -z "$GITEE_TOKEN" ] && [ -f "$HOME/.config/freely/credentials.env" ]; then
    GITEE_TOKEN="$(grep -m1 '^GITEE_ACCESS_TOKEN=' "$HOME/.config/freely/credentials.env" | cut -d= -f2- | tr -d '"'"'"' \r\n')"
    [ -n "$GITEE_TOKEN" ] && echo "==> 注意：Gitee 令牌取自 ~/.config/freely/credentials.env（另一个项目的凭据）"
fi

ART_DIR="$(cd "$ART_DIR" && pwd)"
echo "==> 发布 ${TAG}（产物：${ART_DIR}）"

# Release 说明：优先用 --notes 给的文件，否则从 CHANGELOG 里切出本版本那一节
if [ -z "$NOTES_FILE" ]; then
    NOTES_FILE="$(mktemp)"
    NOTES="$(awk -v ver="$VERSION" '
        $0 ~ "^## \\[" ver "\\]" {f=1; next}
        f && /^## \[/ {exit}
        f {print}
    ' "$REPO_ROOT/dist/public-repo/CHANGELOG.md" 2>/dev/null || true)"
    {
        [ -n "$NOTES" ] && echo "$NOTES" || echo "版本 $VERSION"
        echo
        echo "---"
        echo
        echo '**校验**：下载后请核对 `SHA-256SUMS`：'
        echo
        echo '```bash'
        echo 'shasum -a 256 -c SHA-256SUMS'
        echo '```'
        echo
        echo "安装步骤见 [安装执行端](https://github.com/${PUBLIC_REPO}/blob/main/docs/install-server.md)。"
    } > "$NOTES_FILE"
fi

# ── 0. 更新 latest.json ──────────────────────────────────────────────────────
#
# 客户端「检查更新」读的就是它（raw 文件，**不走 API**）。
#
# 为什么不用 API：实测 **Gitee 的 API 对未认证请求直接限流**
# （`403 Forbidden (Rate Limit Exceeded)`，带 token 才 200），而 App 不可能带 token。
# 仓库里的普通文件没这个问题。
#
# 发版时**必须**更新它，否则客户端永远看到旧版本号。
LATEST_JSON="$REPO_ROOT/dist/public-repo/latest.json"
cat > "$LATEST_JSON" <<JSON
{
  "client": "$VERSION",
  "daemon": "$VERSION"
}
JSON
echo "==> latest.json → $VERSION"

# ── 1. 同步用户文档 ───────────────────────────────────────────────────────────

if [ "$SYNC_DOCS" = 1 ]; then
    echo "==> 同步用户文档到公开仓"
    PUBLIC_DIR="${AIRCONTROL_PUBLIC_DIR:-}"
    if [ -z "$PUBLIC_DIR" ]; then
        # 本地：与私有仓平级的克隆；CI：工作区下的临时目录
        if [ -d "$REPO_ROOT/../aircontrol-public/.git" ]; then
            PUBLIC_DIR="$REPO_ROOT/../aircontrol-public"
        elif [ -d "$REPO_ROOT/../aircontrolpublicrepo/.git" ]; then
            PUBLIC_DIR="$REPO_ROOT/../aircontrolpublicrepo"
        else
            PUBLIC_DIR="$(mktemp -d)/aircontrol-public"
        fi
    fi

    if [ ! -d "$PUBLIC_DIR/.git" ]; then
        echo "    克隆公开仓到 $PUBLIC_DIR"
        git clone -q "$PUBLIC_REMOTE" "$PUBLIC_DIR"
    fi

    # origin 挂**两个 push 地址**：一条 push 同时到 GitHub 和 Gitee。
    # 每次重设一遍而不是"没有才加"——否则换了 remote（本地 SSH ↔ CI 的 HTTPS 令牌）
    # 会残留旧地址，推到一半失败。
    git -C "$PUBLIC_DIR" remote set-url origin "$PUBLIC_REMOTE"
    git -C "$PUBLIC_DIR" remote set-url --delete --push origin 2>/dev/null || true
    git -C "$PUBLIC_DIR" remote set-url --add --push origin "$PUBLIC_REMOTE"
    git -C "$PUBLIC_DIR" remote set-url --add --push origin "$GITEE_REMOTE"

    rsync -a --delete --exclude '.git' "$REPO_ROOT/dist/public-repo/" "$PUBLIC_DIR/"
    if git -C "$PUBLIC_DIR" diff --quiet && git -C "$PUBLIC_DIR" diff --cached --quiet; then
        echo "    文档无变化"
    elif [ "$DRY_RUN" = 1 ]; then
        echo "    [dry-run] 文档有变化，未推送"
    else
        git -C "$PUBLIC_DIR" add -A
        git -C "$PUBLIC_DIR" commit -q -m "docs: 同步用户文档（${TAG}）"
        git -C "$PUBLIC_DIR" push -q origin HEAD
        echo "    文档已推送（GitHub + Gitee）"
    fi
fi

# ── 2. 收集本版本的产物 ───────────────────────────────────────────────────────

# **只挑本版本的**：早先用 *.zip 通配，把上一版的包也传了上去（真踩过）。
shopt -s nullglob
ASSETS=("$ART_DIR"/*-"$VERSION".zip "$ART_DIR"/*-"$VERSION".apk "$ART_DIR"/SHA-256SUMS)
shopt -u nullglob

if [ ${#ASSETS[@]} -eq 0 ]; then
    echo "⚠️  产物目录里没有 ${VERSION} 的文件，发布中止" >&2
    exit 1
fi
echo "==> 产物 ${#ASSETS[@]} 个：$(printf '%s ' "${ASSETS[@]##*/}")"

# SHA-256SUMS **只覆盖本版本的文件**，在这里重新生成一遍。
# 原先它在构建脚本里按「目录里所有文件」生成——于是每个 Release 都带着
# 别的版本的哈希，用户照着校验会一脸问号。
(
    cd "$ART_DIR"
    rm -f SHA-256SUMS
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum ./*-"$VERSION".zip ./*-"$VERSION".apk 2>/dev/null > SHA-256SUMS
    else
        shasum -a 256 ./*-"$VERSION".zip ./*-"$VERSION".apk 2>/dev/null > SHA-256SUMS
    fi
)
echo "    SHA-256SUMS 覆盖本版本 $(grep -c . "$ART_DIR/SHA-256SUMS" 2>/dev/null || echo 0) 个文件"

if [ "$DRY_RUN" = 1 ]; then
    echo "==> [dry-run] 到此为止，未发布"
    exit 0
fi

# ── 3. GitHub Release ─────────────────────────────────────────────────────────

echo "==> 发布 ${TAG} 到 ${PUBLIC_REPO}"
if gh release view "$TAG" --repo "$PUBLIC_REPO" >/dev/null 2>&1; then
    echo "    Release 已存在，覆盖产物"
    gh release upload "$TAG" --repo "$PUBLIC_REPO" --clobber "${ASSETS[@]}"
else
    gh release create "$TAG" --repo "$PUBLIC_REPO" \
        --title "$TAG" --notes-file "$NOTES_FILE" "${ASSETS[@]}"
fi

# ── 4. Gitee Release ──────────────────────────────────────────────────────────
#
# 为什么两边都发：GitHub 的下载会 302 跳到 release-assets.githubusercontent.com
# 和 *.blob.core.windows.net，国内常连不上——页面能开、下载没进度。
# Gitee 是国内可达的那条路。

if [ -z "$GITEE_TOKEN" ]; then
    echo "⚠️  没有 Gitee 令牌，跳过 Gitee。设 GITEE_ACCESS_TOKEN 后重跑本脚本即可（GitHub 侧不会重复发）。" >&2
else
    echo "==> 发布 ${TAG} 到 Gitee（${GITEE_REPO}）"
    api="https://gitee.com/api/v5/repos/${GITEE_REPO}"

    gitee_id() {
        python3 -c 'import sys,json
try:
    print(json.load(sys.stdin).get("id",""))
except Exception: print("")'
    }

    rid="$(curl -sS -m 30 "$api/releases/tags/$TAG" 2>/dev/null | gitee_id)"

    # Gitee 的附件对象**只有 name 和 browser_download_url，没有 id**，
    # 无法单独替换某个附件。重发同一版本只能整条删掉重建，
    # 否则会留下上一次构建的包——发出去的 0.1.2 就曾带着已修的 bug。
    if [ -n "$rid" ]; then
        echo "    Release 已存在，删掉重建（Gitee 附件不能单独替换）"
        curl -sS -m 60 -X DELETE "$api/releases/$rid" \
            --data-urlencode "access_token=$GITEE_TOKEN" >/dev/null 2>&1 || true
        rid=""
    fi

    rid="$(curl -sS -m 60 -X POST "$api/releases" \
        --data-urlencode "access_token=$GITEE_TOKEN" \
        --data-urlencode "tag_name=$TAG" \
        --data-urlencode "name=$TAG" \
        --data-urlencode "body=$(head -c 2000 "$NOTES_FILE")" \
        --data-urlencode "target_commitish=${GITEE_BRANCH:-main}" \
        2>/dev/null | gitee_id)"

    if [ -z "$rid" ]; then
        echo "⚠️  Gitee Release 没建成（令牌权限？仓库不存在？）" >&2
    else
        for f in "${ASSETS[@]}"; do
            printf "    传 %s … " "$(basename "$f")"
            curl -sS -m 600 -X POST "$api/releases/$rid/attach_files" \
                -F "access_token=$GITEE_TOKEN" -F "file=@$f" 2>/dev/null \
                | python3 -c 'import sys,json
try:
    d=json.load(sys.stdin); print("✅" if d.get("browser_download_url") else "⚠️ "+json.dumps(d,ensure_ascii=False)[:80])
except Exception as e: print("⚠️", e)'
        done
        echo "    Gitee: https://gitee.com/${GITEE_REPO}/releases/tag/${TAG}"
    fi
fi

echo
echo "==> 发布完成"
gh release view "$TAG" --repo "$PUBLIC_REPO" --json url,assets \
    --jq '"  GitHub " + .url + "\n" + ([.assets[].name] | map("    - " + .) | join("\n"))'
