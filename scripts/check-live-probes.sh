#!/usr/bin/env bash
# 真机探针"有没有静悄悄地没跑" ✓（2026-09-25 加）。
#
# ## 为什么要有它
#
# 我们有一批**真机探针**（`*LiveTest` ✓），它们默认**自己跳过** ✓ ——
# 要 `AIRCONTROL_LIVE_AGENT=1` / `AIRCONTROL_LIVE_DAEMON=1` 才真跑 ✓。
# 而它们**不会**在 JUnit 里报 skipped ✗ —— 只往 stdout 打一句 `[skip] …` ✓ →
# 于是 **"全量 546 条 0 跳过"看起来特别干净** ✓，其实那 11 条真机断言**根本没跑** ✗✓
#（实测数过：32 条里 11 条自跳过 ✓，含指针/键盘/统计/文件搜索/配对/codex ✓）。
#
# ## 这条守卫查什么
#
# ① 凡是引用了 `AIRCONTROL_LIVE_` 的**测试文件** ✓，里面**必须**有一句跳过说明 ✓
#    （`[skip]` 或 `[live-skip]` ✓）—— 这样"新加一个静悄悄跳过的真机探针"会被拦下 ✗✓；
# ② 把**当前有哪些真机探针**打出来 ✓ —— 让"它们这次跑了没"这件事**看得见** ✓✓
#    （光有数字不够 ✓：546/0/0 这个数字会让人误以为真机也验过了 ✓）。
set -uo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT" || exit 1

TEST_DIR="daemon/src/test/kotlin"
FAIL=0
LIST=""
COUNT=0

while IFS= read -r f; do
    [ -n "$f" ] || continue
    # 只算**真的有 @Test** 的文件 ✓（FakeAcpAgent 那种辅助文件不算 ✓）
    grep -q "@Test" "$f" || continue
    # ⚠️ 只看**代码行** ✓ —— 只在注释里"提到"这个开关的不算 ✗
    #（实测踩到：`AcpWiringE2ETest` 只在文档注释里引用了它 ✓，被误判成"会静悄悄跳过" ✗）
    grep -nE "AIRCONTROL_LIVE_" "$f" | grep -vE ':[[:space:]]*(\*|//|/\*)' > /dev/null || continue
    COUNT=$((COUNT + 1))
    LIST="$LIST
    · ${f#$TEST_DIR/}"
    # ⚠️ 引用了 LIVE 开关、却**没有任何跳过说明** ✗ → 那就是"会静悄悄跳过"的探针 ✓
    if ! grep -qE "\[skip\]|\[live-skip\]" "$f"; then
        echo "❌ ${f#$TEST_DIR/}：引用了 AIRCONTROL_LIVE_ 却没有跳过说明（会静悄悄跳过 ✗）"
        FAIL=1
    fi
done < <(grep -rl "AIRCONTROL_LIVE_" "$TEST_DIR" --include="*.kt" 2>/dev/null | sort)

if [ "$FAIL" != "0" ]; then
    echo "❌ 真机探针守卫不过：有探针会「静悄悄地不跑」✗ —— 给它加一句 \`println(\"[skip] …\")\` ✓"
    exit 1
fi

echo "✅ 真机探针都有跳过说明（不会静悄悄溜过去 ✓）—— 一共 $COUNT 个：$LIST"
echo "   ⚠️ 提醒：这些**默认都不跑** ✓（要 AIRCONTROL_LIVE_AGENT=1 / AIRCONTROL_LIVE_DAEMON=1 ✓）"
echo "   ⚠️ 所以「全量 0 跳过」**不等于**「真机验过了」✗ —— 要单独看这些跑没跑 ✓"
