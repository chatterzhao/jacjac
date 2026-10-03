#!/usr/bin/env bash
# **把三方件（tmux / psmux / …）作为 Release 附件传上去** ✓ —— 官方原名 ＋ sha256 清单 ✓。
#
# ## 为什么要有它 ✗✓（用户 2026-10-03 定的方向 ✓）
#
# 用户原话的意思 ✓：「tmux / psmux / tailscale 这些三方应用**不应该打进发行包** ✓，
# 而应该**修改上传脚本，直接传到 release** ✓，**名字用官方的** ✓」——
# 理由是「**官方下载慢** ✓，我们有 GitHub ＋ Gitee ✓，**国内用 Gitee 不慢** ✓」。
#
# ⚠️ **顺序要紧** ✗✓：**先把"能传"做出来** ✓（本脚本 ✓）⇒ **再把"包里不带"切过去** ✓。
#   反过来做（先不带了、还没地方下 ✗）⇒ 用户的会话功能**当场没了** ✗✓（那是回归 ✗）。
#
# ## 默认是 **dry-run** ✓✓（这是故意的 ✓）
#
# 不传任何东西、只把**要传什么、多大、sha256 多少、从哪来**打出来 ✓。
# 真要传得显式加 `--upload` ✓ —— 发布链路里的东西，**默认不许有副作用** ✗✓。
#
# ## 用法 ✓
#
#     bash scripts/upload-third-party.sh                 # 看一眼（不传 ✓）
#     bash scripts/upload-third-party.sh --upload        # 真传（GitHub ＋ Gitee ✓）
#     bash scripts/upload-third-party.sh --tag v0.2.6    # 指定挂到哪个 release ✓
#     bash scripts/upload-third-party.sh --github-only   # 只传 GitHub ✓
#
# ## ⚠️ 两条本仓踩过的坑（这里都堵住了 ✓）
#
#   ① **Gitee 会把附件名里的 `+` 规范化成空格** ✗✓（`lib-gitee-assets.sh:7-21` ✓）
#      —— 而"官方原名"里**真有可能带 `+`** ✓ ⇒ 这里**当场拒绝**并让人改名 ✓（别传上去再debug ✗）。
#   ② **文件名要和上游对得上** ✓（用户点名"名字用官方的" ✓）⇒ 清单里**记下上游 URL** ✓，
#      谁都能核 ✓。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

UPLOAD=0
TAG=""
GITHUB_ONLY=0
GITEE_ONLY=0
FROM=""
for a in "$@"; do
    case "$a" in
        --upload) UPLOAD=1 ;;
        --github-only) GITHUB_ONLY=1 ;;
        --gitee-only) GITEE_ONLY=1 ;;
        --tag=*) TAG="${a#--tag=}" ;;
        --tag) shift; TAG="${1:-}" ;;
        --from=*) FROM="${a#--from=}" ;;
        -*) echo "用法：scripts/upload-third-party.sh [--upload] [--tag vX.Y.Z] [--from <目录>] [--github-only|--gitee-only]" >&2; exit 64 ;;
    esac
done
[ -n "$FROM" ] || FROM="$PWD/vendor"

GITEE_REPO="${AIRCONTROL_GITEE_REPO:-zhaoquan/aircontrol}"
GITEE_TOKEN="${GITEE_ACCESS_TOKEN:-}"

# ── 清单：**官方原名 → 上游** ✓（加新件就在这儿加一行 ✓，别在别处另发明一套 ✓）──────
#   字段：<本机路径模式>|<官方文件名>|<平台>|<版本>|<上游 URL>|<许可证>
ASSETS=(
  "vendor/tmux/v3.7c/tmux-3.7c-linux-x86_64.tar.gz|tmux-3.7c-linux-x86_64.tar.gz|linux-x64|3.7c|https://github.com/tmux/tmux/releases|ISC"
  "vendor/tmux/v3.7c/tmux-3.7c-macos-arm64.tar.gz|tmux-3.7c-macos-arm64.tar.gz|macos-arm64|3.7c|https://github.com/tmux/tmux/releases|ISC"
  "vendor/tmux/v3.7c/tmux-3.7c-macos-x86_64.tar.gz|tmux-3.7c-macos-x86_64.tar.gz|macos-x64|3.7c|https://github.com/tmux/tmux/releases|ISC"
  "vendor/psmux/v3.3.8/psmux-v3.3.8-windows-x64.zip|psmux-v3.3.8-windows-x64.zip|windows-x64|v3.3.8|https://github.com/psmux/psmux/releases|MIT"
)

sha_of() {   # sha256：macOS 上是 shasum，Linux/Windows(Git Bash) 上是 sha256sum ✓
    if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | awk '{print $1}'
    else shasum -a 256 "$1" | awk '{print $1}'; fi
}

echo "════════ 三方件 → Release 附件（$( [ "$UPLOAD" = 1 ] && echo '真传 ✓' || echo '只看不动 ✗（默认）' )）════════"
[ -n "$TAG" ] && echo "  目标 release：${TAG} ✓" || echo "  ⚠️ 没给 --tag ⇒ 只算清单，不传 ✓"

FOUND=0
MISSING=0
JSON_ROWS=()
for row in "${ASSETS[@]}"; do
    IFS='|' read -r pattern official platform version upstream license <<<"$row"
    # ⚠️ 资产名里**不许有 `+`** ✗✓（Gitee 会规范化成空格 ⇒ 判据永远比不上 ✓）
    case "$official" in
        *+*) echo "  ❌ 官方名里有 '+'：${official} ✗ —— Gitee 会把它变成空格 ⇒ 判据永远对不上 ✓" >&2
             echo "     （真要发，就先和上游确认一个不含 '+' 的名字 ✓；别传上去才发现 ✗）" >&2
             exit 1 ;;
    esac
    src="$FROM/${pattern#vendor/}"
    [ -f "$src" ] || src="$pattern"      # 也允许直接从仓库根的路径读 ✓
    if [ ! -f "$src" ]; then
        echo "  ⏭  本机没有：${pattern}（跳过 ✓ —— 别的机器上补齐再传 ✓）"
        MISSING=$((MISSING + 1))
        continue
    fi
    size=$(wc -c < "$src" | tr -d ' ')
    sha=$(sha_of "$src")
    FOUND=$((FOUND + 1))
    printf '  ✓ %-38s %8s B  sha256=%s\n' "$official" "$size" "${sha:0:16}…"
    JSON_ROWS+=("    {\"name\": \"${official}\", \"platform\": \"${platform}\", \"version\": \"${version}\", \"bytes\": ${size}, \"sha256\": \"${sha}\", \"upstream\": \"${upstream}\", \"license\": \"${license}\"}")
done

OUT="dist/public-repo/THIRD-PARTY.json"
{
    echo "{"
    echo "  \"note\": \"三方件的官方原名 ＋ sha256 ✓ —— 校验用：sha256sum <文件>（macOS: shasum -a 256）\""
    echo "  ,\"assets\": ["
    printf '%s\n' "$(IFS=$',\n'; echo "${JSON_ROWS[*]}")" | sed '$!s/$/,/'
    echo "  ]"
    echo "}"
} > "$OUT"
echo ""
echo "  清单写到：${OUT} ✓（${FOUND} 份找到 ／ ${MISSING} 份本机没有 ✓）"

if [ "$UPLOAD" != 1 ]; then
    echo ""
    echo "  ⚠️ **这是 dry-run** ✗ —— 什么都没传 ✓。真要传：加 --upload ✓"
    exit 0
fi

if [ -z "$TAG" ]; then
    echo "❌ --upload 必须配 --tag（挂到哪个 release 上 ✗）" >&2
    exit 64
fi

fail=0
if [ "$GITEE_ONLY" != 1 ]; then
    command -v gh >/dev/null 2>&1 || { echo "❌ 没有 gh（传 GitHub 要它 ✓）" >&2; exit 1; }
    for row in "${ASSETS[@]}"; do
        IFS='|' read -r pattern official _ _ _ _ _ <<<"$row"
        src="$FROM/${pattern#vendor/}"; [ -f "$src" ] || src="$pattern"
        [ -f "$src" ] || continue
        echo "  → GitHub: ${official}"
        gh release upload "$TAG" "$src#${official}" --clobber || fail=$((fail + 1))
    done
fi
if [ "$GITHUB_ONLY" != 1 ]; then
    if [ -z "$GITEE_TOKEN" ]; then
        echo "⚠️  没有 GITEE_ACCESS_TOKEN ⇒ **跳过 Gitee** ✗（不是"传成功了" ✓）" >&2
    else
        for row in "${ASSETS[@]}"; do
            IFS='|' read -r pattern official _ _ _ _ _ <<<"$row"
            src="$FROM/${pattern#vendor/}"; [ -f "$src" ] || src="$pattern"
            [ -f "$src" ] || continue
            echo "  → Gitee: ${official}"
            # ⚠️ Gitee 的附件上传接口就这一个 ✓（`+` 那个坑上面已经拦掉了 ✓）
            curl -fsS -X POST \
                "https://gitee.com/api/v5/repos/${GITEE_REPO}/releases/${TAG}/attach_files" \
                -F "access_token=${GITEE_TOKEN}" \
                -F "file=@${src};filename=${official}" >/dev/null || fail=$((fail + 1))
        done
    fi
fi
echo ""
[ "$fail" = 0 ] && echo "✅ 传完了（失败 0 ✓）" || { echo "❌ 有 ${fail} 个没传上 ✗" >&2; exit 1; }
