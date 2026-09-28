#!/usr/bin/env bash
#
# 只保留最近 N 个 Release（默认 **3**），其余全删 —— GitHub ＋ Gitee 两边都做。
#
# ⭐ **这是用户定的规矩**（2026-09-28）：
#   「历史发布版本，从 github，gitee，全部删除。……**永远只保留最近三个版本**。
#     因为我们是**免费版空间不足**。」
#
# ⚠️ 为什么必须**自动做**：发一版就多一个 Release（每个都挂着 100MB+ 的产物 ✗），
#   靠人记着删**一定会忘** ✓ —— 2026-09-28 那天 GitHub 公开仓上已经堆了 **82 个** ✗
#   （最早那些是 9 月初的 ✓），而用户早就说过这条规矩 ✓。
#   ⇒ 所以它接在 `publish-public.sh` **成功之后自动跑** ✓。
#
# 用法：
#   scripts/prune-releases.sh [保留个数] [正在发的版本号]
#     · 保留个数默认 3 ✓
#     · 第二个参数（可选）是**绝不能删**的那个版本 ✓（保险 ✓）
#     · `--dry-run` 只看要删什么 ✓
#
# ⚠️ **只删 Release ✗ ÷ 【不删 tag ✗**】✓：
#   tag 是源码历史（不占空间 ✓），而 Release 的**附件**才是占空间的 ✓。
#   删掉 Release 之后 tag 还在 ⇒ 那个版本仍可从源码构建 ✓。
set -uo pipefail

KEEP=3
KEEP_VER=""
DRY=0
for a in "$@"; do
    case "$a" in
        --dry-run) DRY=1 ;;
        ''|*[!0-9]*) KEEP_VER="$a" ;;
        *) KEEP="$a" ;;
    esac
done

GH_REPO="${AIRCONTROL_GH_REPO:-chatterzhao/aircontrol}"
GITEE_REPO="${AIRCONTROL_GITEE_REPO:-zhaoquan/aircontrol}"
[ "$KEEP" -ge 1 ] 2>/dev/null || { echo "❌ 保留个数要是 >=1 的整数" >&2; exit 2; }

echo "==> 只保留最近 ${KEEP} 个 Release（GitHub: ${GH_REPO} ÷ Gitee: ${GITEE_REPO}）"
[ "$DRY" = "1" ] && echo "    （--dry-run：只看要删什么 ✓）"

# ── GitHub ────────────────────────────────────────────────
# 按创建时间**从新到旧**排 ✓，取第 N 个之后的 ✓。
if command -v gh >/dev/null 2>&1; then
    gh release list -R "$GH_REPO" -L 200 --json tagName,createdAt \
        -q "sort_by(.createdAt) | reverse | .[${KEEP}:] | .[].tagName" 2>/dev/null \
    | while read -r t; do
        [ -z "$t" ] && continue
        # ⚠️ 保险：正在发的那个**绝不删** ✓
        if [ -n "$KEEP_VER" ] && [ "$t" = "v${KEEP_VER}" ]; then
            echo "    ⏭  GitHub 跳过 ${t}（正在发的版本 ✓）"
            continue
        fi
        if [ "$DRY" = "1" ]; then
            echo "    [dry-run] GitHub 会删 $t"
        elif gh release delete "$t" -R "$GH_REPO" --yes >/dev/null 2>&1; then
            echo "    ✓ GitHub 删了 $t"
        else
            echo "    ⚠️  GitHub 删 $t 失败（跳过 ✓）"
        fi
    done
else
    echo "    ⏭  本机没有 gh ⇒ 跳过 GitHub ✓"
fi

# ── Gitee ────────────────────────────────────────────────
TOKEN="${GITEE_ACCESS_TOKEN:-}"
CRED="${AIRCONTROL_GITEE_CRED:-$HOME/.config/freely/credentials.env}"
if [ -z "$TOKEN" ] && [ -f "$CRED" ]; then
    TOKEN="$(grep -aE '^GITEE_ACCESS_TOKEN=' "$CRED" 2>/dev/null | head -1 | cut -d= -f2- | tr -d '"'"'"' \r')"
fi
if [ -z "$TOKEN" ]; then
    echo "    ⏭  没有 Gitee 令牌 ⇒ 跳过 Gitee ✓"
    exit 0
fi

# Gitee 的列表**返回顺序不保证** ⇒ 自己按 created_at 排 ✓（字符串倒序就够，ISO 时间 ✓）
curl -s --max-time 40 "https://gitee.com/api/v5/repos/${GITEE_REPO}/releases?access_token=${TOKEN}&per_page=100" \
| python3 -c "
import json,sys
try:
    a=json.load(sys.stdin)
except Exception:
    sys.exit(0)
a=[x for x in a if isinstance(x,dict)]
a.sort(key=lambda x: x.get('created_at') or '', reverse=True)
for x in a[${KEEP}:]:
    print('%s\t%s' % (x.get('id'), x.get('tag_name')))
" 2>/dev/null \
| while IFS=$'\t' read -r rid tag; do
    [ -z "$rid" ] && continue
    if [ -n "$KEEP_VER" ] && [ "$tag" = "v${KEEP_VER}" ]; then
        echo "    ⏭  Gitee 跳过 ${tag}（正在发的版本 ✓）"
        continue
    fi
    if [ "$DRY" = "1" ]; then
        echo "    [dry-run] Gitee 会删 ${tag}（id=${rid}）"
    elif curl -s --max-time 40 -X DELETE \
            "https://gitee.com/api/v5/repos/${GITEE_REPO}/releases/${rid}?access_token=${TOKEN}" \
            -o /dev/null -w '%{http_code}' | grep -q '^20'; then
        echo "    ✓ Gitee 删了 $tag"
    else
        echo "    ⚠️  Gitee 删 $tag 失败（跳过 ✓）"
    fi
done
