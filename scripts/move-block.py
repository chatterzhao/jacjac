#!/usr/bin/env python3
"""把一个声明块从 A 文件搬到 B 文件，并把它引用的接收者适配好。

★ 为什么要它：这个动作我手工做过 5 次，每次都要重写一遍缩进/限定名/插入点的代码，
  而每次都踩同一个坑。做成工具之后，一次做对，之后每个簇一条命令。

它做四件事：
  ① 按名字找到块（连同它上面的 KDoc/行注释），用括号配平定出它的区间
  ② 整体缩进平移（从源层级到目标层级）
  ③ 把 `recv.name` 改写成 `name`（搬进接收者自己的体里时用 --strip-recv）
  ④ 在新文件里包一层签名，在原位置留一行调用

用法：
  python3 scripts/move-block.py --src A.kt --name handleFileRead --dst B.kt \
      --sig "internal suspend fun DaemonServer.handleFileRead(path: String)" \
      --call "handleFileRead(path)" --strip-recv server --visibility internal

★ 它只做机械变换，绝不改逻辑；搬完必须编译 —— 这是判据。
"""
import argparse, pathlib, re, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from importlib.util import spec_from_file_location, module_from_spec
_s = spec_from_file_location("sv", pathlib.Path(__file__).parent / "survey-kotlin.py")

ID = re.compile(r'[A-Za-z0-9_]')

def strip_sc(src):
    """涂白注释与字符串正文，但留下 $name / ${expr} 里的标识符、以及字符字面量。"""
    import subprocess, json
    # 复用 survey 的实现：直接用它的函数
    return None

def load_survey():
    import types
    src = (pathlib.Path(__file__).parent / "survey-kotlin.py").read_text(encoding="utf-8")
    src = src.split("def main(")[0]                     # 只要工具函数，别执行 main
    m = types.ModuleType("sv")
    exec(compile(src, "survey-kotlin.py", "exec"), m.__dict__)
    return m

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--dst", required=True)
    ap.add_argument("--name", required=True)
    ap.add_argument("--sig", required=True, help="新文件里的完整签名（不含 { ）")
    ap.add_argument("--call", required=True, help="原位置留下的那一行")
    ap.add_argument("--strip-recv", default=None, help="要剥掉的接收者名，如 server")
    ap.add_argument("--visibility", default=None, help="把 private 换成它")
    ap.add_argument("--indent-delta", type=int, default=0)
    ap.add_argument("--kdoc", default="")
    a = ap.parse_args()

    sv = load_survey()
    S = pathlib.Path(a.src)
    L = S.read_text(encoding="utf-8", newline="").split("\n")
    C = sv.strip_strings_and_comments(L)

    k = next((i for i, l in enumerate(L)
              if re.search(r'(?<![\w.])' + re.escape(a.name) + r'\s*[(<:]', l)
              and re.match(r'^\s*(?:internal |private |override |suspend |@\w+ )*(fun|val|var)\b', l)), None)
    if k is None:
        print("找不到声明 {}，退出".format(a.name)); sys.exit(1)

    # 往上收它自己的 KDoc / /// 注释
    s = k
    while s > 0:
        p = L[s-1].strip()
        if p.startswith(("*/", "*", "/**", "///", "//")):
            s -= 1
        elif not p:
            break
        else:
            break

    b = sv.body_open(L, C, k)
    if b is None:
        e = k                                     # 表达式体：吃到下一个同级声明之前
        while e + 1 < len(L) and L[e].rstrip().endswith((",", "=", "+")):
            e += 1
    else:
        d, e = 0, b
        while e < len(L):
            d += C[e].count("{") - C[e].count("}")
            if e >= b and d <= 0: break
            e += 1

    block = L[s:e+1]
    print("块：{} L{}–L{}（{} 行）".format(a.name, s+1, e+1, len(block)))

    body = block
    if a.indent_delta:
        dd = a.indent_delta
        body = [((" " * dd) + l if dd > 0 else (l[-dd:] if l.startswith(" " * -dd) else l))
                if l.strip() else l for l in body]
    if a.strip_recv:
        rx = re.escape(a.strip_recv)
        body = [re.sub(r'(?<![\w.])' + rx + r'\.', '', l) for l in body]
    if a.visibility:
        body = [re.sub(r'(?<![\w.])private(?=\s+(?:suspend\s+)?(?:fun|val|var)\b)',
                       a.visibility, l, count=1) for l in body]

    out = ["", "    /**",
           "     * " + (a.kdoc or "从别处搬来的（2026-10-05）。"),
           "     *",
           "     * ⚠️ 体是**原样**的（含注释）；只为缩进/接收者做过机械适配。",
           "     */",
           "    " + a.sig + " {"] + ["    " + l if l.strip() else l for l in body] + ["    }"]
    D = pathlib.Path(a.dst)
    D.write_text(D.read_text(encoding="utf-8").rstrip("\n") + "\n" + "\n".join(out) + "\n",
                 encoding="utf-8", newline="")

    L[s:e+1] = ["    " + a.call]
    S.write_text("\n".join(L), encoding="utf-8", newline="")
    print("⇒ {} {} 行；{} {} 行".format(a.src, len(L), a.dst, len(D.read_text(encoding='utf-8').split(chr(10)))))

main()
