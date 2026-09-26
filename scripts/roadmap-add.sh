#!/usr/bin/env bash
#
# 往 roadmap 的 §4.2 条目表**追加一条**，格式由这个脚本负责。
#
# ## 为什么要有它（不是"顺手写个工具"）
#
# 这张表的行是**跨多行**写的（单元格里用 `<br>` 续行）。手写时很容易只给
# 第一行加 `<br>`、其余成了裸文本 —— 于是**内容掉出表格**，而读起来还是正常文字 ✗。
# 这个错我一个月犯了**两次**（第 25 条、第 47 条），第二次还是被"看渲染效果"才发现的。
#
# 事后检测的守卫只能抓到一半（只认 `<br>` 开头的续行，裸文本抓不到），
# 所以这里换个方向：**让格式不可能写错** —— 输入是几行普通文字，输出永远是一行单元格。
#
# ## 用法
#
#     scripts/roadmap-add.sh "现象一句话" <<'EOF'
#     第一段说明（可以多行，也可写 <br>）
#     第二段说明
#     EOF
#
# 编号自动取当前最大 +1，插在**末尾**（这份文件自己的约定：新条目接在末尾）。
# 写完会**立刻跑一次结构守卫**，不通过就回滚 —— 不允许它自己产出坏表。
set -euo pipefail
# ⚠️ Windows（Git Bash / MSYS）上 Python 的 stdout 默认是 GBK ✗✓（2026-09-26 实测 ✓）：
# 脚本里带 ✅/❌ 的 print 会抛 UnicodeEncodeError ✓ —— **守卫自己崩了**，
# 看起来像"检查失败" ✗（其实一个检查都没跑 ✓）。钉成 UTF-8 ✓（macOS/Linux 本来就 UTF-8 ✓）。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"
cd "$(dirname "$0")/.." || exit 2
F="docs/roadmap.md"

TITLE="${1:-}"

# ⚠️ 标题以 `--` 开头 = 把选项当成了内容（实测：`roadmap-add.sh --help` 真的往表里
# 加了一条 `| 128 | --help | |` 的空条目 ✗ —— 还占掉一个编号）。直接拒绝。
case "$TITLE" in
    --*) echo "❌ 标题不能以 -- 开头（${TITLE}）—— 这是把选项当标题了" >&2; exit 64 ;;
esac
[ -n "$TITLE" ] || { echo "用法：scripts/roadmap-add.sh \"现象一句话\" < 说明（stdin）" >&2; exit 2; }

BODY="$(cat)"
python3 - "$F" "$TITLE" "$BODY" <<'PY'
import re, sys, pathlib

path, title, body = pathlib.Path(sys.argv[1]), sys.argv[2], sys.argv[3]
lines = path.read_text(encoding="utf-8").split("\n")

start = next((i for i, l in enumerate(lines) if l.startswith("### 4.2 不足")), None)
if start is None:
    print("❌ 找不到 `### 4.2 不足`", file=sys.stderr); sys.exit(2)
end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("## ")), len(lines))

# ① 找最后一个条目行 + 当前最大编号
last, nums = None, []
for i in range(start, end):
    m = re.match(r"^\|\s*([0-9]+(?:\.[0-9]+)?)\s*\|", lines[i])
    if m:
        last = i
        nums.append(tuple(int(x) for x in m.group(1).split(".")))
if last is None:
    print("❌ §4.2 里没有条目行", file=sys.stderr); sys.exit(2)
top = max(n[0] for n in nums)
num = str(top + 1)

# ② 说明**永远压成一行**（每段之间用 <br>）—— 这就是防住那个错的地方
parts = [p.strip() for p in body.split("\n") if p.strip()]
cell = "<br>".join(p if p.startswith("<br>") else p for p in parts) if parts else ""
row = f"| {num} | {title.strip()} | {cell} |"

lines.insert(last + 1, row)
path.write_text("\n".join(lines), encoding="utf-8")
print(f"  已追加第 {num} 条")
PY

# ③ 自己产出的东西，自己先验一遍
if ! scripts/check-roadmap-structure.sh; then
    echo "❌ 追加之后结构守卫没过 —— 回滚" >&2
    git checkout -- "$F" 2>/dev/null || true
    exit 1
fi
