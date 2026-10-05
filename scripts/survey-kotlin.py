#!/usr/bin/env python3
"""列出 Kotlin 文件里每个声明的：区间、行数、注释/代码占比、两个方向的引用。

★ 为什么要它：规划拆分要先知道"哪块能搬、搬完要几个参数"，而那两件事
  靠眼睛估一定会错（本仓实测错过三次）。这个脚本把答案一次列全。

★ 三条判据都做对了（每条都是踩过坑才修的）：
  ① 字符串：正文涂白，但 $name / ${expr} 里的标识符留下 ——
     否则打印代码的依赖全看不见（打印代码几乎全是插值）。
  ② 体的起点：先跳过参数表的圆括号，那个位置的 { 才是体 ——
     否则多行声明会在参数表里"配平"，区间算成两行。
  ③ 作用域：判"局部逃不逃出去"按【缩进】比，不按名字 ——
     否则会把别的块里的同名变量当成同一个绑定。

用法：
  python3 scripts/survey-kotlin.py <文件> [--min-lines N]
  python3 scripts/survey-kotlin.py <文件> --decl <名字>     # 只看一个声明
"""
import re, sys, pathlib

ID_START = re.compile(r'[A-Za-z_]')
ID_CHAR = re.compile(r'[A-Za-z0-9_]')

def strip_strings_and_comments(lines):
    out, in_block = [], False
    for l in lines:
        o = list(l); i = 0
        while i < len(o):
            if in_block:
                if l.startswith("*/", i):
                    o[i] = o[i+1] = " "; i += 2; in_block = False
                else:
                    if o[i] not in " \t": o[i] = " "
                    i += 1
                continue
            if l.startswith("/*", i):
                o[i] = o[i+1] = " "; i += 2; in_block = True; continue
            if l.startswith("//", i):
                for j in range(i, len(o)):
                    if o[j] not in " \t": o[j] = " "
                break
            if o[i] == "'":
                # ★ 字符字面量：'{' / '}' 这种必须涂白，否则会把花括号数进配平
                #   （本仓实测：不处理它，DaemonServer 的区间会多算 1700 行）
                j = i + 1
                while j < len(o):
                    if o[j] == '\\':
                        j += 2; continue
                    if o[j] == "'":
                        j += 1; break
                    j += 1
                for k2 in range(i, min(j, len(o))):
                    if o[k2] not in " \t": o[k2] = " "
                i = j
                continue
            if o[i] == '"':
                if l.startswith('"""', i):
                    j = l.find('"""', i + 3)
                    if j < 0:
                        for k in range(i, len(o)):
                            if o[k] not in " \t": o[k] = " "
                        break
                    for k in range(i, j + 3):
                        if o[k] not in " \t": o[k] = " "
                    i = j + 3; continue
                i += 1
                while i < len(o):
                    if o[i] == '\\':
                        o[i] = " "
                        if i + 1 < len(o): o[i+1] = " "
                        i += 2; continue
                    if o[i] == '"':
                        i += 1; break
                    if o[i] == '$':
                        if i + 1 < len(o) and o[i+1] == '{':
                            d, k = 0, i + 1
                            while k < len(o):
                                if o[k] == '{': d += 1
                                elif o[k] == '}':
                                    d -= 1
                                    if d == 0: k += 1; break
                                k += 1
                            i = k; continue
                        if i + 1 < len(o) and ID_START.match(o[i+1]):
                            k = i + 2
                            while k < len(o) and ID_CHAR.match(o[k]): k += 1
                            i = k; continue
                        o[i] = " "; i += 1; continue
                    if o[i] not in " \t": o[i] = " "
                    i += 1
                continue
            i += 1
        out.append("".join(o))
    return out

def decl_name(line, with_recv=False):
    """一个声明【真正的名字】（可选带接收者限定）。

    ★ 为什么单独写：`fun AcpClientState.toWire()` 的名字是 `toWire`，
      而 `fun` 后面第一个 \w+ 咬到的是【接收者】AcpClientState。
      按接收者去找会找到一个 1 行的假声明（实测栽过，Step C 因此坏掉）。
      而同一个名字可能挂在两个接收者上（`toWire` 就有两个）⇒ with_recv=True 时
      返回 "接收者.名字"，用来消歧。"""
    m = re.match(r'^\s*(?:(?:internal|private|protected|override|public|abstract|open|sealed|'
                 r'data|annotation|suspend|inline|operator|const|@\w+)\s+)*'
                 r'(fun|val|var|class|object|interface|typealias)\s+(.*)$', line)
    if not m:
        return None
    kind, rest = m.group(1), m.group(2)
    if kind == "fun":
        mm = re.match(r'^(?:([\w<>.,?\[\] ]+)\.)?(\w+)\s*[(<]', rest)
        if not mm: return None
        return (mm.group(1) + "." + mm.group(2)) if (with_recv and mm.group(1)) else mm.group(2)
    mm = re.match(r'^(?:([\w<>.,?\[\] ]+)\.)?(\w+)', rest)
    if not mm: return None
    return (mm.group(1) + "." + mm.group(2)) if (with_recv and mm.group(1)) else mm.group(2)


def body_open(lines, code, k):
    """声明的体那个 { 的行号：先数圆括号到 0，再找 {。"""
    pd = 0
    for j in range(k, len(lines)):
        # ★ 上一行既没有 { 又已经配平 ⇒ 这个声明没有体（const val / 表达式体）
        if j > k and pd == 0 and '{' not in code[j-1]:
            return None
        for ch in code[j]:
            if ch == '(': pd += 1
            elif ch == ')': pd -= 1
            elif ch == '{' and pd <= 0: return j
    return None

def span(lines, code, k):
    b = body_open(lines, code, k)
    if b is None:
        b = k
        while b + 1 < len(lines) and lines[b].rstrip().endswith((",", "=", "+", "(")):
            b += 1
        return k, b
    d, e = 0, b
    while e < len(lines):
        d += code[e].count("{") - code[e].count("}")
        if e >= b and d <= 0: return k, e
        e += 1
    return k, len(lines) - 1

def main():
    path = sys.argv[1]
    only = None
    if "--decl" in sys.argv:
        only = sys.argv[sys.argv.index("--decl") + 1]
    mn = 0
    if "--min-lines" in sys.argv:
        mn = int(sys.argv[sys.argv.index("--min-lines") + 1])
    L = pathlib.Path(path).read_text(encoding="utf-8", newline="").split("\n")
    C = strip_strings_and_comments(L)
    print("── {}  （{} 行）".format(path, len(L)))

    DECL = re.compile(r'^(\s*)((?:internal |private |protected |override |public |abstract |open |sealed |data |annotation |suspend |inline |operator |@\w+ )*)'
                      r'(class|object|interface|fun|val|var|const val) ')
    rows = []
    for k, l in enumerate(L):
        m = DECL.match(l)
        if not m: continue
        nm = decl_name(l)                     # ★ 用真名，不用"关键字后第一个词"
        if nm is None: continue
        ind = len(m.group(1))
        if ind % 4: continue
        a, b = span(L, C, k)
        tot = b - a + 1
        cm = sum(1 for j in range(a, b+1) if L[j].strip().startswith(("//", "/*", "*", "*/")))
        bl = sum(1 for j in range(a, b+1) if not L[j].strip())
        # 本地声明（更深一层）与外部引用
        inner = {}
        for j in range(a+1, b+1):
            mm = re.match(r'^(\s*)(?:val|var) (\w+)', L[j])
            if mm: inner[mm.group(2)] = len(mm.group(1))
        escaping = sorted(n for n, di in inner.items()
                          if any(re.search(r'(?<![\w.])' + re.escape(n) + r'\b', C[j])
                                 and len(L[j]) - len(L[j].lstrip()) <= di
                                 for j in range(b+1, len(L))))
        rows.append(dict(name=nm, kind=m.group(3), ind=ind,
                         a=a+1, b=b+1, tot=tot, cm=cm, code=tot-cm-bl,
                         inner=len(inner), esc=escaping))
    rows.sort(key=lambda r: -r["tot"])
    print("   {:>5} {:>5} {:>5}  {:<7} {:<28} {}".format("总行", "注释", "代码", "种类", "名字", "逃出的局部"))
    for r in rows:
        if r["tot"] < mn: continue
        if only and r["name"] != only: continue
        print("   {:>5} {:>5} {:>5}  {:<7} {:<28} {}  L{}–L{}".format(
            r["tot"], r["cm"], r["code"], r["kind"], r["name"],
            (",".join(r["esc"]) if r["esc"] else "-"), r["a"], r["b"]))
    print("   共 {} 个声明".format(len(rows)))

main()
