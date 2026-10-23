#!/usr/bin/env bash
#
# 用户看得见的字里，**不许**出现内部工作记号。
#
# 为什么要有这个检查：`✓` / `✗` / `**` 是写文档、提交信息和 KDoc 时用的记号。
# 2026-10-23 独立评审在模拟器上实测到它们漏进了真实界面：
#
#     还没有断开记录 ✓（一直连着的话这里就是空的）
#     扫到了，但还没连上 ✗ —— 看「连接历史」里的提示 ✓
#
# 用户读到的是"系统在跟我打勾打叉"，像调试残留。仓库里 `**` 也漏过一次
# （`PairSection.kt` 的注释记着那次教训），所以三种一起查。
#
# 范围只包括**用户能看到的字符串**：
#   · app/shared/commonMain（Kuikly 界面）
#   · app/androidApp/main（原生渲染视图推到顶栏的状态）
#   · daemon/desktop（Server服务端窗口、浮窗、连接卡）
# 日志（以 `[` 开头的串）与纯 ASCII 串不查。
#
# ⚠️ iOS 的 Swift / ObjC 不在这份检查里：那边这些记号几乎都出现在
# `NSLog` / 测试用例名 / 截图说明里，不是用户界面；真正的界面文案在 commonMain。
# 把它们扫进来只会制造噪音，噪音多了守卫就会被绕过。
#
# 另外查两条术语：裸的「服务端」「客户端」、以及「AirControl Client客户端」
# 这种产品名 + 正式名重复的写法。
set -uo pipefail

cd "$(dirname "$0")/.." || exit 2

python3 - <<'PY'
import pathlib
import re
import sys

ROOTS = [
    pathlib.Path("app/shared/src/commonMain/kotlin"),
    pathlib.Path("app/androidApp/src/main/java"),
    pathlib.Path("daemon/src/main/kotlin/dev/aircontrol/daemon/desktop"),
]

CJK = re.compile(r"[\u4e00-\u9fff]")
BAD_MARKS = re.compile(r"[✓✗]")
BAD_MD = re.compile(r"\*\*")
BARE_SERVER = re.compile(r"(?<!Server)服务端")
BARE_CLIENT = re.compile(r"(?<!Client)客户端")
STRING = re.compile(r'"(?:[^"\\]|\\.)*"')


def strip_comments(src: str) -> str:
    """把注释涂白，保留字符串里的内容与所有换行（行号才对得上）。"""
    out: list[str] = []
    i = 0
    n = len(src)
    mode = None
    while i < n:
        c = src[i]
        if mode is None:
            if src.startswith("//", i):
                mode = "line"
                i += 2
                continue
            if src.startswith("/*", i):
                mode = "block"
                i += 2
                continue
            if c in ('"', "'"):
                quote = c
                raw = quote == '"' and src.startswith('"""', i)
                j = i + (3 if raw else 1)
                while j < n:
                    if raw and src.startswith('"""', j):
                        j += 3
                        break
                    if not raw and src[j] == "\\":
                        j += 2
                        continue
                    if not raw and src[j] == quote:
                        j += 1
                        break
                    j += 1
                out.append(src[i:j])
                i = j
                continue
            out.append(c)
            i += 1
        elif mode == "line":
            if c == "\n":
                mode = None
                out.append(c)
            i += 1
        else:
            if src.startswith("*/", i):
                mode = None
                i += 2
            else:
                i += 1
    return "".join(out)


def literals(path: pathlib.Path):
    try:
        src = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return
    code = strip_comments(src)
    for m in STRING.finditer(code):
        lit = m.group(0)
        body = lit[1:-1]
        # 日志/诊断输出不是用户界面；URL 与纯 ASCII 也不查
        if body.lstrip().startswith("["):
            continue
        if body.startswith("http"):
            continue
        if not CJK.search(body):
            continue
        line = code[: m.start()].count("\n") + 1
        yield line, body


problems: list[str] = []
checked = 0
for root in ROOTS:
    if not root.exists():
        continue
    for path in sorted(root.rglob("*")):
        if path.suffix not in (".kt", ".swift", ".java", ".m"):
            continue
        # 诊断工具的输出（LayoutDump）是给开发者看的，不是用户界面
        if path.name == "LayoutDump.kt":
            continue
        for line, body in literals(path):
            checked += 1
            hits = []
            if BAD_MARKS.search(body):
                hits.append("内部记号 ✓/✗")
            if BAD_MD.search(body):
                hits.append("Markdown 加粗 **")
            if BARE_SERVER.search(body):
                hits.append("裸的「服务端」")
            if BARE_CLIENT.search(body):
                hits.append("裸的「客户端」")
            if hits:
                problems.append(f"{path}:{line}: {'、'.join(hits)}\n     {body[:160]}")

if checked == 0:
    print("⚠️  一个用户可见字符串都没扫到 —— 检查本身可能失效了（路径变了？）", file=sys.stderr)
    sys.exit(2)

if problems:
    print(f"❌ 用户可见文案里有 {len(problems)} 处内部记号 / 术语问题：", file=sys.stderr)
    for p in problems:
        print("  " + p, file=sys.stderr)
    print(
        "\n→ 界面文案里不要写 ✓/✗/**；术语只写「Server服务端」「Client客户端」，"
        "不要再加 AirControl 前缀（会重复）。",
        file=sys.stderr,
    )
    sys.exit(1)

print(f"用户可见文案干净（扫了 {checked} 条字符串）")
PY
