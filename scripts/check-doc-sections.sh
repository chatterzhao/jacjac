#!/usr/bin/env bash
# ★ 查一份 markdown 的【章节结构】：① 编号顺序 ✓ ② 与 git HEAD 相比【没少节】✓
#
# ## 为什么要有它 ✗✓（2026-10-05 立 ✓，被一次"自查看不见的坏"逼出来 ✓）
#
# 第 87 轮我加了「章节守恒」自查 ✓（因为自己吞掉过 §6 一整节 ✓）。
# 而第 130 轮发现：★ §10 的【小节顺序乱了】✗（10.1 10.2 10.3 10.4 10.6 10.9 10.10 10.8 10.7 10.5 ✓）
#   —— ★ 而那条自查【抓不到】✗✓，因为它只问 `^## ` 大节的【集合】✓。
#
# ★★ 教训：★【自查有它的视野 ✗，视野之外的坏它看不见】✓✓。
#   ⇒ 所以这条脚本把视野【明写出来】✓，两个层级 × 两个问题：
#        大节：集合 ✓（对比 HEAD ✓）／顺序 ✓（递增 ✓）
#        小节：集合 ✓（对比 HEAD ✓）／顺序 ✓（递增 ✓）
#
# 用法：bash scripts/check-doc-sections.sh <markdown 路径>
#   ★ 没有 git 可比（比如新文件）时，只有"顺序"那两条生效 ✓。
set -uo pipefail
DOC="${1:?用法: $0 <markdown 路径>}"
[ -f "$DOC" ] || { echo "❌ 找不到 $DOC"; exit 2; }

fail=0

# ── ★ 顺序：同级标题的编号必须递增 ✓（查 `## N.` 与 `### N.M` ✓）
check_order() {
    local pat="$1" label="$2"
    local nums
    nums=$(grep -oE "^${pat} [0-9]+(\.[0-9]+)?" "$DOC" 2>/dev/null | grep -oE "[0-9]+(\.[0-9]+)?" || true)
    [ -z "$nums" ] && { echo "     ⏭ ${label}：没有这种标题 ✓"; return 0; }
    if [ "$nums" = "$(echo "$nums" | sort -t. -k1,1n -k2,2n)" ]; then
        echo "     ✅ $label 顺序递增 ✓（$(echo "$nums" | tr '\n' ' '))"
    else
        echo "     ❌ $label ★ 顺序乱了 ✗：$(echo "$nums" | tr '\n' ' ')"
        fail=$((fail + 1))
    fi
}

# ── ★ 集合：与 HEAD 相比不能少标题 ✓
check_conserved() {
    local pat="$1" label="$2"
    if ! git rev-parse --verify -q HEAD >/dev/null 2>&1; then
        echo "     ⏭ ${label}：没有 HEAD 可比 ✓"
        return 0
    fi
    local old new
    old=$(git show HEAD:"$DOC" 2>/dev/null | grep -oE "^${pat} " | wc -l | tr -d ' ')
    new=$(grep -oE "^${pat} " "$DOC" | wc -l | tr -d ' ')
    [ "$old" = "0" ] && { echo "     ⏭ ${label}：HEAD 里没有可比 ✓"; return 0; }
    if [ "$new" -ge "$old" ]; then
        echo "     ✅ $label 没少 ✓（HEAD $old ⇒ 现在 $new ✓）"
    else
        echo "     ❌ $label ★ 少了 ✗（HEAD $old ⇒ 现在 $new ✓）"
        fail=$((fail + 1))
    fi
}

echo "  ── $DOC ✓"
check_conserved '##' "大节集合"
check_order '##' "大节"
check_conserved '###' "小节集合"
check_order '###' "小节"

echo ""
if [ "$fail" = "0" ]; then
    echo "✅ 章节结构没问题 ✓"
    exit 0
fi
echo "❌ 有 $fail 项不过 ✗"
exit 1
