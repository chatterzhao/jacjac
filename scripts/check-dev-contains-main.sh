#!/usr/bin/env bash
# 平台线必须包含 main 的一切 —— **"main 有的自己一定要有"** ✓（2026-09-26 用户定的规矩 ✓）。
#
# 为什么值得单独一条守卫 ✓：
#   这套工作方式里 **main 是集成分支** ✓（只在验证通过后往里并、并完就推两个远程 ✓），
#   而**日常开发在各平台那条线上** ✓。于是出现一个**只在热修复时才会踩的坑** ✗：
#   出了急事直接在 main 上改、改完推走 ✓ —— 而**那几个提交不在平台线上** ✗，
#   接着在平台线上干活就会**把那个修复悄悄丢掉** ✗（等下次并回 main 时才发现 ✓，或者更糟：没发现 ✓）。
#   ⇒ 所以把"main ⊆ 平台线"变成**一条会红的检查** ✓，而不是一句要人记住的话 ✓。
#
# 判据用 `merge-base --is-ancestor` ✓ —— 它问的正是"main 的每个提交是不是都在平台线的历史里" ✓，
# 而不是比较文件内容 ✗（内容相同但历史分叉，照样是"没合" ✗）。
#
# ⚠️ **2026-09-27 修掉两处「假绿」** ✓（Windows 那台上实测出来的 ✓）：
#
#   ① **另一条平台线的分支名，在你这台的 worktree 里可能压根不存在** ✗：
#      Mac 上把 `dev` 改名成 `feat/macos-linux` 了 ✓，而**本地分支是按 worktree 分的** ✗
#      （`refs/heads/...` 每个 worktree 各一套 ✓，`refs/remotes/...` 才是共享的 ✓）。
#      ⇒ 原来那句"没有 feat/macos-linux ⇒ 跳过 ✓"在 **Windows 上恒成立** ✗✗ ——
#      而 Windows 正是用 `PLATFORM_BRANCH=feat/windows` 跑它的那台 ⇒ **守卫一次都没真跑过** ✗
#      （实测：改前两个 worktree 都打"跳过"并 exit 0 ✓）。
#   ② **基准拿的是「本地 main」** ✗：Windows 那份 worktree 的 `main` 落后 `origin/main`
#      **784 个提交** ✓（实测 ✓），于是 `is-ancestor(main, 平台线)` 白送真 ✗ ——
#      实测同一次检查里，`feat/windows` 明明缺 `origin/main` 的 `a77c3756` ✓，
#      换 `origin/main` 当基准立刻变红 ✓。**基准过期，判据就是装饰** ✗。
#   ⇒ 所以：**基准一律优先 `origin/main`** ✓（多人多机下这才是"main 有什么"的共享事实 ✓），
#      平台线**本地分支优先、没有就退到 `origin/<那条线>`** ✓，并把**实际比的是哪两个 ref** 打出来 ✓
#      —— 不然下次又是"看着绿、其实没跑" ✗。

set -uo pipefail

# 只认 `--repo=<路径>` 这种**显式**写法 ✓：它给自测当挂载点用 ✓（指一个假仓库去验这套判据本身 ✓），
# 而**不**把位置参数当仓库根 ✗ —— 那样 `check-all.sh` 万一传进来 `--changed` 之类，
# 就会被误当成路径，检查随即静悄悄地绿 ✗。
ROOT=""
for a in "$@"; do
    case "$a" in
        --repo=*) ROOT="${a#--repo=}" ;;
    esac
done
[ -n "$ROOT" ] || ROOT="$(git rev-parse --show-toplevel 2>/dev/null)"
[ -n "$ROOT" ] || exit 0
cd "$ROOT" || exit 0

DEV="${PLATFORM_BRANCH:-feat/macos-linux}"

# main 的"最好那份"：有 origin/main 就用它（顺手刷一下 ✓；拉不动就用现有那份 ✓，只标一句 ✓）。
base=main
if git rev-parse --verify --quiet refs/remotes/origin/main >/dev/null; then
    base=origin/main
    err="$(git fetch --quiet origin main 2>&1)" || \
        echo "  ⚠️ 拉 origin/main 失败（用现有那份比 ✓，可能不是最新 ✓）：$(printf '%s' "$err" | head -1)"
fi
git rev-parse --verify --quiet "refs/remotes/$base" >/dev/null \
    || git rev-parse --verify --quiet "refs/heads/$base" >/dev/null || {
    echo "  （连 main 都找不到 ⇒ 这套检查不适用，跳过 ✓）"
    exit 0
}

# 平台线：本地分支优先 ✓，没有就退到 origin 上的同名分支 ✓（worktree 之间不共享 refs/heads ✓）。
devref=""
for c in "refs/heads/$DEV" "refs/remotes/origin/$DEV"; do
    if git rev-parse --verify --quiet "$c" >/dev/null; then devref="$c"; break; fi
done
if [ -z "$devref" ]; then
    echo "  ✗ **本地和 origin 上都没有那条平台线** ⇒ 这套检查【没跑】，不是"不适用"。"
    echo "     名字写错、或这条线还没建，都会落在这里 ✓ ——"
    echo "     用 PLATFORM_BRANCH=<你这台在开发的那条线> 跑 ✓，别让守卫静悄悄地绿 ✗。"
    exit 1
fi

if git merge-base --is-ancestor "$base" "$devref"; then
    ahead=$(git rev-list --count "$base".."$devref")
    echo "  $base ⊆ ${DEV} ✓（$devref 另领先 $ahead 个提交 ✓）"
    # 顺手把"本地 main 有多旧"说出来 ✓ —— 它就是第②条那个坑的现场证据 ✓（但**不算失败** ✗）。
    if git rev-parse --verify --quiet refs/heads/main >/dev/null \
       && ! git merge-base --is-ancestor "$base" main; then
        echo "     ⚠️ 本地 main 落后 $base $(git rev-list --count main.."$base") 个提交 —— 本次比的是 $base ✓（别拿本地 main 当基准 ✗）"
    fi
    # ⚠️ **守卫不在这儿调自测** ✓（2026-09-27 实测踩到 ✓）：一开始它调了 ✓，
    #    而自测里**每一步都要调这个守卫** ✓ ⇒ **无限递归** ✗ ——
    #    实测挂出 18 层 bash、每层再 fork 一个自己 ✓，整台机器卡到必须手工杀进程 ✗。
    #    ⇒ 自测由 `check-all.sh` **单独一步**跑 ✓（在那儿正好也只跑一次 ✓），
    #      守卫本身只做判据、不再回头调别人 ✓。
    exit 0
fi

missing=$(git rev-list --count "$devref".."$base")
echo "  ✗ **${DEV} 落后 main $missing 个提交** —— main 上有的，${DEV} 没有。"
echo "     那几个（最新的在前）："
git log --oneline "$devref".."$base" | head -5 | sed 's/^/       /'
echo "     比的是 $base ⊆ $devref ✓"
echo "     合一下就行：git -C <那条线的 worktree> merge main"
exit 1
