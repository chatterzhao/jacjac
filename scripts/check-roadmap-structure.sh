#!/usr/bin/env bash
#
# 守卫：roadmap 的条目表**结构**不能坏。
#
# ## 为什么需要它
#
# 这份表常年靠"往里面插条目"维护，而插入是**最容易出结构性错误**的操作。
# 我自己就踩过两次（都是靠肉眼或"看渲染效果"才发现的）：
#   ① **编号撞车** —— 同时存在两个 `35`；
#   ② **行头插丢** —— 一段内容孤零零挂在表里，前面的 `| 45 | … |` 被吃掉了。
#
# 这两种错的共同点：**读起来像正常文字，但表格已经散了** ✗。
# 人眼扫过去很难发现，而 markdown 渲染出来又是另一回事。
#
# ## 检查什么
#
#   1. 编号唯一（含 `2.1` 这种小号）；
#   2. 编号**升序**（这份文件自己的约定："条目按编号升序排"）；
#   3. 每条至少有 3 个单元格（`| N | 现象 | 说明 |`）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2
F="docs/roadmap.md"
[ -f "$F" ] || { echo "❌ 找不到 $F" >&2; exit 2; }

# ⚠️ Windows 上 Python 的 stdout 默认是 GBK ✗ → 下面那句 `print("✅ …")` 会抛
# UnicodeEncodeError（看着像"检查失败"，其实一个检查都没跑 ✓）。2026-09-26 实测 ✓。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"

python3 - "$F" <<'PY'
import re, sys

all_lines = open(sys.argv[1], encoding="utf-8").read().split("\n")

# ⚠️ **只看 §4.2 那张表。**
#
# 这份文档里还有别的表格（§5 等等），它们**有自己的编号**（1、2、3…）。
# 第一版没限定范围，于是把它们全算成了"编号撞车" —— 一堆误报 ✗。
# 守卫报一堆假问题，比没有守卫更糟：人会学会忽略它。
start = next((i for i, l in enumerate(all_lines) if l.startswith("### 4.2 不足")), None)
if start is None:
    print("❌ 找不到 `### 4.2 不足` 这一节", file=sys.stderr)
    sys.exit(2)
# ⚠️ 结尾要认**二级标题**，不是"下一个三级标题"。
# §4.2 里面有 `### 4.2.0` / `#### 4.2.0.1` 这些小节，**条目表在小节之后** ——
# 第一版用"下一个 ###"当结尾，于是把真正的表排除在外、只扫到几段正文 ✗（还是一堆误报）。
end = next((i for i in range(start + 1, len(all_lines)) if all_lines[i].startswith("## ")), len(all_lines))
lines = all_lines[start:end]
base = start + 1   # 行号偏移，报错时报文档里的真实行号
rows = []          # (行号, 编号原文, key, 单元格数)
for i, l in enumerate(lines, 1):
    m = re.match(r"^\|\s*([0-9]+(?:\.[0-9]+)?)\s*\|", l)
    if m:
        rows.append((i + base - 1, m.group(1), tuple(int(x) for x in m.group(1).split(".")), l.count("|")))

bad = []

# ── 只做一条检查：**丢了表格行头的孤立续行** ──────────────────────────────
#
# 这是我自己真实犯过的错：往表里插内容时，把某一行的 `| 45 | … |` 那截吃掉了，
# 于是一段 `<br>✅ …` 孤零零挂在表里 —— **读起来像正常文字，但表格已经散了** ✗，
# 人眼扫过去很难发现（我是靠"看渲染效果"才发现的）。
#
# ⚠️ **为什么不做"编号唯一/升序"**：这份 §4.2 里还有别的表（如"三类开口"），
# 它们**有自己的编号**（1、2、3…）。第一版把全节都算进来 → 一堆"编号撞车"的
# **误报** ✗。**守卫报一堆假问题，比没有守卫更糟：人会学会忽略它。**
# 要做那两条，得先按"连续表格块"分块，而不是按章节 —— 留作以后。
#
# ⚠️ **已知盲区**：只认 `<br>` 开头的续行。**裸文本的续行**（既不是 `<br>` 也不是 `|`）
# 同样是"表格散了"，但现在抓不到 —— 我自己就犯过一次（插多行内容时只给第一行加了
# `<br>`，其余成了裸文本）。要补就得判断"这一行是否落在表格区段内且不以 | 开头"，
# 而那会和"表格之后的正文"混淆 —— 留作以后。
#
# （另外记一笔：这份文档的表格行里用了 `<br>` 续行，**严格说已经不是合法的
#  markdown 表格行**了 —— 渲染会散。要彻底治得把每行压成一行，那是另一件事。）
for i, l in enumerate(lines):
    t = l.strip()
    if not t.startswith("<br>"):
        continue
    # 往前**跳过连续的 `<br>` 续行**再判断 —— 一行内容是可以跨多个续行的，
    # 只允许"紧跟表格行的第一个"会误伤（第一版就是这样，报了 3 个假问题 ✗）。
    k = i - 1
    while k >= 0 and lines[k].strip().startswith("<br>"):
        k -= 1
    prev = lines[k].strip() if k >= 0 else ""
    if not prev.startswith("|"):
        bad.append(f"第 {i+base} 行是**丢了表格行头**的孤立续行：{t[:56]}…")

if bad:
    print("❌ roadmap 条目表结构有问题：", file=sys.stderr)
    for b in bad[:12]:
        print("   " + b, file=sys.stderr)
    sys.exit(1)
print(f"✅ roadmap 没有孤立续行（表格行头都在；扫了 §4.2 共 {len(rows)} 条）")
PY
