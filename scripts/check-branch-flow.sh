#!/usr/bin/env bash
# 平台分支必须包含 main 的一切 —— **"main 有的自己一定要有"** ✓（2026-09-26 用户定的规矩 ✓）。
#
# 为什么值得单独一条守卫 ✓：
#   这套工作方式里 **main 是集成分支** ✓（只在验证通过后往里并、并完就推两个远程 ✓），
#   而**日常开发在 dev 那条 worktree 上** ✓。于是出现一个**只在热修复时才会踩的坑** ✗：
#   出了急事直接在 main 上改、改完推走 ✓ —— 而**那几个提交【不在 dev 上** ✗，
#   接着在 dev 上干活就会**把那个修复悄悄丢掉** ✗（等下次并回 main 时才发现 ✓，或者更糟：没发现 ✓）。
#   ⇒ 所以把"main ⊆ dev"变成**一条会红的检查** ✓，而不是一句要人记住的话 ✓。
#
# 判据用 `merge-base --is-ancestor` ✓ —— 它问的正是"main 的每个提交是不是都在 dev 的历史里" ✓，
# 而不是比较文件内容 ✗（内容相同但历史分叉，照样是"没合" ✗）。
set -uo pipefail

cd "$(git rev-parse --show-toplevel)" 2>/dev/null || exit 0

DEV="${PLATFORM_BRANCH:-feat/macos-linux}"

for b in main "$DEV"; do
    git rev-parse --verify --quiet "refs/heads/$b" >/dev/null || {
        echo "  （没有 $b 分支 ⇒ 这套检查不适用，跳过 ✓）"
        exit 0
    }
done

check_pair() {   # $1=上游 $2=下游
    up="$1"; down="$2"
    git rev-parse --verify --quiet "refs/heads/$up" >/dev/null || return 0
    git rev-parse --verify --quiet "refs/heads/$down" >/dev/null || {
        echo "  （没有 $down 分支 ⇒ 这条不适用，跳过）"
        return 0
    }
    if git merge-base --is-ancestor "$up" "$down"; then
        echo "  $up ⊆ $down ✓（$down 另领先 $(git rev-list --count "$up".."$down") 个提交）"
        return 0
    fi
    echo "  ✗ $down 落后 $up $(git rev-list --count "$down".."$up") 个提交 —— $up 上有的，$down 没有。"
    echo "     那几个（最新的在前）："
    git log --oneline "$down".."$up" | head -5 | sed 's/^/       /'
    echo "     合一下就行：git merge $up"
    FAIL=1
    return 1
}

FAIL=0
# 链条：main ⊆ develop ⊆ 每条平台线（见 CONTRIBUTING.md §3.1）
check_pair main develop
check_pair develop feat/macos-linux
check_pair develop feat/windows
[ "$FAIL" = 0 ] && echo "  ✓ 分支链条完整（main ⊆ develop ⊆ 平台线）"
exit "$FAIL"
