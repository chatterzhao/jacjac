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

if git merge-base --is-ancestor main "$DEV"; then
    ahead=$(git rev-list --count main.."$DEV")
    echo "  main ⊆ $DEV ✓（$DEV 另领先 $ahead 个提交 ✓）"
    exit 0
fi

missing=$(git rev-list --count "$DEV"..main)
echo "  ✗ **$DEV 落后 main $missing 个提交** —— main 上有的，$DEV 没有。"
echo "     那几个（最新的在前）："
git log --oneline "$DEV"..main | head -5 | sed 's/^/       /'
echo "     合一下就行：git -C <那个 worktree> merge main"
exit 1
