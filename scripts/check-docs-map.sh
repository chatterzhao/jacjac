#!/usr/bin/env bash
#
# 防漂移守卫：**docs/ 下的每份文档都必须出现在 docs/README.md 的地图里**。
#
# 为什么需要它：这份地图曾经漏掉三份（kuikly-thread-discipline /
# structured-agents / verification-handbook），还有三份是"列表项混进表格"的坏格式。
# 地图一旦不准，它就不再是地图 —— 而"漏同步文档"正是最容易发生、又最难发现的疏漏。
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

MAP="docs/README.md"
[ -f "$MAP" ] || { echo "❌ 找不到文档地图：$MAP" >&2; exit 2; }

missing=()
while IFS= read -r f; do
    name="$(basename "$f")"
    [ "$name" = "README.md" ] && continue
    grep -q "$name" "$MAP" || missing+=("$name")
done < <(find docs -maxdepth 1 -name '*.md' | sort)

if [ "${#missing[@]}" -gt 0 ]; then
    echo "❌ 这些文档没进 docs/README.md 的地图：" >&2
    printf '     %s\n' "${missing[@]}" >&2
    echo >&2
    echo "   地图不准就不再是地图。补进地图，或在文件确实不再需要时删掉它。" >&2
    exit 1
fi

n=$(find docs -maxdepth 1 -name '*.md' ! -name 'README.md' | wc -l | tr -d ' ')
echo "✅ 文档地图完整（docs 下 $n 份都在地图里）"
