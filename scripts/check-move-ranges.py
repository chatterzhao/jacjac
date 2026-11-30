#!/usr/bin/env python3
"""搬家之前，验每一个待搬区间的边界 —— 四条纯结构断言。

★ 为什么要有它（2026-10-05 立，被两次实测逼出来）：
  我一个人坏过两次，根因都是【我算出一个边界，而没有验证它】：
    ① 把一个"区间"当成"两次声明之间的所有东西" ⇒ 一个不相干的函数被卷进
       「调参常量」那个文件，文件名当场变成谎话；
    ② 一个声明的区间算短了，切在构造中间 ⇒ 原文件里留下悬空的函数体
       （8 个 `Expecting a top level declaration`）。
  ⇒ 规矩：**每一个要搬的区间，必须恰好是一个或多个完整声明。**
    别用"从这儿到那儿"描述区间 —— 那是排版，不是结构。

用法：
  python3 scripts/check-move-ranges.py <源文件> --group 目标文件=名字1,名字2 …
  例：python3 scripts/check-move-ranges.py daemon/…/Main.kt \
        --group CaptureState.kt=CaptureState,screenStateFrame
"""
import argparse, pathlib, re, sys, types

def load_survey():
    src = (pathlib.Path(__file__).parent / "survey-kotlin.py").read_text(encoding="utf-8")
    m = types.ModuleType("sv")
    exec(compile(src.split("def main(")[0], "survey-kotlin.py", "exec"), m.__dict__)
    return m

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


DECL_START = re.compile(
    r'^(?:internal |private |protected |override |public |abstract |open |sealed |data |'
    r'annotation |suspend |inline |operator |@\w+ )*'
    r'(?:fun|val|var|class|object|interface|const val|enum class|typealias)\b')

def check_span(path, a, b):
    """验一个【语句区间】（函数体内的一段），不是声明级的。

    ★ 为什么要有这一条（2026-10-05 立，用一次 419 个编译错误换来的）：
      原来的 --group 模式只验【声明级】的搬家。而实际动手时更常见的是
      「把某个函数体内的一段语句切出去」✗✓ —— 那次我想切 17 行，
      自己拼的结束条件匹配到了很后面一个 `}` ⇒ 实际切了 288 行 ⇒ 419 个错。
      ⇒ 声明级的四条断言拦不住这种，因为它压根不是一个声明的区间。

    四条断言（对语句区间）：
      ① 首行在【体一级缩进】上，且不是收尾的 `}`
      ② 本区间内括号【自己配平】（净变化为 0）—— 不许多一个或少一个 `}`
      ③ 末行不是"半个表达式"（不以 , = + && || 结尾）
      ④ 区间里不出现【比体一级更浅】的行 —— 那说明切穿了外层结构
    """
    L = pathlib.Path(path).read_text(encoding="utf-8", newline="").split("\n")
    C = load_survey().strip_strings_and_comments(L)
    if not (1 <= a <= b <= len(L)):
        print("行号越界"); return 1
    A, B = a - 1, b - 1
    indent = len(L[A]) - len(L[A].lstrip())
    print("── {}  L{}–L{}（{} 行），首行缩进 {}".format(path, a, b, b - a + 1, indent))
    bad = 0

    # ①
    ok1 = L[A].strip() and L[A].strip() != "}"
    print("   ① 首行是语句（不是收尾的 }}）：{}".format("✓" if ok1 else "✗ " + repr(L[A].strip()[:60])))
    if not ok1: bad += 1
    # ②
    net = sum(C[i].count("{") - C[i].count("}") for i in range(A, B + 1))
    ok2 = net == 0
    print("   ② 区间内括号自配平（净变化 0）：{}".format("✓" if ok2 else "✗ 净 {} —— 切穿了块".format(net)))
    if not ok2: bad += 1
    # ③
    ok3 = not L[B].rstrip().endswith((",", "=", "+", "&&", "||", "->"))
    print("   ③ 末行不是半个表达式：{}".format("✓" if ok3 else "✗ " + repr(L[B].rstrip()[-40:])))
    if not ok3: bad += 1
    # ④
    shal = [i + 1 for i in range(A, B + 1)
            if C[i].strip() and (len(L[i]) - len(L[i].lstrip())) < indent]
    ok4 = not shal
    print("   ④ 区间里没有更浅的行：{}".format("✓" if ok4 else "✗ L{} 更浅 ⇒ 切穿了外层".format(shal[0])))
    if not ok4: bad += 1

    print()
    print("✅ 四条全过 —— 可以切。" if not bad else "❌ {} 条不过 —— 别切。".format(bad))
    return 1 if bad else 0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("--group", action="append", help="目标文件=名字1,名字2（声明级搬家）")
    ap.add_argument("--recv", default="", help="允许的接收者正则片段（默认任意）")
    ap.add_argument("--span", default=None, help="语句区间：<起行>:<止行>")
    a = ap.parse_args()
    if not a.span and not a.group:
        print("要么给 --group（声明级），要么给 --span（语句区间）"); sys.exit(2)
    if a.span:
        x, y = a.span.split(":")
        sys.exit(check_span(a.src, int(x), int(y)))

    sv = load_survey()
    P = pathlib.Path(a.src)
    L = P.read_text(encoding="utf-8", newline="").split("\n")
    C = sv.strip_strings_and_comments(L)
    D = []
    d = 0
    for c in C:
        D.append(d); d += c.count("{") - c.count("}")

    def span_of(name):
        want = name
        ks = [i for i, l in enumerate(L)
              if DECL_START.match(l.lstrip())
              and decl_name(l, with_recv=("." in want)) == want]
        if len(ks) != 1:
            return None, "找到 {} 个叫 {} 的声明（要恰好 1 个）".format(len(ks), name)
        k = ks[0]
        # ★ 把声明【前面的 KDoc/行注释】也算进区间 —— 不算的话会误报"两个声明之间夹着东西"
        while k > 0 and L[k-1].strip().startswith(("*/", "*", "/**", "///")):
            k -= 1
        b = sv.body_open(L, C, k if DECL_START.match(L[k].lstrip()) else ks[0])
        if b is None:
            pd = bd = 0
            e = k
            while e < len(L):
                pd += C[e].count("(") - C[e].count(")")
                bd += C[e].count("{") - C[e].count("}")
                if e > k and pd <= 0 and bd <= 0: break
                e += 1
            return (k, e, ks[0]), None
        dd, e = 0, b
        while e < len(L):
            dd += C[e].count("{") - C[e].count("}")
            if e >= b and dd <= 0: return (k, e, ks[0]), None
            e += 1
        return None, "{} 的括号没配平".format(name)

    bad = 0
    for g in a.group:
        dst, names = g.split("=", 1)
        names = [n.strip() for n in names.split(",") if n.strip()]
        print("── {} ← {}".format(dst, ", ".join(names)))
        spans = []
        for n in names:
            sp, err = span_of(n)
            if err:
                print("   ❌ {}：{}".format(n, err)); bad += 1; continue
            s, e, k = sp
            spans.append((s, e, n, k))
            # ① 区间里【恰好一个】声明开头 —— 且它就在声明行 k 上
            # ★ 只数【同一缩进】的兄弟声明 —— 不然函数体里的局部 val 会被数进来
            ind0 = len(L[k]) - len(L[k].lstrip())
            starts = [j for j in range(s, e + 1)
                      if DECL_START.match(L[j].lstrip())
                      and (len(L[j]) - len(L[j].lstrip())) == ind0]
            ok1 = (starts == [k])
            # ② 末行括号归零（回到声明【之前】的深度）
            base = D[k]
            ok2 = (D[e + 1] if e + 1 < len(D) else 0) == base
            # ③ 区间起点要么是声明行，要么是紧贴它的注释 —— 不许是别的东西的中段
            ind = len(L[k]) - len(L[k].lstrip())
            ok3 = (s == k) or L[s].strip().startswith(("/**", "///", "*", "//"))
            print("   L{:5d}–L{:5d}  {:>4} 行  {}   {} {} {}".format(
                s + 1, e + 1, e - s + 1, n,
                "①✓" if ok1 else "①✗区间里声明开头 {} 个（应为 1，在 L{}）".format(len(starts), k + 1),
                "②✓" if ok2 else "②✗末行括号没归零",
                "③✓" if ok3 else "③✗区间起点不是声明也不是注释"))
            if not ok1 or not ok2 or not ok3: bad += 1
        if spans:
            gaps = []
            for (s1, e1, n1, _), (s2, e2, n2, _) in zip(sorted(spans), sorted(spans)[1:]):
                if s2 > e1 + 1:
                    between = [L[j].strip() for j in range(e1 + 1, s2) if L[j].strip()]
                    if between:
                        gaps.append((e1 + 2, s2, between[0][:60]))
            if gaps:
                print("   ⚠️ 两个声明之间夹着别的东西（它们不是一个连续区间）：")
                for x, y, t in gaps:
                    print("        L{}–L{} 夹着：{}".format(x, y, t))
                bad += 1
            else:
                print("   ⇒ 组内首尾相接，是一个连续区间 ✓")
    print()
    if bad:
        print("❌ {} 条断言不过 —— 别搬。".format(bad)); sys.exit(1)
    print("✅ 四条结构断言全过 —— 可以搬。")

main()
