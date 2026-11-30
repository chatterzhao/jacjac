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

DECL_START_RE = re.compile(
    r'^(?:internal |private |protected |override |public |abstract |open |sealed |'
    r'data |annotation |suspend |inline |operator |const |@\w+ )*'
    r'(?:fun|val|var|class|object|interface|typealias)\b')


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
        mm = re.match(r'^(?:([\w<>.,?*\[\] ]+)\.)?(\w+)\s*[(<]', rest)
        if not mm: return None
        return (mm.group(1) + "." + mm.group(2)) if (with_recv and mm.group(1)) else mm.group(2)
    mm = re.match(r'^(?:([\w<>.,?*\[\] ]+)\.)?(\w+)', rest)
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

def plan_split(path, fn_name, out=print):
    """给一个函数，列出它里面【嵌套的局部函数】：各自捕获了什么、调用了谁、能不能先搬。

    ★ 为什么要有这个模式（2026-10-05 立，被四个实测的坑逼出来）：
      ① 字符串插值：`println("x=$a")` 里的 a 是一次【引用】—— 涂白字符串会漏掉它。
      ② 多行声明：体的 { 要先跳过参数表的圆括号，否则会在参数表里"配平"。
      ③ 同名遮蔽：嵌套函数里若自己声明了同名局部，那它就【不是】捕获 ——
         按名字匹配会报假捕获（实测：capsRow 里的 buttons）。
      ④ 函数参数也是捕获：外层函数的【参数】被嵌套函数用到时，和局部变量一样要传
         （实测：checkPendingApproval 用了 build 的 home 参数）。
      ⇒ 并且给出建议：**只读的捕获当参数传；会被写的捕获只能提升成字段。**
    """
    L = pathlib.Path(path).read_text(encoding="utf-8", newline="").split("\n")
    C = strip_strings_and_comments(L)

    def find_decl(name, indent=None):
        for i, l in enumerate(L):
            if decl_name(l) == name and DECL_START_RE.match(l.lstrip()):
                if indent is None or (len(l) - len(l.lstrip())) == indent:
                    return i
        return None

    k = find_decl(fn_name)
    if k is None:
        out("找不到函数 {}".format(fn_name)); return
    ind = len(L[k]) - len(L[k].lstrip())
    sig = " ".join(L[k:k+6])
    m = re.search(r'\(([^)]*)\)', sig)
    params = set(re.findall(r'(\w+)\s*:', m.group(1))) if m else set()
    b = body_open(L, C, k)
    if b is None:
        out("{} 没有体".format(fn_name)); return
    d, e = 0, b
    while e < len(L):
        d += C[e].count("{") - C[e].count("}")
        if e >= b and d <= 0: break
        e += 1
    out("── {}  L{}–L{}（{} 行）".format(fn_name, k+1, e+1, e-k+1))
    out("   参数：{}".format(" ".join(sorted(params)) or "（无）"))

    # 外层函数的局部（缩进 ind+4 的 val/var）
    outer = {}
    for i in range(b+1, e):
        if C[i].strip() and (len(L[i]) - len(L[i].lstrip())) == ind + 4:
            # ★ 局部声明也要认【修饰符】—— `lateinit var x` 曾被漏掉（第 5 个漏洞）
            m2 = re.match(r'(?:(?:lateinit|private|internal|const|@\w+)\s+)*(?:val|var) (\w+)',
                          L[i].lstrip())
            if m2: outer[m2.group(1)] = i
    out("   局部声明：{} 个".format(len(outer)))

    # 嵌套的局部函数
    nested = []
    for i in range(b+1, e):
        if (len(L[i]) - len(L[i].lstrip())) != ind + 4: continue
        if not re.match(r'fun \w+', L[i].lstrip()): continue
        nm = re.match(r'fun (\w+)', L[i].lstrip()).group(1)
        bb = body_open(L, C, i)
        if bb is None: continue
        dd, ee = 0, bb
        while ee < len(L):
            dd += C[ee].count("{") - C[ee].count("}")
            if ee >= bb and dd <= 0: break
            ee += 1
        nested.append((nm, i, ee))
    if not nested:
        out("   ★ 没有嵌套的局部函数 —— 这个函数是可以整体搬的。"); return
    names = {n for n, _, _ in nested}
    out("   嵌套的局部函数：{} 个\n".format(len(nested)))

    # ③ 遮蔽：嵌套函数自己声明的局部名
    own = {}
    for nm, x, y in nested:
        own[nm] = set()
        for i in range(x+1, y+1):
            m3 = re.match(r'(?:val|var|fun) (\w+)', L[i].lstrip())
            if m3: own[nm].add(m3.group(1))

    rows = []
    for nm, x, y in sorted(nested, key=lambda t: -(t[2]-t[1])):
        used, written = set(), set()
        for i in range(x, y+1):
            if i == x: continue
            for m4 in re.finditer(r'(?<![\w.])([a-z]\w*)', C[i]):
                w = m4.group(1)
                # ③ 自己声明过的不算捕获
                if w in own[nm]: continue
                if w in outer or w in params or (w in names and w != nm):
                    used.add(w)
            # ④ 会被写的：`w = ` 形式（不是 ==、不是 val/var w）
            if re.search(r'(?<![\w.=!<>])([a-z]\w*)\s*=(?!=)', C[i]) and 'val ' not in C[i] and 'var ' not in C[i]:
                for m5 in re.finditer(r'(?<![\w.=!<>])([a-z]\w*)\s*=(?!=)', C[i]):
                    written.add(m5.group(1))
        calls = sorted(w for w in used if w in names)
        caps = sorted(w for w in used if w in outer or w in params)
        wr = sorted(w for w in caps if w in written)
        rows.append((nm, y-x+1, caps, calls, wr))
    for nm, n, caps, calls, wr in rows:
        tag = "★叶子" if not calls else "→" + ",".join(calls)
        out("  {:<22} {:>4} 行  {:<18} 捕获 {:>2}：{}".format(nm, n, tag, len(caps), " ".join(caps)))
        if wr:
            out("  {:<22}            ⚠️ 其中【会被写】⇒ 必须提升成字段：{}".format("", " ".join(wr)))
    out("")
    order = sorted([r for r in rows if not r[3]], key=lambda r: len(r[2]))
    out("⇒ 建议顺序（叶子优先、捕获少的先搬）：")
    for nm, n, caps, calls, wr in order:
        kind = "字段" if len(caps) > 5 or wr else "参数"
        out("   {:<22} {:>3} 行  {} 个捕获 ⇒ 用{}".format(nm, n, len(caps), kind))


def main():
    path = sys.argv[1]
    if "--plan-split" in sys.argv:
        plan_split(sys.argv[1], sys.argv[sys.argv.index("--plan-split") + 1])
        return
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
