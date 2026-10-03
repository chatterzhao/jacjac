#!/usr/bin/env bash
# **推代码走这条路** ✓ —— 它先跑**满闸**，过了才推（GitHub → Gitee ✓）。
#
# ## 为什么要有它 ✗✓（2026-10-03）
#
# `pre-push` 钩子在**这台机器上跑不动满闸** ✗：闸全绿（27/27 ✓）而 `git push`
# **退 141（SIGPIPE）** ✗、远端一个 ref 都不动 ✗ —— 见 `scripts/prepush-fast.sh`
# 开头那五个实验 ✓。⇒ 钩子只跑**秒级快档** ✓，**满闸挪到这儿** ✓。
#
# ⚠️ 所以：**直接 `git push` 只过了快档** ✗。要过满闸就走这条路 ✓。
#
# ## 用法 ✓
#
#     bash scripts/push.sh                 # 当前分支 → origin → gitee
#     bash scripts/push.sh line/windows    # 指定分支
#     bash scripts/push.sh --no-gate       # 只推（**知道自己在干什么**时才用 ✓）
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

BRANCH=""
SKIP_GATE=0
for a in "$@"; do
    case "$a" in
        --no-gate) SKIP_GATE=1 ;;
        -*) echo "用法：scripts/push.sh [分支] [--no-gate]" >&2; exit 64 ;;
        *) BRANCH="$a" ;;
    esac
done
[ -n "$BRANCH" ] || BRANCH="$(git rev-parse --abbrev-ref HEAD)"

echo "════════ 推 ${BRANCH}（先满闸，再推两个远程）════════"

if [ "$SKIP_GATE" = 1 ]; then
    echo "⚠️  显式跳过满闸（--no-gate）—— **别把它当默认** ✗" >&2
else
    echo "==> 第 1 步：满闸（独占跑，别和 gradle 并行 ✓）"
    if ! bash scripts/check-all.sh; then
        echo "" >&2
        echo "❌ 满闸没过 ⇒ **不推** ✗（这就是这条路存在的意义 ✓）" >&2
        exit 1
    fi
    echo "✅ 满闸通过"
fi

for r in origin gitee; do
    echo ""
    echo "==> 推 ${r}…"
    if ! git push "$r" "$BRANCH"; then
        echo "❌ 推 ${r} 失败 ✗" >&2
        exit 1
    fi
    echo "✅ ${r} 推上了"
done
echo ""
echo "✅ 两个远程都推上了（${BRANCH}）✓"
