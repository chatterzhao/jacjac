#!/usr/bin/env bash
# 分支链条守卫：`main ⊆ develop ⊆ 每条平台线` ✓（见 CONTRIBUTING.md §3.1 ✓）。
#
# 为什么值得单独一条守卫 ✓：
#   出急事时容易直接在 `main` 上改、推走 ✓ —— 而**那几个提交不在 `develop` 和平台线上** ✗，
#   接着在平台线干活就会**把它悄悄丢掉** ✗（等下次合回时才发现 ✓，或者更糟：没发现 ✓）。
#   发版与急修都要求"**同时合回两边**" ✓ —— 这条守卫就是那句话的机器版 ✓。
#
# 判据用 `merge-base --is-ancestor` ✓ —— 它问的正是"上游的每个提交是不是都在下游的历史里" ✓，
# 而不是比较文件内容 ✗（内容相同但历史分叉，照样是"没合" ✗）。
#
# ⚠️⚠️ **2026-09-27 修掉两处「假绿」** ✓✓（Windows 那台上实测出来的 ✓；改链条模型时一并移植过来 ✓）：
#
#   ① **别的分支名，在你这台的 worktree 里可能压根不存在** ✗：
#      `refs/heads/...` 是**按 worktree 分的** ✗（每个 worktree 各一套 ✓），
#      只有 `refs/remotes/...` 是共享的 ✓。⇒ 原来那句"没有 X 分支 ⇒ 跳过 ✓"
#      在 **Windows 上对 `line/macos-linux` 与 `develop` 恒成立** ✗✗ ——
#      于是守卫**一次都没真跑过** ✓（实测：改前两个 worktree 都打"跳过"并 exit 0 ✓）。
#      ⇒ 现在：**本地分支优先，没有就退到 `refs/remotes/origin/<同名>`** ✓；
#        两个都没有才算"这条分支还不存在" ✓（那才是真不适用 ✓）。
#   ② **基准拿的是「本地 main / 本地 develop」** ✗：Windows 那份 worktree 的 `main`
#      落后 `origin/main` **784 个提交** ✓（实测 ✓），于是 `is-ancestor(main, …)` 白送真 ✗。
#      **基准过期，判据就是装饰** ✗。⇒ 一律优先 **`origin/<那条上游>`** ✓（顺手 fetch 刷新 ✓，
#        拉不动就用现有那份并明确标一句 ✓）。
#
#   ⚠️ 并且**把实际比的是哪两个 ref 打出来** ✓ —— 不然下次又是"看着绿、其实没跑" ✗。
#
# ⚠️ **2026-09-27 第二处修正：本机那条线硬判、另一条线只提示** ✓。
#   原来（单线模型时）默认恒查 `line/macos-linux` ✓ ⇒ **Windows 上恒红** ✗，
#   而**我这台该看的那条其实是绿的** ✓。**一条恒红的检查和一条恒绿的一样坏** ✗：
#   都会被当成"噪音"划过去 ✓。⇒ 判据分两层：
#     · **本机那条线**（`line/windows` / `line/macos-linux`，按 `OSTYPE` 认，可被
#       `PLATFORM_BRANCH` 覆盖）落后上游 ⇒ **红** ✓（这条我改得了 ✓）；
#     · **另一条线**落后上游 ⇒ **只报一行 ℹ️** ✓（它得由那台机自己 merge ✓，
#       在这儿红它既改不了、也拦不住我这边的 push ✗）。

set -uo pipefail

# 只认 `--repo=<路径>` 这种**显式**写法 ✓：它给自测当挂载点用 ✓（指一个假仓库去验这套判据本身 ✓），
# 而**不**把位置参数当仓库根 ✗ —— 那样 `check-all.sh` 万一传进来 `--changed` 之类，
# 就会被误当成路径，检查随即静悄悄地绿 ✗。
ROOT=""
REPO_GIVEN=0
for a in "$@"; do
    case "$a" in
        --repo=*) ROOT="${a#--repo=}"; REPO_GIVEN=1 ;;
    esac
done
[ -n "$ROOT" ] || ROOT="$(git rev-parse --show-toplevel 2>/dev/null)"
[ -n "$ROOT" ] || exit 0
cd "$ROOT" || exit 0

DEV="${PLATFORM_BRANCH:-}"

# ⚠️ **CI 上「当前检出的那条分支」** ✗✓（2026-11-28 加 ✓）：
#   `actions/checkout` 对 push 一般会建本地分支 ✓；PR 上是分离 HEAD ✓。
#   ⇒ 先试 `symbolic-ref` ✓，拿不到再退回 `GITHUB_REF_NAME` ✓（PR 的形如 `123/merge`，
#     它不会匹配 `line/*` ✓，于是按"集成分支"处理 ✓）。
CURRENT_BRANCH="$(git symbolic-ref --short HEAD 2>/dev/null || true)"
[ -n "$CURRENT_BRANCH" ] || CURRENT_BRANCH="${GITHUB_REF_NAME:-}"

# 取某个分支"最好的那一份" ref ✓。
#
# ⚠️⚠️ **集成分支（main / develop）要优先 `origin/`** ✗✓（2026-10-02 加 ✓，真机逮到 ✓）：
#   本文件开头那条原则写得很清楚 ——「**基准过期，判据就是装饰** ⇒ 一律优先 `origin/<上游>`」✓，
#   理由也写了：「**多人多机下这才是共享事实**」✓。
#   而对 `main` / `develop` 这两个**集成分支**来说，这句话**对"下游那头"同样成立** ✗✓：
#   实测撞到过 —— `origin/main == origin/develop == d96f58a9` ✓（远端早就一致 ✓），
#   而**本地** `develop` 停在 `4d4a1cbd` ✗ ⇒ 守卫报「**develop 落后 main 9 个提交**」✗✓ ——
#   一条**纯属本地引用陈旧**的红 ✓，跟要推的那条平台线毫无关系 ✗，却把 push 挡死 ✗。
#   ⇒ 集成分支一律比**远端**那份 ✓（它们本来就该跟远端一致 ✓）。
#   ⚠️ **平台线不在此列** ✗：`feat/*` 的本地分支才是判据 ✓（它可能**领先远端**、有没推的提交 ✓）。
ref_of() {
    case "$1" in
        main | develop)
            if git rev-parse --verify --quiet "refs/remotes/origin/$1" >/dev/null; then
                printf 'origin/%s' "$1"
                return 0
            fi
            ;;
    esac
    for c in "refs/heads/$1" "refs/remotes/origin/$1"; do
        if git rev-parse --verify --quiet "$c" >/dev/null; then printf '%s' "$c"; return 0; fi
    done
    return 1
}

# 上游基准：**优先 `origin/<名字>`** ✓（多人多机下这才是共享事实 ✓，见上面②）；
# origin 上没有就退回光名字 ✓（临时/本地仓库 ✓）。顺手 fetch 刷一下 ✓，拉不动只标一句 ✓。
base_of() {
    # ⚠️⚠️ **基准可以被"钉住"** ✗✓（2026-10-02 加 ✓；设它的是 `install-git-hooks.sh` 里的 pre-push ✓）。
    #
    #   `AC_FLOW_PIN_<上游>`（如 `AC_FLOW_PIN_develop` ✓）一旦设了，就用它 ✓、**不再 fetch** ✗。
    #
    #   为什么需要 ✗：钩子跑的是**全量闸**（约 10 分钟 ✗），而上游**几分钟就推一次** ✓
    #   ⇒ 闸跑到判这一条时，`origin/develop` 又前进了 ✗ ⇒ 平台线**必然"落后"** ✓
    #   ⇒ **永远推不出去** ✗✓（实测连续 4 次 ✓，见 roadmap #1141 ✓）。
    #   钉住之后，判据变成「**你有没有把"闸开始时"的 develop 合进来**」✓ ——
    #   那正是这条守卫的**本意** ✓；而"跑闸期间上游又动了"不再误伤 ✓✓
    #   （**下次照样会要求你合** ✓，不会因此漏掉 ✗）。
    _pin="AC_FLOW_PIN_$1"
    # ⚠️ **钉子只对"真实仓库"生效** ✗✓（2026-10-02 补 ✓，是被自测当场抓住的 ✓）：
    #   自测（`check-all.sh` 那一步 ✓）会拿一个**假仓库**（`--repo=<临时目录>` ✓）
    #   **故意造出"该红"的局面** ✓，来验这套判据本身还会不会红 ✓。
    #   钉子一进去就把它染绿 ✗ ⇒ 自测当场红 ✓（实测 ✓）⇒ 那种场合必须**忽略钉子** ✓。
    if [ "$REPO_GIVEN" = 0 ] && [ -n "${!_pin:-}" ] && git rev-parse --verify --quiet "${!_pin}" >/dev/null 2>&1; then
        printf '%s' "${!_pin}"
        return 0
    fi
    if git rev-parse --verify --quiet "refs/remotes/origin/$1" >/dev/null; then
        # ⚠️⚠️ **这句警告必须走 stderr** ✗✓（2026-09-27 自测当场抓到 ✓）：
        #   它原来是个裸 `echo` ✓ ⇒ 打到 **stdout** ✓ ⇒ 而本函数的返回值是
        #   `$(base_of main)` **命令替换**出来的 ✓ ⇒ 警告被**一起吃进 `BASE_MAIN`** ✗✓
        #   （值变成 `⚠️ 拉 origin/main 失败……\norigin/main` ✓）⇒
        #   后面 `git rev-parse --verify "$BASE_MAIN"` 当然失败 ✓ ⇒ 整个守卫打
        #   「（连 main 都没有 ⇒ 这条不适用，跳过 ✓）」并**绿着退出** ✗✓。
        #   ⇒ **在命令替换里，任何诊断输出都必须去 stderr** ✓。
        err="$(git fetch --quiet origin "$1" 2>&1)" || \
            echo "  ⚠️ 拉 origin/$1 失败（用现有那份比 ✓，可能不是最新 ✓）：$(printf '%s' "$err" | head -1)" >&2
        printf 'origin/%s' "$1"
    else
        printf '%s' "$1"
    fi
}

# ⚠️ **两个基准各归各** ✗✓（第一版把它们混成一个变量的两条分支 ⇒ 上游被解析错 ✓，
#    自测的 c 用例当场抓到 ✓，见 `check_pair` 上面那段注释 ✓）。
BASE_MAIN="$(base_of main)"
BASE_DEV="$(base_of develop)"

FAIL=0

# $1=上游（名字，用来找 ref） $2=下游（名字） $3=hard|soft
#
# ⚠️⚠️ **`ref_of` 是按名字解析的，别把"上游基准"和"下游名字"搞混** ✗✓
#   （2026-09-27 自测当场抓到 ✓）：第一版我写了 `UP_MAIN=…` / `UP_DEV="$UP_MAIN"` 两个变量 ✓，
#   结果 `check_pair main develop` 里**上游 `.` 去解析的是 `main`** ✓ ——
#   而 `main` 本地就在、于是它**比的是本地 main ⊆ develop** ✗✓，
#   **`origin/main` 那条基准根本没被用上** ✗（c 用例因此假绿 ✓）。
#   ⇒ 现在只有"下游"走 `ref_of`（本地优先、退远端 ✓），
#     "上游基线"由 `base_ref` 显式给 ✓ —— 两个概念不共用一个函数 ✓。
check_pair() {
    up="$1"; down="$2"; mode="${3:-hard}"
    up_ref="$4"
    [ -n "$up_ref" ] || up_ref="$(ref_of "$up")"
    { [ -n "$up_ref" ] && git rev-parse --verify --quiet "$up_ref" >/dev/null; } || {
        echo "  （连 ${up} 都没有 ⇒ 这条不适用，跳过 ✓）"
        return 0
    }
    down_ref="$(ref_of "$down")" || {
        if [ "$mode" = soft ]; then
            echo "  （origin 上也没有 ${down} 这号分支 ⇒ 这条不适用，跳过 ✓）"
            return 0
        fi
        echo "  ✗ **本地和 origin 上都没有 ${down}** ⇒ 这套检查【没跑】，不是"不适用" ✗"
        echo "     名字写错、或这条线还没建，都会落在这里 ✓ ——"
        echo "     用 PLATFORM_BRANCH=<你这台在开发的那条线> 跑 ✓，别让守卫静悄悄地绿 ✗。"
        FAIL=1
        return 1
    }
    if git merge-base --is-ancestor "$up_ref" "$down_ref"; then
        echo "  ${up} ⊆ ${down} ✓（${up_ref} → ${down_ref}；${down} 另领先 $(git rev-list --count "$up_ref".."$down_ref") 个提交 ✓）"
        return 0
    fi
    if [ "$mode" = soft ]; then
        echo "  ℹ️ 另一条线 ${down} 落后 ${up} $(git rev-list --count "$down_ref".."$up_ref") 个提交 ✓（得由那台机 merge 它 ✓，不拦这台）"
        return 0
    fi
    echo "  ✗ ${down} 落后 ${up} $(git rev-list --count "$down_ref".."$up_ref") 个提交 —— ${up} 上有的，${down} 没有。"
    echo "     那几个（最新的在前）："
    git log --oneline "$down_ref".."$up_ref" | head -5 | sed 's/^/       /'
    echo "     比的是 ${up_ref} ⊆ ${down_ref} ✓"
    echo "     合一下就行：git merge ${up}"
    echo "$DOC_HINT"
    FAIL=1
    return 1
}

# ── 平台线命名（`line/<平台>` ✓）
#
# ⚠️ **2026-10-02 改过名**：`feat/<平台>` → `line/<平台>` ✓ —— 因为 `feat/*`
#    在 gitflow 里是「**用完即删**」✓，而平台线是**长期存在**的 ✓ ⇒ 一词两义 ✓。
# ```
#   兼容窗口（两台不同时在线 ⇒ 必须有一段都认的时期 ✓）：已【关闭】✓
#     ① Mac 侧建新名 ＋ 守卫双名兼容 ＋ 文档改名     ✓
#     ② Windows 侧（ssh winos-c，D:\codeircmd-win）改名 ＋ 重设上游  ✓
#     ③ 删旧名（远端 ＋ 本机）＋ 守卫去掉兼容       ← 就是这一步 ✓
# ```
# ⚠️ **下次再改名，照这三步来** ✗✓ —— 一步跳到 ③ 会让另一台当场推不上去 ✓。
#
# 平台线从 `feat/` 前缀改到 `line/`（`line/windows` → `line/windows` ✓）——
# 而**那台 Windows 不是总在线** ✓，**不可能两台同时改完** ✓
# ⇒ 必须有一段【兼容窗口】：**新旧名字都算数** ✓✓。
#
# ```
#   改了名的机器   → 用 line/<平台>
#   还没改的机器   → 用 feat/<平台>（照旧能跑 ✓，不受影响 ✓）
# ```
# ⚠️ **判据是"哪条【本地】存在"** ✓，不是"哪条符合新命名" ✗ ——
#   这样**每台机器各按自己的进度迁** ✓，谁都不挡谁 ✓。
# ⇒ 收尾（两台都迁完）时把 `feat/` 那半边删掉 ✓，只留 `line/` ✓。
pick_line() {   # $1 = 平台（windows / macos-linux）
    for c in "line/$1"; do
        git rev-parse --verify --quiet "refs/heads/$c" >/dev/null && { echo "$c"; return; }
    done
    echo "line/$1"     # 一个都没有 ⇒ 报新名（提示里指向该建的那个 ✓）
}
case "${OSTYPE:-}" in
    msys*|cygwin*|win32) PLAT=windows ;;
    *)                   PLAT=macos-linux ;;
esac
OTHER_PLAT=$([ "$PLAT" = windows ] && echo macos-linux || echo windows)
MINE="$DEV"
# 在 CI 里，**当前检出的就是平台线** ⇒ 硬判那条 ✓（平台线推上来时就该验它 ✓）。
# 不在 CI / 本地时保持原行为（按本机 OSTYPE 挑那条线 ✓）。
if [ -z "$MINE" ] && [ -n "$CURRENT_BRANCH" ]; then
    case "$CURRENT_BRANCH" in
        line/*) MINE="$CURRENT_BRANCH" ;;
    esac
fi
if [ -z "$MINE" ]; then MINE="$(pick_line "$PLAT")"; fi
case "$MINE" in
    *windows*)     OTHER="$(pick_line macos-linux)" ;;
    *macos-linux*) OTHER="$(pick_line windows)" ;;
    *)             OTHER="$(pick_line "$OTHER_PLAT")" ;;
esac

# ⚠️⚠️ **失败时【必须】告诉人"看哪份文档"** ✗✓（2026-10-02 加 ✓✓）
#
# 用户那天的话：「**门禁还会阻塞不符合的操作，并提示看哪个文档了解应该怎么做才符合**」✓✓
#
# 为什么这条要单独说 ✓：守卫只喊「你错了」而不说「该怎么做、去哪看」✗ ⇒
# 人会**学会绕它**（`--no-verify` ✓）而不是**学会照它做** ✓ —— 那就白设了 ✓。
# ⇒ 本脚本每一条 ✗ 后面都跟着：
#      · **怎么修**（一条能直接粘的命令 ✓）
#      · **看哪份文档**（`CONTRIBUTING.md §3.1` ✓ —— 那是这套规矩的唯一权威 ✓）
DOC_HINT="     📖 规矩与做法：CONTRIBUTING.md §3.1（分支/提交/合并/push/打包）✓ 或 AGENTS.md §1（速查 ✓）"

# ── CI 上的集成分支：**不替平台线背锅** ✗✓（2026-11-28 加 ✓）
#
# 本机跑时，「我这条线落后 develop」是要在推之前合掉的 ✓（pre-push 会拦 ✓）。
# 而在 **develop 的 CI** 上，平台线落后 develop 是**正常的中间状态** ✓ ——
# 只有平台线那台机器能合它 ✓（见 CONTRIBUTING §3.1 ④ ✓）。
# 把这种状态判红 ⇒ **每次合完 develop，在两条线跟上之前 CI 都是红的** ✗
# ⇒ 训练人忽略红灯 ✓ —— 那比没有 CI 更坏 ✗。
#
# ⇒ CI 上只硬判**当前检出的那条** ✓：
#   · 推的是 `line/*` ⇒ 就是它 ✓（`MINE` 已在上面按 `CURRENT_BRANCH` 认出来 ✓）；
#   · 推的是 `develop` / `main` / PR ⇒ 两条线都只提示 ✓。
# ⚠️ 自测（`--repo=`）和本地跑**不受影响** ✗（`REPO_GIVEN=1` / 没有 `GITHUB_ACTIONS` ✓）。
CI_INTEGRATION=0
if [ "${GITHUB_ACTIONS:-}" = "true" ] && [ "$REPO_GIVEN" = 0 ] && [ -z "$DEV" ]; then
    case "$CURRENT_BRANCH" in
        line/*) ;;
        *) CI_INTEGRATION=1 ;;
    esac
fi

# 链条：main ⊆ develop ⊆ 本机那条线（硬 ✓）；另一条线只提示（soft ✓）—— 理由见文件头第二条 ✓。
if [ "$CI_INTEGRATION" = 1 ]; then
    check_pair main develop hard "$BASE_MAIN"
    check_pair develop "$(pick_line macos-linux)" soft "$BASE_DEV"
    check_pair develop "$(pick_line windows)" soft "$BASE_DEV"
else
    check_pair main develop hard "$BASE_MAIN"
    check_pair develop "$MINE" hard "$BASE_DEV"
    check_pair develop "$OTHER" soft "$BASE_DEV"
fi

# 顺手把"本地 main / develop 有多旧"说出来 ✓ —— 它就是上面②那个坑的现场证据 ✓（但**不算失败** ✗）。
for b in main develop; do
    if git rev-parse --verify --quiet "refs/heads/$b" >/dev/null \
       && ! git merge-base --is-ancestor "origin/$b" "$b" 2>/dev/null; then
        echo "     ⚠️ 本地 $b 落后 origin/$b $(git rev-list --count "$b".."origin/$b") 个提交 —— 本次比的是 origin/$b ✓（别拿本地那份当基准 ✗）"
    fi
done

# ── ★ 分支卫生：**该删的删了吗** ✗✓（2026-10-02 加 ✓✓）
#
# ## 为什么要有这一段 ✗（**我自己刚犯过** ✓✓）
#
# `CONTRIBUTING.md:192` 白纸黑字写着 `release/<x.y>`「**发完就删**」✓，
# 第 197 行又说了一遍：「…在 main 上打 tag → **发完删掉**」✓，
# 第 257 行甚至**点名**：「最后删掉 release/0.2」✓。
#
# **而 2026-10-02 我发完 0.2.6 就没删** ✗✓ —— `release/0.2.6` 和 `release/0.2`
# 两条都还挂着 ✓，**是用户问「做对了没有」才被翻出来的** ✓✓。
# ⇒ 本仓规矩「**每条规矩都要有守卫**」✓ ⇒ 「发完就删」也得有守卫 ✓。
#
# ## 判据（**只在"确实发完了"时才要求删** ✓，别误伤正在发的 ✓）
#
# ```
#   release/<x.y>  完全并入 main（一个提交都不缺 ✓）
#                  【且】main 上有对应的 tag（v<x.y> ✓）
#                  ⇒ 这一版【确实发完了】⇒ 该删 ✗ 不删就报
#   反之（没并入 / 没 tag）⇒ 还在发 ⇒ 不动它 ✓
# ```
# ⚠️ 用**本地 + 远端**一起看 ✓ —— 光看本地会把"远端已删、本地残留"漏掉 ✓。
#
# ## hotfix：**必须同时合回 main 和 develop** ✓
#
# `CONTRIBUTING.md:198`：「修完**同时**合回 `main` 和 `develop` → 在 `main` 打补丁 tag。
# **少合一边，守卫会红**」✓ —— 而**那时候并没有这条守卫** ✗✓（文档许了个空愿 ✓）。
# 判据：`hotfix/*` 若已并入 main（说明它发过了 ✓），就必须**也已并入 develop** ✓。
echo "  ── 分支卫生（该删的删了吗 ✓）"
HYG=0
for b in $(git for-each-ref --format='%(refname:short)' refs/heads 2>/dev/null \
           | grep -E '^release/' || true); do
    git merge-base --is-ancestor "$b" main 2>/dev/null || continue      # 还没并入 main ⇒ 还在发 ✓
    v="${b#release/}"
    git rev-parse -q --verify "refs/tags/v${v}" >/dev/null 2>&1 || continue  # 没 tag ⇒ 没发完 ✓
    echo "     ✗ ${b}：**已经发完了**（完全并入 main ✓ 且 main 上有 v${v} ✓）—— 但分支还在 ✗"
    echo "       删掉它：git branch -d ${b}  ＋  git push origin --delete ${b}  ＋  git push gitee-mac --delete ${b}"
    echo "$DOC_HINT"
    HYG=$((HYG + 1)); FAIL=1
done
for b in $(git for-each-ref --format='%(refname:short)' refs/heads 2>/dev/null \
           | grep -E '^hotfix/' || true); do
    git merge-base --is-ancestor "$b" main 2>/dev/null || continue      # 没发过 ⇒ 还在修 ✓
    git merge-base --is-ancestor "$b" develop 2>/dev/null && continue   # 两边都合了 ✓
    echo "     ✗ ${b}：**发过了（已并入 main）却没合回 develop** ✗ —— 少合一边 ✓"
    echo "       合上：git checkout develop && git merge ${b}"
    echo "$DOC_HINT"
    HYG=$((HYG + 1)); FAIL=1
done
if [ "$HYG" = 0 ]; then
    echo "     ✓ 没有"发完了却没删"的 release/*，也没有"只合了一边"的 hotfix/*"
fi

[ "$FAIL" = 0 ] && echo "  ✓ 分支链条完整（main ⊆ develop ⊆ ${MINE}）＋ 分支卫生干净"
exit "$FAIL"
