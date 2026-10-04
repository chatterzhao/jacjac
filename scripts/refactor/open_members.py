#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
★ 按【名字】把某个类的私有成员放开成 internal ✓ —— ★【不靠正则猜"声明长什么样"】✗✓。

## 为什么必须有它 ✗✓（2026-10-04 立 ✓，被 daemon 的第一刀逼出来 ✓）
  上一版的正则要求"同一行里有 `private fun xxx`"✗ —— 而 daemon 的扩展有两种形状 ✓：
    ① `    private suspend fun Receiver.name() {`             ← 同行 ✓
    ② `    internal suspend fun Receiver.checkChannelCredential(`   ← ★ 名字在多行签名的下一行 ✗
  ⇒ ② 被整批漏掉 ✓ ⇒ 放开 119 个之后【还差 70 个】✓✓

## 做法 ✓
  从【编译日志】取缺失的名字 ✓ ⇒ 在【类的范围内】逐行找"这一行声明了这个名字" ✓：
    · `(val|var|fun|const val) <名字>` ✓
    · `(val|var|fun) <接收者>.<名字>` ✓
    · ★ 多行签名：`... fun <接收者>.<名字>(` 换行 ⇒ 名字还在【那一行】✓（只是签名没闭合 ✓）
  ⇒ 找到就把行首的 `private ` 换成 `internal ` ✓（只动可见性 ✓，行为一字不改 ✓）
"""
import pathlib
import re
import sys


def open_members(path: str, cls: str, names: list[str], verbose: bool = True) -> int:
    p = pathlib.Path(path)
    L = p.read_text(encoding="utf-8", newline="").split("\n")
    ci = next((k for k, l in enumerate(L)
               if re.match(r'^(?:internal |private )?(?:class|object) %s\b' % re.escape(cls), l)), None)
    if ci is None:
        # 没有类 ⇒ 全文件范围 ✓（文件级常量 ✓）
        lo, hi = 0, len(L)
    else:
        hi = ci + 1
        while hi < len(L):
            s = L[hi]
            if s and not s.startswith((" ", "\t", "}")) and re.match(
                    r'^(?:@\w+\s+)?(?:internal |private |public )*(class|object|fun|val|var|const val|data class|enum class)', s):
                break
            hi += 1
        lo = ci
    done, miss = [], []
    for nm in names:
        pat = re.compile(r'^\s*(?:@\w+\s+)*(?:private|internal|protected)?\s*(?:suspend\s+|tailrec\s+|override\s+)*'
                         r'(?:val|var|fun|const val)\s+(?:[\w<>,.* ]+\.)?' + re.escape(nm) + r'\b')
        hit = next((k for k in range(lo, hi) if pat.match(L[k])), None)
        if hit is None:
            # ★★ 还要查【文件级】✗✓（2026-10-05 补 ✓，被 `toWire` 与两个常量逮到 ✓）：
            #   类内的 `private` 与文件级的 `private` 是【两个不同的范围】✓，
            #   而搬到顶层的函数【两边都可能用到】✓。
            hit = next((k for k in range(0, len(L)) if pat.match(L[k])), None)
            if hit is not None:
                scope = "file"
            else:
                miss.append(nm)
                continue
        else:
            scope = "class"
        if verbose and scope == "file":
            print(f"     · {nm} 在【文件级】✓（第 {hit+1} 行 ✓）")
        if "private " in L[hit]:
            ind = L[hit][:len(L[hit]) - len(L[hit].lstrip())]
            L[hit] = ind + L[hit].strip().replace("private ", "internal ", 1)
            done.append(nm)
        else:
            done.append(nm + "(已可见)")
    p.write_text("\n".join(L), encoding="utf-8", newline="")
    if verbose:
        print(f"  ✓ 放开 {len(done)} 个 ✓")
        if miss:
            print(f"  ⚠️ 没找到（要看是不是别的形状 ✓）：{', '.join(miss[:12])}")
    return len(miss)


def add_nested_imports(log_path: str, target: str, cls_file: str) -> int:
    """★ 把【被搬到顶层的代码】用到、但属于【原类嵌套类型】的名字补成 import ✗✓。

    ## 为什么要有它 ✗✓（2026-10-05 立 ✓，被 `CredKind` 逮到 ✓）
      `internal enum class CredKind` 声明在 `DaemonServer` 【里面】✓ ⇒
      搬到顶层后 `CredKind` 变成 `Unresolved reference` ✗ ——
      ★ 而它【不是可见性问题】✗（嵌套类型只要你 import 就能用 ✓）。
      ⇒ 正解：给【目标文件】加一条 `import <包>.<类>.<名字>` ✓。
      ★ 这和 §10.9 那三类是【同一族】✗：搬出去会丢【类作用域里的东西】✓。
    """
    log = pathlib.Path(log_path).read_text(encoding="utf-8", errors="replace")
    names = set(re.findall(r"Unresolved reference '([A-Za-z_]\w*)'", log))
    if not names:
        return 0
    src = pathlib.Path(cls_file).read_text(encoding="utf-8", newline="").split("\n")
    pkg = next((l.split()[1] for l in src if l.startswith("package ")), None)
    if pkg is None:
        print("  ⚠️ 找不到 package ⇒ 跳过 ✓")
        return 0
    # 类里声明的嵌套类型（枚举/类/对象 ✓）
    nested = {}
    for k, l in enumerate(src):
        # ★ 修饰符要【认全】✗✓（2026-10-05 补 ✓，被 `open class CGPoint` 逮到 ✓）：
        #   原来只认 `internal|private|public` ✗ ⇒ ★ `open class CGPoint : Structure()`
        #   【扫不到】✗ ⇒ 于是它报"嵌套类型 import 补了 0 条"✓，
        #   而真正缺的就是它 ✓✓ —— ★ 和 `move_ext.py` 那个 `override` 是【同一个根因】✓。
        m = re.match(r'^\s{2,8}(?:(?:internal|private|protected|public|open|final|abstract|sealed|data|enum|annotation|value|inner)\s+)*'
                     r'(class|object|interface)\s+([A-Za-z_]\w*)', l)
        if m:
            nested[m.group(2)] = m.group(1)
    dst = pathlib.Path(target)
    L = dst.read_text(encoding="utf-8", newline="").split("\n")
    added = []
    for nm in sorted(names):
        if nm not in nested:
            continue
        imp = f"import {pkg}.{CLS_GLOBAL}.{nm}"
        if imp in L:
            continue
        # ★★ 没有 import 时【不能静默跳过】✗✓（2026-10-05 修 ✓，被 `InjectionProbe.kt` 逮到 ✓）：
        #   原来的写法是 `if last is None: continue` ✗ ⇒ ★【文件里一条 import 都没有时
        #   它就什么都不做，而且不报错】✗✓。
        #   ★ 而那个场景【一定会出现】✗：`prune_imports` 先把没用的剪光 ✓
        #   ⇒ 于是"补嵌套 import"和"剪 import"【撞在一起就【双双静默】】✓✓。
        #   ⇒ 正解：没有 import 锚点 ⇒ ★【插在 `package` 之后】✗（新文件的标准位置 ✓）。
        last = max((k for k, l in enumerate(L) if l.startswith("import ")), default=None)
        if last is None:
            pk = next((k for k, l in enumerate(L) if l.startswith("package ")), 0)
            L[pk + 1:pk + 1] = ["", imp]
        else:
            L[last + 1:last + 1] = [imp]
        added.append(nm)
    if added:
        dst.write_text("\n".join(L), encoding="utf-8", newline="")
    print(f"  ✓ 嵌套类型 import 补了 {len(added)} 条 ✓：{', '.join(added) if added else '（无 ✓）'}")
    return 0


CLS_GLOBAL = ""


if __name__ == "__main__":
    log = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8", errors="replace")
    # ★ 从 `Cannot access 'val hostInput: HostInput'` 里要取【关键字后面那个】✗✓
    #   （2026-10-05 修 ✓ —— 上一版取"最后一个标识符"✗ ⇒ 取成了【类型】HostInput／Long ✓）
    names = set(re.findall(r"Unresolved reference '([A-Za-z_]\w*)'", log))
    # ★ 还要认 `suspend fun` 前缀 ✗✓（2026-10-05 补 ✓，被 `pushAcpWire` 逮到 ✓）
    names |= set(re.findall(r"Cannot access '(?:suspend )?(?:val|var|fun|class|object)\s+(?:[\w<>,.* ]+\.)?([A-Za-z_]\w*)", log))
    names |= set(re.findall(r"Cannot access '(?:suspend )?(?:val|var|fun)\s+[\w<>,.* ]*\.([A-Za-z_]\w*)", log))
    names = sorted(names)
    # ★ 顺序要紧 ✗✓：先把类名设好（下面拼 import 要用 ✓），再补嵌套类型 import ✓
    CLS_GLOBAL = sys.argv[3] if len(sys.argv) > 3 else ""
    # ★ 先补"嵌套类型 ⇒ import"✓（★ 它和"放开可见性"是【两件事】✗✓）
    if len(sys.argv) > 4:
        add_nested_imports(sys.argv[1], sys.argv[4], sys.argv[2])
    print(f"  日志里的名字 {len(names)} 个 ✓: {', '.join(names[:14])}…" if len(names) > 14 else f"  名字: {names}")
    sys.exit(0 if open_members(sys.argv[2], sys.argv[3], names) == 0 else 1)
