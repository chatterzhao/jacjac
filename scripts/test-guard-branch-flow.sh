#!/usr/bin/env bash
# 给 `check-branch-flow.sh` 配的判据自测 —— **守卫自己也得有判据** ✓。
#
# ## 为什么值得有它 ✓（2026-09-27 ✓）
#
# 那条守卫在 Windows 那台上**从来没真跑过** ✗ —— 它打的是"不适用，跳过 ✓"然后 exit 0 ✓，
# 而 `check-all.sh` 里那一项照样算**通过** ✓。**一条永远绿的检查比没有检查更坏** ✗：
# 它把"没人管这块"伪装成"这块没问题" ✗。
# ⇒ 所以这里**不验脚本实现** ✗，而是**造出那几个真实形态的假仓库** ✓，
#    看它在**该红的时候红、该绿的时候绿** ✓ —— 判据有方向，才叫判据 ✓。
#
# ## 用例（每个都对应一个真踩过的形态 ✓）
#
#   a) **别的分支只以 `origin/<名字>` 存在** ✓（Windows 那份 worktree 的实际形态 ✓：
#      本地只有 `line/windows` ✓，`develop` 与 `line/macos-linux` 都只在 origin 上 ✓）
#      ⇒ 必须【能跑】✓，且该报红就报红 ✓（改前这里恒打"跳过"并绿 ✗）。
#   b) **链条完整**（`main ⊆ develop ⊆ 本机线` ✓）⇒ 该绿 ✓。
#   c) **本地 main 很旧、origin/main 才是真的** ✓ ⇒ 必须按 `origin/*` 判 ✓
#      （改前拿本地 main 当基准 ⇒ 白送真 ✗）。
#   d) **分支名写错 / 那条线还没建** ⇒ 必须**红** ✓（不是"跳过 ✓" ✗）。
#   e) **另一条线落后 ⇒ 只提示、不红** ✓（一条恒红的检查和一条恒绿的一样坏 ✗ ——
#      另一条线的事这台机改不了 ✓）。
#
# 用真 git 仓库、真提交来造 ✓，不 mock ✗ —— mock 出来的"包含关系"正是我们不信的那部分 ✓。
#
# ⚠️ **夹具那一课**（2026-09-27 实测踩到 ✓，第一次写这个脚本时栽的 ✓）：
#   · 目录不先清 ⇒ `git init` 变成"再初始化" ⇒ 假仓库**带着上一次的 refs** ⇒ 假红 ✗；
#   · `git push` 在 MSYS 下**偶发卡死 120s** ✗ ⇒ 改成直接 `update-ref` 造 refs ✓
#     （判据看的就是那几个 ref ✓，夹具的"真"该真在**形态**上 ✓）。

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)" || exit 2
GUARD="$SCRIPT_DIR/check-branch-flow.sh"
TMP="$(mktemp -d)" || exit 2
trap 'rm -rf "$TMP"' EXIT

fails=0

# 造一个假仓库，形态照抄 Windows 那份 worktree ✓：
#   · 本地**只有** `main` 与 `line/windows` 这两个分支 ✓ ——
#     `develop` 与 `line/macos-linux` **只在 origin 上** ✓（那是 Windows 上的真实形态 ✓）
#   · 本地 `main` 停在 m1（落后一大截 ✓）；`origin/main` 在 **m3**（远端已经往前走了 ✓）
#   · `origin/develop` 按用例接在 m2 或 m3 上 ✓；`origin/line/windows` 按用例接在 m2 或 m3 上 ✓
#
# ⚠️ **为什么要三段** ✗✓（2026-09-27 自测第一版就栽在这儿 ✓）：
#   两段（m1/m2）时，"`develop` 包不包含 `origin/main`"这件事**根本造不出来** ✓ ——
#   因为 `origin/main` 与 `develop` 都指向那唯一的 m2 ✓ ⇒ c 用例**必然假绿** ✗，
#   而它想验的恰恰是"**基准过期会不会把判据骗绿**" ✓。**夹具得能让那个错真的发生** ✓。
# 两个旋钮都是**显式**的 ✓（自测前几版栽在"夹具自己决定形态"上 ✓）：
#   $2 = 本地 `line/windows` 接在哪：m2 | m3
#   $3 = `origin/develop` 接在哪：m1（不含 origin/main ✗）| m2（等于本机线 ✓）| m3（领先本机线 ✗）
# 夹具形态 = **自然形态** ✓（真实仓库就是这个样子 ✓）：
#
#     origin/main    = m2   （里程碑）
#     origin/develop = m3   （develop 领先 main 一个提交 ✓ —— 真实里 develop 总含 main ✓）
#     本地 main       = m1   （**故意过期** ✓ —— 真实踩过：那份 worktree 的 main 落后 784 个提交 ✓）
#     本地 line/windows = m2（`$2` 控制：一个落在 **develop 之前** ✓ ⇒ 该红；落在 m3 ⇒ 该绿）
#
# ⚠️ **红/绿只由"本地那条线落在哪"决定** ✗✓（自测前几版栽在"夹具自己决定形态"上 ✓：
#   我把 origin/main 放到 develop 之后 ⇒ `main ⊆ develop` 那一环必然红 ⇒ 想验"该绿"的用例
#   永远绿不了 ✓，而那是**真实里不会出现的形态** ✗）。
#   且 `m2` 是 `m3` 的祖先 ✓ —— 所以"上一个提交"这个造法是稳的 ✓。
mk() {
    # ⚠️⚠️ **必须把外来的 GIT_DIR / GIT_WORK_TREE 清掉** ✗✓（2026-09-29 实测，可复现）：
    #   这个夹具要 `git init` 一个**临时仓库** ✓，可一旦调用方的环境里带着
    #   `GIT_DIR` / `GIT_WORK_TREE`（我在用 `git -C` 绕开 git 抖动时就导出过 ✗），
    #   `git add f` 就会打到**真仓库**上去 ✗ ⇒ 报
    #   `fatal: pathspec 'f' did not match any files` ✗ ⇒ 整个自测假红 ✓。
    #   判据（都跑过）：带 `GIT_DIR=… GIT_WORK_TREE=…` 跑 ⇒ **5 次 pathspec、退出码 1** ✗；
    #   干净环境跑 ⇒ **0 次、退出码 0** ✓。
    unset GIT_DIR GIT_WORK_TREE GIT_INDEX_FILE GIT_OBJECT_DIRECTORY GIT_COMMON_DIR 2>/dev/null || true
    r="$TMP/$1"
    # ⚠️⚠️ **硬断言：夹具路径必须在 $TMP 里** ✗✓（2026-09-29 加，血的教训 ✓）：
    #   上面那次事故里，夹具的 `git init/add/commit/branch -f` **打到了真仓库**上 ⇒
    #   **把 line/macos-linux 顶成了一个只有 1 个文件的提交** ✗、
    #   把 `main` / `line/windows` 也 `update-ref` 挪走了 ✗（都用 reflog/远端救回来了 ✓）。
    #   所以这里不再"相信 $TMP 非空" ✗，而是**当场验路径形状** ✓：
    #   不在 $TMP 下就直接退出（宁可自测不跑，也绝不碰真仓库 ✓）。
    case "$r" in
        "$TMP"/*) ;;
        *) echo "❌ 自测夹具路径不在 \$TMP 里（'$r'）—— 拒绝运行，防误伤真仓库 ✗" >&2; exit 2 ;;
    esac
    if [ -z "$TMP" ] || [ ! -d "$TMP" ]; then
        echo "❌ \$TMP 没建起来 —— 拒绝运行 ✗" >&2; exit 2
    fi
    rm -rf "$r"
    git init -q --initial-branch=main "$r" >/dev/null 2>&1 || return 1
    cd "$r" || return 1
    git config user.email t@t; git config user.name t
    git config commit.gpgsign false
    echo 1 > f; git add f; git commit -qm "m1" >/dev/null 2>&1
    m1="$(git rev-parse HEAD)"
    echo 2 > f; git commit -qam "m2" >/dev/null 2>&1
    m2="$(git rev-parse HEAD)"
    echo 3 > f; git commit -qam "m3" >/dev/null 2>&1
    m3="$(git rev-parse HEAD)"

    git update-ref refs/remotes/origin/main "$m2"
    git update-ref refs/remotes/origin/develop "$m3"
    case "$2" in
        up)   git branch -f line/windows "$m3" >/dev/null 2>&1 ;;   # 含 develop ⇒ 该绿
        down) git branch -f line/windows "$m1" >/dev/null 2>&1 ;;   # 落后 develop ⇒ 该红
    esac
    git update-ref refs/remotes/origin/line/windows "$(git rev-parse refs/heads/line/windows)"
    # 本地 main 退回到 m1 ⇒ 形态上等价于"落后 origin/main 一大截"
    git update-ref refs/heads/main "$m1"
    cd - >/dev/null || return 1
}

run() {   # $1=仓库 $2=PLATFORM_BRANCH
    ( cd "$1" && PLATFORM_BRANCH="$2" bash "$GUARD" --repo="$1" ) >"$TMP/out.txt" 2>&1
    echo $?
}

# ---- a) origin/develop 领先本机线 ⇒ 必须红（且 develop 只在 origin 上 ✓）----
mk line/windows down
code="$(run "$TMP/line/windows" line/windows)"
if [ "$code" = 0 ]; then
    echo "  ✗ a) 本机线落后 develop ⇒ 该红，却绿了"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
elif grep -q "develop" "$TMP/out.txt" && grep -q "line/windows" "$TMP/out.txt"; then
    echo "  ✓ a) 本地没有 develop 分支时也会真跑（退到 origin/develop）并报出落后 ✓"
else
    echo "  ✗ a) 红了，但输出里没把两个分支名字说清（看不清比的是谁 ✗）"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
fi

# ---- b) 链条完整（origin/main ⊆ origin/develop ⊆ 本机线）⇒ 必须绿 ----
mk line/windows up
code="$(run "$TMP/line/windows" line/windows)"
if [ "$code" = 0 ]; then
    echo "  ✓ b) main ⊆ develop ⊆ 本机线 ⇒ 绿 ✓"
else
    echo "  ✗ b) 链条完整却红了"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
fi

# ---- c) 基准必须真的用 origin/main（不是本地 main）----
# ⚠️ 这条**不能**靠"制造一次假红"来验 ✗✓（第一版就这么写的 ✓，而它在验一个真实里
#   不会出现的形态 ✓：`develop` 一定含 `main` ✓）。改成**诚实的判据** ✓：
#     ① 夹具形态对：本地 main（m1）**够不到** origin/main（m3）✓
#     ② 输出里**必须出现"本地 main 落后 origin/main"那句** ✓ ——
#        只有"真的拿 origin/* 当基准"才会打它 ✓（拿本地 main 当基准时它恒假 ✗）。
mk line/windows up
if git -C "$TMP/line/windows" merge-base --is-ancestor refs/remotes/origin/main refs/heads/main 2>/dev/null; then
    echo "  ✗ c) 造场景失败：本地 main 居然已经包含 origin/main"
    fails=$((fails + 1))
else
    code="$(run "$TMP/line/windows" line/windows)"
    if [ "$code" = 0 ] && grep -q "本地 main 落后 origin/main" "$TMP/out.txt"; then
        echo "  ✓ c) 判据真的是按 origin/main 走的（本地 main 过期时它会明说）✓"
    else
        echo "  ✗ c) 没看到按 origin/main 判的证据（那句警告缺席）"
        sed 's/^/       /' "$TMP/out.txt"
        fails=$((fails + 1))
    fi
fi

# ---- d) 分支名写错 ⇒ 必须红（以前是"跳过" ✗）----
mk line/windows up
code="$(run "$TMP/line/windows" feat/nonexistent)"
if [ "$code" != 0 ]; then
    echo "  ✓ d) 本机线名字写错时【没跑】= 红 ✓（以前这里会打跳过并绿 ✗）"
else
    echo "  ✗ d) 分支名不存在却绿了 —— 正是永远绿的检查那个毛病"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
fi

# ---- e) 另一条线落后 ⇒ 只提示、不红 ----
mk line/windows up
git -C "$TMP/line/windows" update-ref refs/remotes/origin/line/macos-linux \
    "$(git -C "$TMP/line/windows" rev-parse refs/remotes/origin/main~1)"
code="$(run "$TMP/line/windows" line/windows)"
if [ "$code" = 0 ] && grep -q "line/macos-linux" "$TMP/out.txt"; then
    echo "  ✓ e) 另一条线落后只报 ℹ️ 提示、不把本机判红 ✓"
else
    echo "  ✗ e) 另一条线落后时它红了（或没提那条线）—— 恒红会把守卫变成噪音"
    sed 's/^/       /' "$TMP/out.txt"
    fails=$((fails + 1))
fi

if [ "$fails" != 0 ]; then
    echo "     ✗ check-branch-flow.sh 的判据自测没过（$fails 项）"
    exit 1
fi
echo "     ✓ 判据自测：5/5（按 origin/* 判、没有本地分支也跑、名字写错会红、另一条线不拦）"
exit 0
