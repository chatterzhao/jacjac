#!/usr/bin/env bash
# 给 `check-dev-contains-main.sh` 配的自测 —— **守卫自己也得有判据** ✓。
#
# 为什么值得有它 ✓（2026-09-27 ✓）：
#   上面那条守卫在 Windows 那台上**从来没真跑过** ✗ —— 它打的是"不适用，跳过 ✓"然后 exit 0 ✓，
#   而 `check-all.sh` 里那一项照样算**通过** ✓。**一条永远绿的检查比没有检查更坏** ✗：
#   它把"没人管这块"伪装成"这块没问题" ✗。
#   ⇒ 所以这里**不验脚本实现** ✗，而是**造出那两个真实形态的假仓库** ✓，
#      看它在**该红的时候红、该绿的时候绿** ✓ —— 判据有方向，才叫判据 ✓。
#
# 三个用例都对着一件事 ✓：**`origin/main` ⊆ 平台线** ✓，而**本地 main 多旧都不算数** ✗。
#
#   a) 平台线只以 `origin/<平台线>` 形式存在（**Windows 那份 worktree 的实际形态** ✓）
#      ⇒ 必须【能跑】✓，且该报红就报红 ✓。
#   b) 本地 main 很旧、但 `origin/main` 已包含进平台线 ⇒ 该绿 ✓。
#   c) 本地 main 很旧、`origin/main` 有个提交没合 ⇒ **必须红** ✓
#      （这就是改前会白送绿的那种局面 ✗ —— 实测：改前用本地 main 当基准，同一句恒真 ✗）。
#
# 用真 git 仓库、真提交来造 ✓，不 mock ✗ —— mock 出来的"包含关系"正是我们不信的那部分 ✓。

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)" || exit 2
GUARD="$SCRIPT_DIR/check-dev-contains-main.sh"
TMP="$(mktemp -d)" || exit 2
trap 'rm -rf "$TMP"' EXIT

fails=0

# 造一个假仓库，形态与 Windows 那份 worktree 一致 ✓：
#   本地 main 停在 m1 ✓（它落后 origin/main 很多 ✓），origin/main 在 m2 ✓，
#   平台线 feat/windows 以 **origin 上的远端跟踪 ref** 形式存在 ✓（本地没有它的分支 ✓）。
# $1 名字（也是 origin 上的平台线名 ✓）  $2 平台线要不要包含 origin/main（yes/no ✓）
#
# ⚠️ **refs 直接造，不走 `git push`** ✓（2026-09-27 实测改的 ✓）：
#    最初这里搞了个真 bare 仓库 + 真 `git push` ✓，看着更"真" ✗ ——
#    但它在 MSYS/Git-Bash 下**偶发卡死**（实测卡满 120s 没动静 ✓，`git-receive-pack` 挂着不走 ✗），
#    而且第一版还因为"复用了同名目录 ⇒ `remote origin already exists`"造出假红 ✗。
#    判据要看的东西就是 `refs/remotes/origin/*` ✓ ⇒ **直接 `update-ref` 造它** ✓：
#    确定、秒回、没有子进程 ✓ —— 夹具的"真"应该真在**形态**上 ✓，不是真在"跑过一次网络"上 ✗。
mk() {
    r="$TMP/$1"
    # ⚠️ **每轮先清干净**（2026-09-27 实测踩到 ✓）：`mk` 会被调多次 ✓，
    #    目录已存在时 `git init` 只是**再初始化** ✗ ⇒ 假仓库带着上一次的 refs ✓，
    #    于是报出一个**夹具造出来的假红** ✗（症状是"该绿的用例红了"，而真判据其实是好的 ✓）。
    rm -rf "$r"
    git init -q --initial-branch=main "$r" >/dev/null 2>&1 || return 1
    cd "$r" || return 1
    git config user.email t@t; git config user.name t
    git config commit.gpgsign false
    echo 1 > f; git add f; git commit -qm "m1: main 的第一个提交" >/dev/null 2>&1
    main_stale="$(git rev-parse HEAD)"
    echo 2 > f; git commit -qam "m2: main 上后来的提交（本地 main 没有它 ✓）" >/dev/null 2>&1
    m2="$(git rev-parse HEAD)"
    # origin/main = m2 ✓（远端已经往前走了 ✓）。
    git update-ref refs/remotes/origin/main "$m2"
    # 平台线：yes ⇒ 接在 m2 上 ✓；no ⇒ 停在 m1 ✓（正是"缺 origin/main 那个提交"的形态 ✓）。
    if [ "$2" = yes ]; then
        git update-ref refs/remotes/origin/"$1" "$m2"
    else
        git update-ref refs/remotes/origin/"$1" "$main_stale"
    fi
    # 本地 main 退回到 m1 ⇒ **形态上等价于"落后 origin/main 一大截"** ✓。
    git update-ref refs/heads/main "$main_stale"
    cd - >/dev/null || return 1
}

# 跑一次守卫，只回 exit code ✓（输出留着给失败时看 ✓）。
run() {
    ( cd "$1" && PLATFORM_BRANCH="$2" bash "$GUARD" --repo="$1" ) >"$TMP/out.txt" 2>&1
    echo $?
}

# ---- a) 只有 origin/<平台线>，没有本地分支；且 origin/main 没合进来 ⇒ 必须红 ----
mk feat/windows no
code="$(run "$TMP/feat/windows" feat/windows)"
if [ "$code" = 0 ]; then
    echo "  ✗ a) 平台线只以 origin/feat/windows 存在、且缺 origin/main 的一个提交 ⇒ 该红，却绿了"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
else
    if grep -q "feat/windows" "$TMP/out.txt"; then
        echo "  ✓ a) 没有本地分支时也会真跑，并报出落后 ✓"
    else
        echo "  ✗ a) 红了，但输出里没提平台线的名字（看不清比的是谁 ✗）"
        sed 's/^/       /' "$TMP/out.txt"
        fails=$((fails + 1))
    fi
fi

# ---- b) origin/main 已合进平台线 ⇒ 必须绿 ----
mk feat/windows yes
code="$(run "$TMP/feat/windows" feat/windows)"
if [ "$code" = 0 ]; then
    echo "  ✓ b) origin/main 已在平台线里 ⇒ 绿 ✓"
else
    echo "  ✗ b) 明明包含了 origin/main，却红了"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
fi

# ---- c) 本地 main 很旧 + origin/main 没合 ⇒ 红（改前那种局面会白送绿 ✗）----
mk feat/windows no
# 再确认一次形态：本地 main 确实够不到 origin/main ✓（构造失败要吵出来 ✓，别静悄悄地"通过" ✗）。
if git -C "$TMP/feat/windows" merge-base --is-ancestor refs/remotes/origin/main refs/heads/main 2>/dev/null; then
    echo "  ✗ c) 造场景失败：本地 main 居然已经包含 origin/main（这样验不出第②个坑 ✗）"
    fails=$((fails + 1))
else
    code="$(run "$TMP/feat/windows" feat/windows)"
    if [ "$code" != 0 ]; then
        echo "  ✓ c) 本地 main 过期也照样按 origin/main 判 ⇒ 报红 ✓"
    else
        echo "  ✗ c) 本地 main 过期把判据骗绿了 —— 第②个坑又回来了"
        sed 's/^/       /' "$TMP/out.txt"
        fails=$((fails + 1))
    fi
fi

# ---- d) 那条线在本地和 origin 上都不存在 ⇒ 必须红 ✓（以前是"跳过 ✓" ✗）----
mk feat/windows yes
code="$(run "$TMP/feat/windows" feat/nonexistent)"
if [ "$code" != 0 ]; then
    echo "  ✓ d) 分支名写错时【没跑】= 红 ✓（以前这里会打\"跳过\"并绿 ✗）"
else
    echo "  ✗ d) 分支名不存在却绿了 —— 正是"永远绿的检查"那个毛病"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
fi

if [ "$fails" != 0 ]; then
    echo "     ✗ check-dev-contains-main.sh 的判据自测没过（$fails 项）"
    exit 1
fi
echo "     ✓ 判据自测：4/4（按 origin/main 判、没有本地分支也跑、名字写错会红）"
exit 0
