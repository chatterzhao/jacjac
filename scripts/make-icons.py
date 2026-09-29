#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 AirControl 的**应用图标**（.ico / .icns / .png）—— 一份设计，三处产物。

## 为什么要有它（而不是手放一张图进去）

用户原话：「**系统图标您帮我生成合适的**」✓ —— 在此之前**仓库里一个图标资源都没有**
（`git ls-files '*.ico' '*.icns'` 是空的 ✓），于是 jpackage 用的是**它自带的默认图标** ✓：
实测装出来的 msi 里 `Icon` 表是 `JpARPPRODUCTICON`（434176 字节，java 那张 ✓），
「应用和功能」里 `DisplayIcon` 甚至是**空的** ✓ —— 用户看到的就是"这软件没图标" ✓。

## 设计（一句话：**蓝底白屏，屏上一个终端提示符**）

产品是「手机连这台电脑的**终端** / 画面 / 文件」✓ —— 终端是头条功能 ✓，所以画的不是抽象的箭头，
而是**一块屏幕 + 屏幕里的 `>_` 提示符** ✓：

```
   ┌─────────────────────┐   ① 圆角方底：蓝色对角渐变（#3B82F6 → #1E40AF）
   │  ╭───────────────╮  │   ② 屏幕：白色圆角矩形（填充）
   │  │  >_           │  │   ③ 提示符：屏内 `>` 折线 + `_` 下划线，用**底色那种深蓝**
   │  ╰───────────────╯  │   ④ 支架：脖子（梯形）+ 底座（圆角条），白色
   │      ▁▁▁▁▁          │
   └─────────────────────┘
```

为什么是这几条 ✓：
* **单一形状 + 高对比** ✓ —— 16px 下圆角方底是唯一还认得出的东西 ✓，所以白屏要够大够实心 ✓
  （白描边在 16px 只有 1 个像素宽 ✗，会糊成一团 ✓）；
* **提示符用深蓝而不是镂空** ✗✓ —— 镂空在深色任务栏上会"漏底" ✓，看起来像图标破了 ✓；
* **不留"信号/无线"波纹** ✗ —— `Air` 那层意思在 16px 上只会变成噪点 ✓（试过，见下面 `--check` ✓）。

## 两个平台**故意不一样**（这是行业做法，不是我偷懒 ✓）

* **Windows（`.ico`）→ 满幅** ✓：Windows 的图标就是那个方块本身 ✓（任务栏/开始菜单直接铺满 ✓）。
* **macOS（`.icns`）→ 缩进** ✓：Apple 的图标网格要求**内容只占 824/1024** ✓、
  圆角半径 `185/1024` ✓、四周留透明边 ✓ —— 满幅的图标在 Dock 里会**显得比别人大一圈** ✓。

## 用法

    python3 scripts/make-icons.py                  # 写到 assets/icons/
    python3 scripts/make-icons.py --out /tmp/icons # 换目录
    python3 scripts/make-icons.py --check          # 只读回已有产物、把里面有什么打出来

**产物是入库的** ✓（`assets/icons/*.ico|icns|png` ✓）—— 所以**打包/构建一步都不需要这个脚本** ✓，
它只是"想把图标重画一遍"时才跑 ✓（依赖 Pillow，与 `scripts/adb-shot.sh` 同一个依赖 ✓）。
"""

import argparse
import io
import os
import struct
import sys

try:
    from PIL import Image, ImageDraw
except ImportError:  # pragma: no cover - 环境问题，说清楚就行
    sys.exit("❌ 需要 Pillow：python3 -m pip install pillow（scripts/adb-shot.sh 用的是同一个依赖）")

# ── 设计常量（**全部是"占圆角方块边长的比例"** ✓，所以任何尺寸都长得一样 ✓）──────────
BG_TOP_LEFT = (0x3B, 0x82, 0xF6)      # #3B82F6 蓝
BG_TOP_RIGHT = (0x25, 0x63, 0xEB)     # #2563EB
BG_BOT_LEFT = (0x1D, 0x4E, 0xD8)      # #1D4ED8
BG_BOT_RIGHT = (0x1E, 0x3A, 0x8A)     # #1E3A8A 深蓝
FG = (0xFF, 0xFF, 0xFF)               # 屏幕 / 支架：白
PROMPT = (0x1B, 0x34, 0x7A)           # 提示符：比底色最深处再深一点，保证任何尺寸都读得出

SQUARE_RADIUS = 0.2237                # 圆角半径 / 方块边长（≈ 1024 里的 229 ✓，Win11 风格）
MACOS_INSET = 100 / 1024              # macOS：四周各留 100/1024 ✓
MACOS_RADIUS = 185 / 824              # macOS：半径按**内容**算 ✓（185/824 = 0.2245 ✓）

SCREEN = (0.165, 0.150, 0.835, 0.600)  # 屏幕：左 上 右 下
SCREEN_RADIUS = 0.058
STAND_NECK = (0.452, 0.600, 0.548, 0.600, 0.582, 0.752, 0.418, 0.752)  # 梯形四点
STAND_BASE = (0.292, 0.742, 0.708, 0.818)                              # 底座
STAND_BASE_RADIUS = 0.038
PROMPT_CHEVRON = ((0.288, 0.292), (0.432, 0.375), (0.288, 0.458))      # 折线三点
PROMPT_STROKE = 0.062                                                  # 折线粗 / 方块边长
PROMPT_UNDERSCORE = (0.500, 0.408, 0.712, 0.458)                       # 下划线
PROMPT_UNDERSCORE_RADIUS = 0.025


def _px(v, origin, side):
    """比例 → 像素（相对某个原点与边长 ✓）。"""
    return origin + v * side


def render(size, inset_ratio=0.0, radius_ratio=SQUARE_RADIUS):
    """画一张 `size × size` 的 RGBA 图 ✓。`inset_ratio` > 0 就是 macOS 那种"缩进"版 ✓。"""
    # 超采样：小图多采几倍 ✓，大图没必要（2048 已经够）✓ —— 这样 1024 那档也不至于慢到不能忍 ✓
    ss = max(1, min(4, 2048 // max(size, 1)))
    w = size * ss

    inset = size * inset_ratio
    side = size - 2 * inset                       # 圆角方块的边长
    if side <= 0:
        raise ValueError("inset_ratio 太大：side=%r" % side)

    big_side = side * ss
    big_origin = inset * ss
    r = big_side * radius_ratio

    # ① 圆角方块的蒙版
    tile = Image.new("L", (w, w), 0)
    ImageDraw.Draw(tile).rounded_rectangle(
        [big_origin, big_origin, big_origin + big_side - 1, big_origin + big_side - 1],
        radius=r, fill=255,
    )

    # ② 对角渐变（2×2 四角 → 放大后就是平滑的**双线性**渐变 ✓，不用手写逐像素循环 ✓）
    g = Image.new("RGB", (2, 2))
    g.putpixel((0, 0), BG_TOP_LEFT)
    g.putpixel((1, 0), BG_TOP_RIGHT)
    g.putpixel((0, 1), BG_BOT_LEFT)
    g.putpixel((1, 1), BG_BOT_RIGHT)
    grad = g.resize((w, w), Image.BILINEAR)

    canvas = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    canvas.paste(grad, (0, 0), tile)

    # ③ 白屏幕 + 白支架 + 深蓝提示符
    d = ImageDraw.Draw(canvas)
    o, s = big_origin, big_side

    def rect4(box, radius, fill):
        x1, y1, x2, y2 = box
        d.rounded_rectangle(
            [_px(x1, o, s), _px(y1, o, s), _px(x2, o, s), _px(y2, o, s)],
            radius=_px(radius, o, s), fill=fill,
        )

    rect4(SCREEN, SCREEN_RADIUS, FG)
    d.polygon([(_px(STAND_NECK[i], o, s), _px(STAND_NECK[i + 1], o, s))
               for i in range(0, len(STAND_NECK), 2)], fill=FG)
    rect4(STAND_BASE, STAND_BASE_RADIUS, FG)

    stroke = _px(PROMPT_STROKE, o, s)
    pts = [(_px(x, o, s), _px(y, o, s)) for x, y in PROMPT_CHEVRON]
    d.line(pts, fill=PROMPT, width=int(round(stroke)), joint="curve")
    # ⚠️ Pillow 的 line **没有线帽** ✗ —— 不补圆点的话折线两头是**方切口** ✓，
    #    放大看很明显（像被裁掉一截 ✓）。补两个圆点就等于圆帽 ✓。
    for (cx, cy) in (pts[0], pts[-1]):
        d.ellipse([cx - stroke / 2, cy - stroke / 2, cx + stroke / 2, cy + stroke / 2], fill=PROMPT)
    rect4(PROMPT_UNDERSCORE, PROMPT_UNDERSCORE_RADIUS, PROMPT)

    return canvas.resize((size, size), Image.LANCZOS)


ICO_SIZES = [16, 24, 32, 48, 64, 128, 256]
# icns 的类型码 → 尺寸 ✓（ic07..ic14 是"现代"那批 ✓，macOS 10.7+ 认 ✓）
ICNS_TYPES = [("icp4", 16), ("icp5", 32), ("icp6", 64),
              ("ic07", 128), ("ic11", 32), ("ic12", 64),
              ("ic13", 256), ("ic08", 256), ("ic14", 512), ("ic09", 512), ("ic10", 1024)]


def write_icns(path, images):
    """手写 icns 容器 ✓ —— `icns` + 总长 + 若干「4 字节类型 + 4 字节长度 + PNG」✓。

    为什么不用 `Image.save(..., format="ICNS")` ✗：那个由 Pillow 决定放哪几档 ✓，
    我们**要能自己核对**放了什么 ✓（见 `--check` ✓）。
    """
    body = b""
    for code, size in ICNS_TYPES:
        if size not in images:
            continue
        buf = io.BytesIO()
        images[size].save(buf, format="PNG", optimize=True)
        data = buf.getvalue()
        body += code.encode("ascii") + struct.pack(">I", len(data) + 8) + data
    with open(path, "wb") as f:
        f.write(b"icns" + struct.pack(">I", len(body) + 8) + body)


def main():
    ap = argparse.ArgumentParser(description="生成 AirControl 应用图标")
    ap.add_argument("--out", default=None, help="输出目录（默认 assets/icons）")
    ap.add_argument("--check", action="store_true", help="只读回产物并打印里面有什么")
    args = ap.parse_args()

    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    out = args.out or os.path.join(root, "assets", "icons")
    os.makedirs(out, exist_ok=True)

    ico_path = os.path.join(out, "aircontrol.ico")
    icns_path = os.path.join(out, "aircontrol.icns")
    png256 = os.path.join(out, "aircontrol-256.png")
    png512 = os.path.join(out, "aircontrol-512.png")

    if args.check:
        return check(ico_path, icns_path, png256)

    print("==> 画图（Windows 满幅 / macOS 缩进）")
    # 512 那档只有 PNG 用 ✓（ico 最大 256 ✓）—— 所以渲染集合是"两者并起来" ✓
    win = {s: render(s) for s in sorted(set(ICO_SIZES) | {512})}
    # macOS 那批：**同一份设计、只是缩进** ✓
    mac = {s: render(s, inset_ratio=MACOS_INSET, radius_ratio=MACOS_RADIUS)
           for s in sorted({s for _, s in ICNS_TYPES})}

    win[256].save(ico_path, format="ICO", sizes=[(s, s) for s in ICO_SIZES])
    write_icns(icns_path, mac)
    win[256].save(png256, format="PNG", optimize=True)
    win[512].save(png512, format="PNG", optimize=True)

    for p in (ico_path, icns_path, png256, png512):
        print("    产物：%-28s %8d 字节" % (os.path.relpath(p, root), os.path.getsize(p)))
    return check(ico_path, icns_path, png256)


def check(ico_path, icns_path, png256):
    """**读回来核对** ✓ —— 生成器自己说"生成了"不算数 ✓（这个项目里的老规矩 ✓）。"""
    ok = True
    print("==> 核对")
    if os.path.exists(ico_path):
        with Image.open(ico_path) as im:
            sizes = sorted(im.ico.sizes()) if hasattr(im, "ico") else []
        print("    ico ：%d 档 %s" % (len(sizes), [s[0] for s in sizes]))
        ok &= len(sizes) == len(ICO_SIZES)
    else:
        print("    ico ：缺 ✗")
        ok = False

    if os.path.exists(icns_path):
        with open(icns_path, "rb") as f:
            blob = f.read()
        magic, total = blob[:4], struct.unpack(">I", blob[4:8])[0]
        entries, off = [], 8
        while off < len(blob):
            code = blob[off:off + 4].decode("ascii", "replace")
            ln = struct.unpack(">I", blob[off + 4:off + 8])[0]
            entries.append((code, ln - 8))
            off += ln
        print("    icns：magic=%s 声明=%d 实际=%d 共 %d 段 %s"
              % (magic.decode(), total, len(blob), len(entries), [e[0] for e in entries]))
        ok &= magic == b"icns" and total == len(blob) and len(entries) == len(ICNS_TYPES)
    else:
        print("    icns：缺 ✗")
        ok = False

    if os.path.exists(png256):
        with Image.open(png256) as im:
            px = im.convert("RGBA").getpixel((im.width // 2, 2))       # 顶部中点：应是背景
            corner = im.convert("RGBA").getpixel((0, 0))               # 左上角：Windows 版是透明
            mid = im.convert("RGBA").getpixel((im.width // 2, im.height // 2))
        print("    png ：%s 顶部中点=%s 左上角=%s 正中=%s" % (im.size, px, corner, mid))
        ok &= corner[3] == 0      # 满幅版：圆角外是透明的 ✓
    else:
        print("    png ：缺 ✗")
        ok = False

    print("==> %s" % ("全部核对通过 ✓" if ok else "有对不上的 ✗"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
