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

# 标题：**base64 环境变量优先** ✓ > 普通环境变量 ✓ > 命令行参数（回退，会吵 ✓）。
#   ⚠️ base64 那一路**必须先解码回给 TITLE** ✓：下面"标题不能为空"那句判的是 TITLE ✓，
#      而 driver 只给了 `ROADMAP_TITLE_B64` ✗ —— 实测第一次就卡在这儿：
#      脚本打「用法：…」并 exit 2 ✓（报得像"没给标题" ✗，其实给的是 base64 那份 ✓）。
if [ -n "${ROADMAP_TITLE_B64:-}" ]; then
    TITLE="$(printf '%s' "$ROADMAP_TITLE_B64" | base64 -d 2>/dev/null || true)"
fi
TITLE="${TITLE:-${ROADMAP_TITLE:-${1:-}}}"

BODY="$(cat)"

# ⚠️⚠️ **中文走「命令行参数」或「普通（非 base64）环境变量」，在 Windows/Git-Bash 上都会被毁掉**
#   ✗✓（2026-09-27 实测 ✓，对照实验钉的 ✓）：
#
#   · 第一次真跑（`scripts/roadmap-add.sh "<中文标题>" < 中文正文`）的结果 ✓：
#       **标题整列变成 `? ????????????????? / ??????????? + ???? + step ??????`** ✗
#       而**正文一个字没坏** ✓ —— 看着像"只有标题有问题" ✓，其实**正文是碰巧活下来的** ✗：
#       它那时已经被毁成纯 `?`（全是 ASCII ✓），ASCII 怎么过码页都不变 ✓。
#   · 改用「普通环境变量」再测 ✓ ⇒ **标题又变成 `'???? ??'`** ✗（正文 2351 字仍然完好 ✓）。
#     ⇒ 说明 **argv 和 os.environ 两条路都会按 ANSI 码页（cp936）转换** ✓，
#       **不是某一处写错** ✗，而是**中文本身过不去** ✗。
#
#   根因：这个 MSYS 环境里 `sys.flags.utf8_mode = 0`、`locale.getpreferredencoding() = cp936` ✓，
#   而 bash 是 UTF-8 ✓ ⇒ 跨到原生 Python 时**按码页转一次** ✓：UTF-8 的中文转不出来就成 `?` ✗，
#   转得出来的那种（cp936 字节）又会变成 `ÊØÎÀ¼ÙÂÌ` 这种 mojibake ✗ —— **两个方向都不通** ✗。
#
#   ✅ 唯一稳的路：**先 base64（bash 里做 ⇒ 变成纯 ASCII ✓），再做字节级解码（Python 里做 ✓）**。
#      实测：正文 2351 字经 `base64 → 环境变量 → b64decode → utf-8` **原样到达** ✓。
#   ⇒ 所以脚本主推 `ROADMAP_TITLE_B64` / `ROADMAP_BODY_B64` ✓，
#      普通环境变量与命令行参数都保留为回退 ✓（保持原来的用法还能用 ✓）。
if [ -z "${ROADMAP_TITLE_B64:-}" ] && [ -n "${ROADMAP_TITLE:-}" ]; then
    ROADMAP_TITLE_B64="$(printf '%s' "$ROADMAP_TITLE" | base64 -w0 2>/dev/null || base64)"
fi
if [ -z "${ROADMAP_BODY_B64:-}" ] && [ -n "$BODY" ]; then
    ROADMAP_BODY_B64="$(printf '%s' "$BODY" | base64 -w0 2>/dev/null || base64)"
fi
export ROADMAP_TITLE_B64 ROADMAP_BODY_B64

# 回退到「非 base64」的标题时**先吵一声** ✓ —— 别让它又一次静悄悄地写进去一列问号 ✗
# （这次就是**写完之后才发现的** ✗：新条目已经落进表里、编号也占掉了 ✓）。
if [ -z "${ROADMAP_TITLE_B64:-}" ] && [ -n "$TITLE" ] \
   && printf '%s' "$TITLE" | LC_ALL=C grep -q '[^ -~]'; then
    echo "⚠️ 标题没走 base64，而且含非 ASCII 字符 ——" >&2
    echo "   在 Windows/Git-Bash 上它会被 ANSI 码页毁成 '?'（实测两次 ✓）⇒ 请改用：" >&2
    echo "   ROADMAP_TITLE_B64=\$(printf '%s' '中文标题' | base64 -w0) scripts/roadmap-add.sh < 说明.txt" >&2
fi

# ⚠️ 标题以 `--` 开头 = 把选项当成了内容（实测：`roadmap-add.sh --help` 真的往表里
# 加了一条 `| 128 | --help | |` 的空条目 ✗ —— 还占掉一个编号）。直接拒绝。
case "$TITLE" in
    --*) echo "❌ 标题不能以 -- 开头（${TITLE}）—— 这是把选项当标题了" >&2; exit 64 ;;
esac
[ -n "$TITLE" ] || { echo "用法：ROADMAP_TITLE=\"现象一句话\" scripts/roadmap-add.sh < 说明（stdin）" >&2; exit 2; }

python3 - "$F" "$TITLE" "$BODY" <<'PY'
import re, sys, pathlib, os, base64

path, title, body = pathlib.Path(sys.argv[1]), sys.argv[2], sys.argv[3]

# ⚠️ **中文只认 base64 那一路** ✓（理由见脚本上半部分的实测注释 ✓）：
#   argv / 普通环境变量在 Windows 上会被 ANSI 码页转一次 ⇒ 中文变 `?` 或 mojibake ✗。
#   base64 是纯 ASCII ⇒ 怎么过码页都不变 ✓，到这里再按字节解回 UTF-8 ✓。
_env = os.environ
if _env.get("ROADMAP_TITLE_B64"):
    title = base64.b64decode(_env["ROADMAP_TITLE_B64"]).decode("utf-8")
if _env.get("ROADMAP_BODY_B64"):
    body = base64.b64decode(_env["ROADMAP_BODY_B64"]).decode("utf-8")

# ⚠️⚠️ **行尾必须原样保住** ✗✓（2026-09-29 实测踩到 ✓）：
#   `read_text()` 会把 CRLF **归一成 LF**（universal newlines ✓，读的时候看不出来 ✗），
#   而 `write_text()` 的行尾是 **`os.linesep`** ✓ —— **不是**文件原来那个 ✗。
#   ⇒ 后果：这份文件的"行尾"跟着**最后一个编辑它的平台**跑 ✓✓：
#     Windows 写过 ⇒ CRLF ✓；之后在 macOS 上跑一次 ⇒ **整份转成 LF** ✗
#     ⇒ diff 变成"1830 行全改了" ✗（实测就是从 1 行变成 3661 行 ✓），
#       历史读不了 ✓、和别人一合就撞 ✓。
#   ⇒ 修法：读的时候把原始行尾**记下来** ✓，写的时候**显式指定**它 ✓（`newline=""` 关掉翻译 ✓）。
_nl = "\r\n" if b"\r\n" in path.read_bytes() else "\n"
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
# ⚠️ **按字节写 ＋ 显式行尾** ✓（`write_text` 会用 `os.linesep` ⇒ 把整份文件的行尾换掉 ✗，见上面的注释 ✓）
path.write_bytes(_nl.join(lines).encode("utf-8"))
print(f"  已追加第 {num} 条")
PY

# ③ 自己产出的东西，自己先验一遍
if ! scripts/check-roadmap-structure.sh; then
    echo "❌ 追加之后结构守卫没过 —— 回滚" >&2
    git checkout -- "$F" 2>/dev/null || true
    exit 1
fi
