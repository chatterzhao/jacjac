#!/usr/bin/env bash
#
# App Store 文案守卫：字符数 ＋ 禁用词 ＋ "手数"这件事本身 ✓
#
# ## 为什么要有它 ✗✓（2026-10-02 加 ✓）
#
# App Store Connect 对每一栏都有**硬上限** ✓（名称 30 ✓、副标题 30 ✓、推广文本 170 ✓、
# 关键词 100 ✓、描述 4000 ✓）。**超一个字符就存不进去** ✗，而报错只在你点"存储"那一刻才出现 ✓。
#
# ⚠️ **我（AI）第一次写的时候，字符数全是手数的** ✗✓ ——
#   手数一次就会错一次 ✓（本仓那条「**抄一次就会过期一次**」的教训 ✓，
#   版本号那处已经栽过一模一样的跟头 ✓）。
#   ⇒ **判据交给脚本** ✓：`docs/appstore-copy-ios.md` 里每个代码块都数一遍 ✓。
#
# 用法：
#   bash scripts/check-appstore-copy.sh
#
set -uo pipefail

DOC="${1:-docs/appstore-copy-ios.md}"
[ -f "$DOC" ] || { echo "❌ 找不到 ${DOC}" >&2; exit 2; }

python3 - "$DOC" <<'PY'
import re, sys, pathlib

doc = pathlib.Path(sys.argv[1]).read_text(encoding='utf-8')

# 每栏的上限 ✓（苹果的规矩 ✓）
LIMITS = {
    '名称': 30, 'name': 30,
    '副标题': 30, 'subtitle': 30,
    '推广文本': 170, 'promotional': 170,
    '描述': 4000, 'description': 4000,
    '关键词': 100, 'keywords': 100,
}

# ⚠️ 苹果会因为这类词驳回 ✓（而且它本来就不是 ✓）
BANNED = ['最', '第一', '唯一', 'No.1', '秒连', '零延迟', '全球首']

fails = []

# 抓所有 ``` 围起来的代码块 ✓，用【它上面最近的 ## 标题】当栏目名 ✓
section = None
in_block = False
buf = []
blocks = []
for line in doc.split('\n'):
    m = re.match(r'^#{1,3}\s+(.*)$', line)
    if m and not in_block:
        section = m.group(1).strip()
    if line.startswith('```'):
        if in_block:
            blocks.append((section, '\n'.join(buf)))
            buf, in_block = [], False
        else:
            in_block = True
        continue
    if in_block:
        buf.append(line)

checked = 0
for section, body in blocks:
    if not section:
        continue
    key = None
    for k in LIMITS:
        if k in section:
            key = k
            break
    if not key:
        continue
    limit = LIMITS[key]
    # ⚠️ 数【字符】而不是字节 ✗：中文一个字算一个 ✓，len() 正好 ✓
    #    ⚠️ 但换行不算 ✓ —— 苹果按"字符"数，末尾换行是编辑器的产物 ✓
    text = body.strip('\n')
    n = len(text)
    checked += 1
    mark = '✅' if n <= limit else '❌'
    print(f"  {mark} {section[:22]:24s} {n:>5} / {limit}")
    if n > limit:
        fails.append(f"{section}：{n} 字符 > 上限 {limit} ✗")

# 禁用词：只在【会被送审的那几栏】里查 ✓（文档自己的说明文字不算 ✓）
for section, body in blocks:
    if not section or not any(k in section for k in LIMITS):
        continue
    for w in BANNED:
        if w in body:
            fails.append(f"{section} 里出现禁用词「{w}」✗（苹果会因为这类词驳回 ✓）")

print()
if checked == 0:
    print("  ❌ 一个栏目都没数到 —— 文档结构变了？守卫该跟着改 ✗")
    sys.exit(2)
print(f"  数了 {checked} 栏 ✓")
if fails:
    print()
    for f in fails:
        print(f"  ❌ {f}")
    sys.exit(1)
print("  ✅ 全部在上限内 ✓、没有禁用词 ✓")
PY
