#!/usr/bin/env bash
#
# 守卫：**发布这条路必须真的走得通** ✓。
#
# ## 为什么要有它（2026-09-24 的两次实测）
#
# 这轮发 0.1.68 时连着踩了两个坑，**两个都是"看着成功、其实没做"** ✗ —— 最坏的那一类 ✓：
#
# ① `release.sh` 里有一句**顶格的 `exit 0`**（第 0 列 ✓，缩进跑掉了 ✓），它卡在"跑完发布闸"之后 ✗。
#    而这一段**预演和真发布都会走到** ✓ → 于是**每次真发布都在闸后直接退出** ✓、
#    还打印"✅ 预演完整通过" ✓ → **退出码 0、看着成功、什么都没推** ✗✗。
#    实测：前台 `release.sh 0.1.68`（不带 `--dry-run`）退出码 0 ✓，
#    而 `gh release view v0.1.68` 说 release not found ✗、`latest.json` 还停在上一版 ✗。
#
# ② tmux 明明**本地就有素材**（`vendor/tmux/<tag>/`，随代码走 ✓），可 `bundle_tmux` 第一句
#    就去打 GitHub API 问 tag ✓ —— 那个 API 走系统代理是 403 ✗ → **还没看本地就返回了** ✗
#    → 三个包少 tmux ✓ → 发布闸把整版拦下 ✓（拦得对 ✓，但根因是顺序反了 ✓）。
#
# ## 这些规则是什么性质（说清楚 ✓）
#
# 它们是**绊线（tripwire）**✓，不是证明 ✗：抓的是这两个 bug 的**签名** ✓。
# 真正的判据永远是**对端**——发布成没成，去看 `gh release view` 与 `latest.json` ✓
#（这轮就是靠这个才发现"退出码 0"是假的 ✓）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

REL="scripts/release.sh"
PACK="scripts/pack-daemon.sh"
fail=0
ok()   { echo "  ✅ $1"; }
bad()  { echo "  ❌ $1" >&2; fail=1; }

[ -f "$REL" ]  || { echo "找不到 $REL" >&2; exit 1; }
[ -f "$PACK" ] || { echo "找不到 $PACK" >&2; exit 1; }

# ── ① 发布调用存在，而且只有一处 ✓ ─────────────────────────────────────────
#
# ⚠️⚠️ **2026-09-26 改** ✓✓：原来这里只认**带 `exec` 的那一种写法** ✗
#（`grep -n 'exec "$REPO_ROOT/scripts/publish-public.sh"'` ✓）——
# 而 `exec` 会把当前 shell **替换掉** ✓，于是"发布之后再清理构建产物"这种收尾
# **永远不会跑** ✗✓（实测就是被这个坑到的 ✓：`release.sh` 末尾那几行 `gradlew clean`
# 从来没执行过 ✓）。改成不带 `exec` 之后 ✓，这个守卫立刻报
# 「发布调用应当**恰好一处**，实际 0 处」✗ —— **守卫把"更正确的写法"判成了错的** ✗✓。
#
# 现在两条写法都收 ✓，但**得各自守各自的规矩** ✓：
#   * 不带 `exec` ✓ → 后面**可以**有收尾代码 ✓（这正是我们的用法 ✓）；
#   * 带 `exec` ✗ → 后面**只许**有注释/空行 ✓，有一行真代码就是 bug ✗（它跑不到 ✓）。
publish_all="$(grep -n '"\$REPO_ROOT/scripts/publish-public.sh"' "$REL" | cut -d: -f1)"
publish_lines="$(printf '%s\n' "$publish_all" | grep -c . || true)"
# 只统计**顶格调用**（前面的缩进说明它在 if/函数里 ✓，那属于别的语义 ✓）
publish_top="$(grep -n '^\(exec \)\?"\$REPO_ROOT/scripts/publish-public.sh"' "$REL" | cut -d: -f1)"
n="$(printf '%s\n' "$publish_top" | grep -c . || true)"
if [ "$n" = "1" ]; then
    ok "发布调用只有一处（第 ${publish_top} 行）"
    publish_lines="$publish_top"
else
    bad "顶格的发布调用应当**恰好一处**，实际 ${n} 处：${publish_top:-（没有）}"
    echo "     —— 没有它，脚本跑到最后也不会发布；多于一处则可能发两次。" >&2
    echo "     （全部匹配行：${publish_all:-（一处都没有）}）" >&2
    # 后面两条规则都依赖它，先退出（否则行号比较没有意义）
    exit 1
fi

# ①b 用了 `exec` 就**不许**再跟真代码 ✓（那几行永远跑不到 ✗）──────────────────
if grep -q '^exec "\$REPO_ROOT/scripts/publish-public.sh"' "$REL"; then
    after="$(awk -v pub="$publish_lines" 'NR > pub' "$REL" \
        | grep -vE '^[[:space:]]*(#|$)' | head -3)"
    if [ -z "$after" ]; then
        ok "用了 exec（后面没有跑不到的代码）"
    else
        bad "发布调用用了 exec，但后面还有代码 —— 那几行**永远不会执行** ✗"
        printf '     跑不到的：%s\n' "$after" >&2
        echo "     —— exec 会用新进程**替换**当前 shell ✓。要留收尾代码就别用 exec ✓。" >&2
    fi
fi

# ── ② 发布调用之前**不许**有顶格的 exit ✗✓（bug ① 的签名）────────────────────
stray="$(grep -n '^exit' "$REL" | cut -d: -f1 | awk -v pub="$publish_lines" '$1 < pub')"
if [ -z "$stray" ]; then
    ok "发布调用之前没有顶格的 exit"
else
    bad "发布调用（第 ${publish_lines} 行）**之前**有顶格 exit：第 $(printf '%s' "$stray" | tr '\n' ' ') 行"
    echo "     —— 顶格（第 0 列）意味着它在流程里是**无条件**的：一经触发，后面再也走不到 ✓。" >&2
    echo "     2026-09-24 的 bug 就是这么来的：exit 0 卡在发布闸之后 → 每次"成功"其实什么都没推 ✗。" >&2
fi

# ── ③ 发布之前必须有一处 --dry-run 的截断 ✓（预演要真能挡住 ✓）──────────────
if grep -n 'DRY_RUN' "$REL" | cut -d: -f1 | awk -v pub="$publish_lines" '$1 < pub' | grep -q .; then
    ok "发布调用之前有 --dry-run 的截断"
else
    bad "发布调用之前找不到任何 DRY_RUN 判定 —— 预演会一路走到真发布"
fi

# ── ④ tmux 必须先看本地、再问网络 ✗✓（bug ② 的签名）─────────────────────────
local_line="$(grep -n 'local_tmux_tag "\$os_seg"' "$PACK" | head -1 | cut -d: -f1)"
# ⚠️ 只认**调用**，别把函数**定义**那一行算进来 ✗✓（第一版就是这么误报的：它抓到了
# `resolve_tmux_tag() {` 那一行 ✓，于是"先问网络"这个结论是假的 ✓）。
net_line="$(grep -n '\$(resolve_tmux_tag)' "$PACK" | head -1 | cut -d: -f1)"
if [ -z "$local_line" ]; then
    bad "$PACK 里没找到"先看本地"那一步（local_tmux_tag）—— 断网/代理坏时又会白丢 tmux"
elif [ -z "$net_line" ]; then
    ok "tmux 只走本地素材（压根不问网络）"
elif [ "$local_line" -lt "$net_line" ]; then
    ok "tmux 先看本地素材（第 ${local_line} 行）再问网络（第 ${net_line} 行）"
else
    bad "tmux 先问网络（第 ${net_line} 行）再看本地（第 ${local_line} 行）—— 顺序反了"
    echo "     —— 2026-09-24 实测：本地四份素材都在，却因为问不到 tag 而"没拿到 tmux" ✗✓。" >&2
fi

if [ "$fail" != 0 ]; then
    echo "" >&2
    echo "发布路径守卫不过 —— 先别发版。" >&2
    exit 1
fi
echo "  （提醒：这里只查"路通不通"✓；发布成没成，永远以对端为准 ✓ gh release view / latest.json）"
