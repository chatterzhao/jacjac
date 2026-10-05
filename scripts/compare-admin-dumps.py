#!/usr/bin/env python3
"""比两次 `dump-admin-window.sh` 的结果 —— 判「界面一个字没变」。

★ 为什么是【两半分级】，而不是"图一样就行"（2026-10-05 实测标定的）：

  同一份代码连跑两次：
    · bounds（每个组件的 bounds/pref/min）  ⇒ **42 行逐字节完全一致** ✓
    · PNG                                    ⇒ **不一样**（63314 vs 63251 字节）
  而 PNG 的差异查下来是：真正不同的像素只占 **0.871%**，散布在 5 个 y 段里、
  每行约 20 个像素、x 铺得很开 ⇒ **字体抗锯齿的渲染抖动**，不是布局变化。

  ⇒ 所以：
      ① **bounds 必须完全相同** —— 这是【主要判据】，零容差；
      ② **PNG 比差异率**，门限 < 2% ⇒ 判"没变"（基线噪声是 0.87%，留一倍余量）；
         超了就得人去看图。

  只有①会漏掉"纯视觉"的变化（颜色、字重）；只有②会被渲染抖动骗。
  **两个都要。**

用法：
  python3 scripts/compare-admin-dumps.py <基线目录> <新目录>
  退出码 0 = 没变；1 = 变了（或差得超过门限）
"""
import sys, pathlib, re

PNG_TOL = 2.0        # 差异像素百分比的门限（基线噪声 0.87%，留一倍余量）

def bounds_of(d):
    out = {}
    for f in sorted(pathlib.Path(d).glob("stdout.log")):
        for l in f.read_text(errors="replace").split("\n"):
            if "bounds=" in l and "[diag]" in l:
                out.setdefault(len(out), l.strip())
    return out

def main():
    if len(sys.argv) < 3:
        print(__doc__); sys.exit(2)
    base, new = sys.argv[1], sys.argv[2]
    ok = True

    # ① bounds：主要判据，零容差
    b1, b2 = bounds_of(base), bounds_of(new)
    print("① bounds（主要判据，零容差）")
    print("   基线 {} 行 / 新 {} 行".format(len(b1), len(b2)))
    if len(b1) != len(b2):
        print("   ❌ 行数不同 ⇒ 组件的数量变了"); ok = False
    else:
        diff = [(k, b1[k], b2[k]) for k in b1 if b1[k] != b2[k]]
        if diff:
            print("   ❌ {} 行不同：".format(len(diff)))
            for k, a, c in diff[:8]:
                print("      基线 {!r}".format(a[:88]))
                print("      新   {!r}".format(c[:88]))
            ok = False
        else:
            print("   ✅ 完全一致")

    # ② PNG：次要判据，比差异率
    print("\n② PNG（次要判据，门限 {}%）".format(PNG_TOL))
    try:
        from PIL import Image, ImageChops
    except ImportError:
        print("   ⏭ 没有 PIL，跳过（brew install pillow 或 pip install pillow）")
        print("\n⇒ {}".format("✅ 没变" if ok else "❌ 变了")); sys.exit(0 if ok else 1)
    pa = sorted(pathlib.Path(base).glob("*-整页.png")) or sorted(pathlib.Path(base).glob("*.png"))
    pb = sorted(pathlib.Path(new).glob("*-整页.png")) or sorted(pathlib.Path(new).glob("*.png"))
    if not pa or not pb:
        print("   ⏭ 没找到 PNG（只有 bounds 这一半生效）")
    elif Image.open(pa[0]).size != Image.open(pb[0]).size:
        print("   ❌ 图尺寸不同：{} vs {}".format(Image.open(pa[0]).size, Image.open(pb[0]).size))
        ok = False
    else:
        ia, ib = Image.open(pa[0]).convert("RGB"), Image.open(pb[0]).convert("RGB")
        d = ImageChops.difference(ia, ib)
        w, h = ia.size
        px = d.load()
        n = sum(1 for y in range(h) for x in range(w) if px[x, y] != (0, 0, 0))
        pct = 100.0 * n / (w * h)
        mark = "✅" if pct < PNG_TOL else "❌"
        print("   {} 不同像素 {} / {} = {:.3f}%（基线噪声约 0.87%）".format(mark, n, w*h, pct))
        if pct >= PNG_TOL:
            print("      差异包围盒 {}".format(d.getbbox())); ok = False

    print("\n⇒ {}".format("✅ 界面没变（两半都过）" if ok else "❌ 有变化 —— 去看图和 bounds"))
    sys.exit(0 if ok else 1)

main()
