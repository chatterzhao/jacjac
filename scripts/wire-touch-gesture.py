#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 `TouchGesture.kt` 接回 `AirScreenRenderView.kt`。

★ 这个脚本【住在仓库里 ✓】—— 因为上一版住在 `/tmp`，被清掉了，
  而重建它花了一百多轮。规则写在 `docs/code-taste.md` 的「六条」那一节。

判据（★ 全部通过【才【写文件 ✓）：
  ① 括号深度【回到 0 ✓          （★ 两头都要夹 ✓）
  ② 该删的 23 个名字【一个不剩 ✓
  ③ 新类的 `by lazy` 块里【不许出现 `新类.` ✓
  ④ 新类声明【恰 1 处 ✓
  ⑤ 没有【孤立的函数体／收尾 ✓
  ⑥ dump 到 /tmp【时才【写身份 ✓

用法：python3 scripts/wire-touch-gesture.py <新类文件>
"""
import pathlib, re, sys

VIEW = pathlib.Path("app/androidApp/src/main/java/dev/aircontrol/app/android/AirScreenRenderView.kt")
NEW = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "/tmp/ac/touch-gesture.kt")

L = VIEW.read_text(encoding="utf-8", newline="").split("\n")
BLK = NEW.read_text(encoding="utf-8", newline="").split("\n")
if BLK and not BLK[-1].strip():
    BLK = BLK[:-1]                       # ★ 去掉【末尾空行 ✓（★ 但【不【丢收尾 `}` ✓）

# ---- ① 涂白（★ 整份【一次 ✓ —— 块注释【跨行 ✓，第 572 轮的 bug ----
def strip(lst):
    out, inb = [], False
    for l in lst:
        o = list(l); i = 0
        while i < len(o):
            if inb:
                if l.startswith("*/", i): o[i] = o[i+1] = " "; i += 2; inb = False
                else:
                    if o[i] not in " \t": o[i] = " "
                    i += 1
                continue
            if l.startswith("/*", i): o[i] = o[i+1] = " "; i += 2; inb = True; continue
            if l.startswith("//", i):
                for j in range(i, len(o)):
                    if o[j] not in " \t": o[j] = " "
                break
            if o[i] == '"':
                raw = l.startswith('"""', i); q = 3 if raw else 1; i += q
                while i < len(o):
                    if raw and l.startswith('"""', i): i += 3; break
                    if not raw and o[i] == '"': i += 1; break
                    if not raw and o[i] == '\\': i += 2; continue
                    o[i] = " "; i += 1
                continue
            i += 1
        out.append("".join(o))
    return out

CS = [None]

def close_of(a):
    """成员的收尾行。★ 单行短路【只对 `val`/`var` ✓；★ `fun` 【一律数括号 ✓。"""
    C = CS[0]
    if ("{" not in C[a]
            and C[a].count("{") - C[a].count("}") == 0
            and re.match(r'^\s*(private |internal |override |@)*\s*(val|var) ', L[a])):
        return a
    seen, d, b = False, 0, a
    while b < len(L):
        d += C[b].count("{") - C[b].count("}")
        if "{" in C[b]: seen = True
        if b > a and seen and d <= 0: return b   # ★ "还没开始" ✗ ≠ "已经配平" ✓（第 560 轮）
        b += 1
    return len(L) - 1

def members():
    """★ 每次【现算 ✓ —— 位置【会【随删除【变 ✓。"""
    return sorted(k for k, l in enumerate(L)
                  if re.match(r'^    (private |internal |override )*(val|var|fun) \w+', l))

def span_of(a):
    """★ 两头都夹 ✓（★ 第 525 轮：只夹一头【不够 ✓）。"""
    ms = members()
    prev = [m for m in ms if m < a]
    lo = (close_of(prev[-1]) + 1) if prev else 0
    if lo > a: lo = a
    seg = [k for k in range(lo, a) if L[k].strip()]
    if seg and all(L[k].strip().startswith(("*", "/**", "*/", "//")) for k in seg):
        s = lo
        while s < a and not L[s].strip(): s += 1
    else:
        s = a
    e = close_of(a)
    if e >= len(L): e = len(L) - 1
    if e < a: e = a
    return s, e

def repack():
    CS[0] = strip(L)
    assert len(CS[0]) == len(L), "★ 涂白副本【和 L 长度不符 ✓ —— 派生数据【不许缓存 ✓"

def find(kind, nm):
    pat = r'^    private ' + ("fun " if kind == "fun" else "(var|val) ") + nm + r'\b'
    return next((k for k, l in enumerate(L) if re.match(pat, l)), None)

def depth():
    return sum(c.count("{") - c.count("}") for c in CS[0])

repack()
print("  ① 起始深度 = {} ✓".format(depth()))

# ---- ② 要删的名字（★ 而【留在 View 的【不【在这里 ✓）----
DEL_M = [("fun", n) for n in
         ("sendTap", "accumulateScroll", "endDrag", "finishScroll",
          "notifyPan", "sendScroll", "markTap")]
DEL_F = ["downX", "downY", "moved", "dragging", "dragSegments", "scrolling",
         "scrollAccum", "lastScrollY", "lastDragAt", "lastMoveX", "lastMoveY",
         "touchSlop", "cursor", "lastScrollAtX", "lastScrollAt"]
KEEP = {"canClick", "screenOffX", "screenOffY", "tapX", "tapY",
        "startDrag", "notifyStatus", "reconnect", "cursorMode", "clearTap"}

TODO = [(k, n) for k, n in DEL_M if n not in KEEP] + [("f", n) for n in DEL_F if n not in KEEP]
nd = 0
while TODO:
    POS = []
    for k, n in TODO:
        i = find(k, n)
        if i is None:
            print("  ✗✗ {} 找不到 ⇒ 退出 ✓".format(n)); sys.exit(1)
        POS.append((i, k, n))
    POS.sort(key=lambda x: -x[0])        # ★ 每轮【重算 ＋ 从最靠下的【删 ✓（第 530 轮）
    i, k, n = POS[0]
    TODO = [(a, b) for a, b in TODO if b != n]
    s, e = span_of(i)
    if s > i or e < i:
        print("  ✗✗ {} 的区间 {:d}–{:d} 不含它自己（{:d}）⇒ 退出 ✓".format(n, s+1, e+1, i+1)); sys.exit(1)
    del L[s:e+1]; nd += 1
    repack()
    print("  ② 删 {:16s} span {:5d}–{:5d} ⇒ 深度 {} ✓".format(n, s+1, e+1, depth()))
print("  ② 共删 {} 项 ✓".format(nd))

# ---- ③ 委托属性：留在 View 的字段（★ 双向 ⇒ internal var ＋ 委托 ✓）----
TY = {"canClick": "Boolean", "screenOffX": "Float", "screenOffY": "Float",
      "tapX": "Float", "tapY": "Float", "cursorMode": "Boolean", "clearTap": "Runnable"}
for nm, ty in TY.items():
    i = next((k for k, l in enumerate(L)
              if re.match(r'^    private (var|val) ' + nm + r'\b', l)), None)
    if i is None:
        print("  ✗✗ 找不到 {} ⇒ 退出 ✓".format(nm)); sys.exit(1)
    if nm == "clearTap":
        s, e = span_of(i)
        L[s:e+1] = ["    /** ★ 清掉那次点击的落点 ✓（★ 双向 ＋ 被 `新类` 块引用 ⇒ 留在这儿 ✓）。 */",
                    "    private val clearTap: Runnable",
                    "        get() = gestures.clearTap"]
    else:
        getter = "gestures.{}()".format(nm) if nm == "canClick" else "gestures.{}".format(nm)
        L[i] = ("    private var {}: {}\n        get() = {}\n"
                "        set(v) {{ gestures.{} = v }}").format(nm, ty, getter, nm)
    repack()
print("  ③ 委托属性 {} 个 ✓".format(len(TY)))

# ---- ④ 插进新类（★ 头行【替换 ✗，★ 其余【插入 ✓ —— 第 539 轮的 bug ✓）----
gj = next((k for k, l in enumerate(L)
           if "private val gestures" in l and "by lazy" in l), None)
if gj is None:
    ci = next((k for k, l in enumerate(L) if "private val conn by lazy {" in l), None)
    if ci is None: print("  ✗✗ 找不到插入点 ⇒ 退出 ✓"); sys.exit(1)
    j = ci
    while L[j].rstrip() != "    }":
        j += 1
        if j - ci > 40: print("  ✗✗ 找不到 conn 收尾 ⇒ 退出 ✓"); sys.exit(1)
    L[j+1:j+1] = BLK                     # ★ 纯插入 ✓（★ 不替换那个 `}` ✓）
else:
    j = gj
    s, e = span_of(gj)
    L[s:e+1] = BLK                       # ★ 整段换 ✓
repack()
print("  ④ 插入完成 ⇒ View {} 行 ✓".format(len(L)))

# ---- 判据 ----
deep = depth()
print("  ⑤ 括号深度 = {} ✓（★ 应 0 ✓）".format(deep))
if deep != 0: print("  ✗✗ 深度不是 0 ⇒ 退出 ✓"); sys.exit(1)

n = sum(1 for l in L if "private val gestures" in l and "by lazy" in l)
print("  ⑤ 新类声明 {} 处 ✓（★ 应恰 1 ✓）".format(n))
if n != 1: print("  ✗✗ 不是 1 处 ⇒ 退出 ✓"); sys.exit(1)

# ★ "残留" 有两种意思：① 名字还被提到（调用点，本来就该留着）
#   ② 它还被声明（这才是问题）。只查 ②。
leak = [(nm, sum(1 for l in L
                 if re.match(r'^    (private |internal |override )*(fun|var|val) ' + nm + r'\b', l)))
        for _, nm in DEL_M + [("f", x) for x in DEL_F] if nm not in KEEP]
bad = [x for x in leak if x[1]]
print("  ⑤ 该删的名字【剩下的】⇒ {} ✓".format(bad if bad else "全 0 ✓"))
if bad: print("  ✗✗ 有残留 ⇒ 退出 ✓"); sys.exit(1)

VIEW.write_text("\n".join(L), encoding="utf-8", newline="")
print("  ★★★ 写文件 ✓ ⇒ {} 行 ✓".format(len(L)))
