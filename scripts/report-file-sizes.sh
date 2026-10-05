#!/usr/bin/env bash
# 报告超过行数上限的 .kt 文件。
#
# ★ 为什么要有这个脚本：目标（和这个仓库的品味）都写着「一般超过 500 行就是不好的设计」，
#   而"现在有几个超了"这句话会**随每次重构变**。写成脚本，它每次都给今天的答案；
#   写在文档里，它只会给写下那天的答案。
#
# 用法：
#   bash scripts/report-file-sizes.sh          # 默认上限 500
#   bash scripts/report-file-sizes.sh 300      # 自定义上限
#
# ⚠️ 它**只报告，不判定**（退出码恒为 0）—— 因为超限是一个要看的数字，
#   不是一个能让 CI 变红的闸。（要当闸用的话，先决定"哪些文件豁免"。）
set -u
LIMIT="${1:-500}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

TOTAL=0
OVER=0
echo "── .kt 文件行数报告（上限 ${LIMIT}）"
while IFS= read -r f; do
    n=$(wc -l < "$f" | tr -d ' ')
    TOTAL=$((TOTAL + 1))
    if [ "$n" -gt "$LIMIT" ]; then
        printf '   %5d  %s\n' "$n" "$f"
        OVER=$((OVER + 1))
    fi
done < <(git ls-files '*.kt' | grep -v '/build/' | sort)

echo
echo "   共 ${TOTAL} 个 .kt 文件；超过 ${LIMIT} 行的有 ${OVER} 个。"
[ "$OVER" -eq 0 ] && echo "   ✅ 都在上限内。" || echo "   ⚠️ 上面这些是下一批要拆的候选。"
exit 0
