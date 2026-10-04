#!/usr/bin/env bash
# ★ 判 `:daemon:test` 的红【是不是已知的那些】✗✓
#
# ## 为什么要有它 ✗✓（2026-10-05 立 ✓，被一次"判据太松"逼出来 ✓）
#
# 我手工判红时写的是：
#     grep -aq "reconnects automatically after the daemon process is killed" <日志> && 合
# ★ 它回答的是「红里【有】那条已知红吗」✗ —— 而该回答的是
#   「红的【只有】已知的那些吗」✓✓。
# 差别一个词 ✓，而实测正好有一次【2 条红】✓ ⇒ 它照样放行了 ✓。
#
# ⇒ 这个脚本判的就是那个"只有" ✓：
#     ① 从日志里抽出【所有】FAILED 用例名 ✓
#     ② 逐个到 `docs/known-test-reds.md` 里找 ✓
#     ③ ★【有一个找不到 ⇒ 红】✓（不是"找到一条就绿"✗）
#
# 用法：bash scripts/check-daemon-test-reds.sh <gradle 日志路径>
set -uo pipefail
LOG="${1:?用法: $0 <gradle 日志路径>}"
DOC="docs/known-test-reds.md"
[ -f "$LOG" ] || { echo "❌ 找不到日志：$LOG"; exit 2; }
[ -f "$DOC" ] || { echo "❌ 找不到 $DOC"; exit 2; }

# ① 所有失败用例（排除 Task/FAILURE 那些行 ✓）
FAILED=$(grep -aE 'FAILED$' "$LOG" | grep -vE '^> Task|^FAILURE|Execution failed|^BUILD FAILED' | sed 's/[[:space:]]*$//' | sort -u)
if [ -z "$FAILED" ]; then
    echo "✅ 没有失败的用例 ✓"
    exit 0
fi

N=$(echo "$FAILED" | wc -l | tr -d ' ')
echo "  本次失败 $N 条 ✓ —— 逐个到 $DOC 里对 ✓"

# ② 逐个找（★ 用类名 + 用例名的一小段 ✓，两边都可能被截断 ✓）
UNKNOWN=0
while IFS= read -r line; do
    [ -z "$line" ] && continue
    # `DaemonE2ETest > reconnects automatically ...() FAILED` ⇒ 取类名与用例名 ✓
    CLS=$(echo "$line" | sed -E 's/^([A-Za-z0-9_]+) >.*/\1/')
    NAME=$(echo "$line" | sed -E 's/^[A-Za-z0-9_]+ > (.*)\(\) FAILED$/\1/')
    # ★★ 必须【用例名】也对上 ✗✓（2026-10-05 收紧 ✓ ——
    #   上一版退化成"类名能对上就算已知"✗ ⇒ ★ 于是 `FileReadE2ETest > 目录会明确说是目录`
    #   被放行了 ✓（文档里只有【同一个类的另一条】用例 ✓）——
    #   ★ 这和我手工那次「把"包含"当"只有"」是【同一种错】✗✓。
    #   ⇒ 现在认两种：① 完整用例名 ✓ ② 类名与用例名【在同一行】✓）
    if { [ -n "$NAME" ] && grep -qF "$NAME" "$DOC"; } || grep -qF "$CLS > $NAME" "$DOC"; then
        echo "     ✅ 已知：$line"
    else
        echo "     ❌ ★ 不在 $DOC 里：$line  ← ★ 要么它是【新引入的】✗，要么该把它补进文档 ✓"
        UNKNOWN=$((UNKNOWN + 1))
    fi
done <<< "$FAILED"

echo ""
if [ "$UNKNOWN" = "0" ]; then
    echo "✅ 全部 $N 条都是已知的（见 $DOC ✓）"
    exit 0
fi
echo "❌ 有 $UNKNOWN 条不在 $DOC 里 ✗ —— ★【不许当作"已知红"放行】✓"
echo "   ⇒ 判据：★ 先单跑它（绿 ⇒ 可能是"全量才红"那一类 ⇒ 补进文档 ✓；红 ⇒ 真问题 ✓）"
exit 1
