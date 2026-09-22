#!/usr/bin/env bash
#
# 防漂移守卫：转录合并规则**两张用例表必须一致**。
#
# 为什么需要它：同一条规则在 daemon 与 app 里各有一份实现
#（`mergeTranscript` / `DeviceSession.mergeAcpEvent`），两份曾经悄悄漂移 ——
# 症状是"界面上的条数和原始条数对不上"，而那种疑问极难查。
# 现在两边各有一张用例表钉住语义，但**表本身也可能一边多一边少** ——
# 这个脚本比对两边的用例名，防止"只在一侧加了一条"。
#
# 两个实现分属两个 Gradle 构建（root 与 app/），没法共享代码，
# 所以只能比"表"而不是比"代码"。这也正是它值得存在的原因。
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

DAEMON="daemon/src/test/kotlin/dev/aircontrol/daemon/AcpMergeRuleTest.kt"
APP="app/shared/src/commonTest/kotlin/dev/aircontrol/app/client/AcpMergeTest.kt"

for f in "$DAEMON" "$APP"; do
    [ -f "$f" ] || { echo "❌ 找不到用例表：$f" >&2; exit 2; }
done

names() { grep -oE 'fun `[^`]+`' "$1" | sed 's/^fun `//; s/`$//' | sort; }

d="$(names "$DAEMON")"
a="$(names "$APP")"

if [ "$d" = "$a" ]; then
    echo "✅ 合并规则两张用例表一致（各 $(printf '%s\n' "$d" | wc -l | tr -d ' ') 条）"
    exit 0
fi

echo "❌ 两张用例表不一致 —— 合并规则会漂移。" >&2
echo "   daemon: $DAEMON" >&2
echo "   app   : $APP" >&2
echo >&2
echo "   只在 daemon 侧有：" >&2
comm -23 <(printf '%s\n' "$d") <(printf '%s\n' "$a") | sed 's/^/     /' >&2
echo "   只在 app 侧有：" >&2
comm -13 <(printf '%s\n' "$d") <(printf '%s\n' "$a") | sed 's/^/     /' >&2
echo >&2
echo "   两边应当覆盖同一组语义。补上缺的那侧。" >&2
exit 1
