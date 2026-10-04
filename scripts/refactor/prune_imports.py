#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
剪掉搬过来的 import 里【正文根本没用到的】那些 ✓。

★ 为什么需要它 ✗✓：
  搬家时为了图省事把 ConsolePage.kt 的 **110 条 import 全搬了过来** ✓，
  而目标文件只用得到其中十几条 ✓ ⇒ 剩下 90 多条是**纯噪音** ✗
  —— 那正是用户说的「乱写成屎山」✓。
  ⚠️ Kotlin 编译器**默认不报 unused import** ✗ ⇒ 这个判据得自己出 ✓。

★ 判据（保守 ✓，宁可不删也不删错 ✗）：
  取 import 的**简单名**（最后一段 ✓），若它在**正文里一次都没出现** ⇒ 删 ✓。
  出现过的**一律留下** ✓（哪怕其实是同一个包里的另一个符号 ✓）。
"""
import pathlib
import re
import sys

TARGET = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else
                      "app/shared/src/commonMain/kotlin/dev/aircontrol/app/page/TerminalPane.kt")

lines = TARGET.read_text(encoding="utf-8", newline="").split("\n")

imp_idx = [i for i, l in enumerate(lines) if l.startswith("import ")]
if not imp_idx:
    sys.exit("✗ 这个文件没有 import —— 别乱跑")

body = "\n".join(l for i, l in enumerate(lines) if i not in set(imp_idx))

kept, dropped = [], []
for i in imp_idx:
    raw = lines[i].strip()
    path = raw[len("import "):].strip()
    # 支持 `import a.b.C` 与 `import a.b.C as D` ✓
    alias = None
    if " as " in path:
        path, alias = path.split(" as ", 1)
        path, alias = path.strip(), alias.strip()
    simple = alias or path.rsplit(".", 1)[-1]

    # 通配 import 一律留着 ✓（判断不了 ✗）
    if simple == "*":
        kept.append(lines[i]); continue

    # ★ 保守判据：正文里出现过这个名字（按词边界 ✓）就留 ✓
    if re.search(r"\b" + re.escape(simple) + r"\b", body):
        kept.append(lines[i])
    else:
        dropped.append(raw)

# 重建：原位置替换成保留下来的那些 ✓
out, k = [], 0
for i, l in enumerate(lines):
    if i in set(imp_idx):
        if k < len(kept):
            out.append(kept[k]); k += 1
    else:
        out.append(l)
TARGET.write_text("\n".join(out), encoding="utf-8", newline="")

print(f"  ✓ 原来 {len(imp_idx)} 条 import ⇒ 留 {len(kept)} 条，剪掉 {len(dropped)} 条 ✓")
if dropped:
    print("  ── 剪掉的（前 12 条 ✓）:")
    for d in dropped[:12]:
        print(f"     - {d}")
    if len(dropped) > 12:
        print(f"     … 还有 {len(dropped)-12} 条 ✓")
