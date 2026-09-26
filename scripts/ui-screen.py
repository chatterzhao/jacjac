#!/usr/bin/env python3
"""把"打开屏幕区"这件事**做成不会做错的动作**。

2026-09-26 加。动机：同一个错误连着三轮 ✗ ——
我在 shell 里用 `awk` 挑"4~5 格的那一行"当视图行 ✓，
**而面板没开的时候，App 的键行恰好就是 5 格** ✗ ⇒ 于是点了个键、
屏幕区当然没开 ✗（round 349 / 351 / 352 三次）。

⇒ 修法不是"下次小心点"，而是**让错误做不出来** ✓：
  1. **先确保面板真的开着** ✓ —— 点完顶栏那一格后**重新 dump 并断言行数变多** ✗，
     没变多就直接报 `PANEL_NOT_OPEN` 并退出（不再往下点 ✗）；
  2. **挑视图行时排除键行区间** ✓ —— 键行永远在屏幕底部（`y > 1900`）✗，
     视图行在面板里（`y < 1900`）✓；
  3. **每一步都打印出来** ✓（排数变化、选中哪一行、有几格、点了哪个坐标 ✓），
     这样"它到底做了什么"是可复查的 ✓。

用法：
    python3 scripts/ui-screen.py            # 确保面板开着，然后点【视图】行的第 2 格（屏幕）
    python3 scripts/ui-screen.py status     # 只报告状态，不动手
"""
import os
import re
import subprocess
import sys
import time

ADB = os.environ.get(
    "ADB", "/opt/homebrew/share/android-commandlinetools/platform-tools/adb"
)
DEVNULL = subprocess.DEVNULL
KEYROW_Y = 1200  # 控制面板的行在 y≈600~1100（反复实测）；1500 会抓到屏幕区上方那条提示（y~1437）
# 控制面板各行所在的 y 带；选中的行必须落在这里。
# ⚠️ **2026-09-26 收窄 1250 -> 950**：原来 1250 太宽，屏幕区打开时它的键行会上移到 y≈1042~1540，
# 其中 y~1070 那行【5 格】会被当成视图行，于是"面板明明关着、工具却说开着"
#（close 因此三次都关不掉 = CLOSE_FAILED）。实测真视图行在 y≈601，收到 950 足够。
PANEL_BAND = (400, 950)


def dump():
    subprocess.run(
        [ADB, "shell", "uiautomator", "dump", "/sdcard/uiscreen.xml"],
        stdout=DEVNULL, stderr=DEVNULL,
    )
    return subprocess.run(
        [ADB, "shell", "cat", "/sdcard/uiscreen.xml"],
        capture_output=True, text=True,
    ).stdout


def press(x, y):
    subprocess.run(
        [ADB, "shell", "input", "swipe", str(x), str(y), str(x), str(y), "150"],
        stdout=DEVNULL, stderr=DEVNULL,
    )


def cells(xml):
    out = []
    for n in re.findall(r"<node[^>]*>", xml):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if not b:
            continue
        x1, y1, x2, y2 = map(int, b.groups())
        w, h = x2 - x1, y2 - y1
        if 60 <= w <= 300 and 40 <= h <= 140 and 120 <= y1 <= 2300 and x1 >= 20:
            out.append((y1, (x1 + x2) // 2, (y1 + y2) // 2))
    out.sort()
    grouped = []
    for y1, cx, cy in out:
        if grouped and abs(grouped[-1][0][0] - y1) <= 25:
            grouped[-1].append((y1, cx, cy))
        else:
            grouped.append([(y1, cx, cy)])
    return grouped


TOOLBAR_MAX_CX = 400  # 工具栏第 2 格在 x≈244；对话框按钮在 450/945


def toolbar_cell(groups):
    """顶栏那一行：靠上、有 2 格、**且第 2 格靠左**。

    取第 2 格（「… 控制」）—— 第 1 格是 ☰（会话抽屉，是模态，点了会盖住一切）。

    ⚠️ **为什么必须判 `cx < TOOLBAR_MAX_CX`**（2026-09-26 加）：我原来只判"靠上、≥2 格"，
    结果**抓到了对话框那一行** ✗ —— 对话框也是"靠上的 2 格行"，而它的按钮在 x≈450/945。
    实测（round 353）：抓错之后点下去，排数 `7 -> 5`，是**把对话框点掉**了，
    面板压根没开 ⇒ 后面全落空。工具栏与对话框靠 x 一眼可分 ⇒ 就用 x 判。
    """
    for g in groups:
        if g[0][0] < 700 and len(g) >= 2 and g[1][1] < TOOLBAR_MAX_CX:
            return g[1]
    return None


def blocking_dialog(groups):
    """有没有【挡路的模态】，并返回**它的关闭按钮那一行**。

    ⚠️⚠️ **2026-09-26 重写**：老判据是"靠上的 2 格行，且第 2 格不靠左"——
    它靠【形状】认模态，结果吃了大亏：

    * 它网住了 `row4 = [(125,272), (990,292)]` —— 那其实是**设置面板里的
      「连接服务端 / 已记录 1 台」那一行 + 右边那颗【展开】按钮**；
    * 于是它每次按的都是 **【展开】**（`(990,292)`），**什么也关不掉**；
    * 而【关闭】在**上面一行** `(982,147)` —— 差 145 像素，就从没被按到过；
    * 按不掉 → 报 `DIALOG_STILL_THERE` → 停手。而更早的版本用 `BACK` 去关，
      那会把整个 App 退到后台（设置面板是**整屏页**，不是浮层）。

    ⇒ 现在改成**按特征认**（实测出来的）：
      **右上角那颗【关闭】＝ 单格、`x > 900`、`y < 200`**。
    实测：`(982,147)` 就是它（裁图放大确认过 ✓）。
    """
    for g in groups:
        if len(g) != 1:
            continue
        _, x, y = g[0]          # cells() 存的是 (序号, cx, cy) 三元组
        if x > 900 and y < 200:
            return g
    return None


def view_row(groups):
    """视图行：4~5 格、且**落在控制面板的 y 带里**。

    ⚠️ 为什么要加"面板带"（2026-09-26 修）：原来只判 `y < 1500` ✗，
    结果在实跑里抓到了 `row4`（5 格、`y~1437`）—— 那是**屏幕区上方那条提示**，
    不是视图行 ✗ ⇒ 点下去屏幕通道压根没建（日志里没有 `/screen attach` ✓ 才发现 ✓）。
    实测：**控制面板的行在 `y≈600~1100`** ✓ ⇒ 用 `PANEL_BAND` 卡住，选错就返回 None。
    """
    for i, g in enumerate(groups, 1):
        y = g[0][0]
        if 4 <= len(g) <= 5 and PANEL_BAND[0] <= y <= PANEL_BAND[1]:
            return i, g
    return None, None


def report(groups):
    print("  排数 = %d" % len(groups))
    for i, g in enumerate(groups, 1):
        tag = "  <-键行区间" if g[0][0] >= KEYROW_Y else ""
        print("    row%d y~%d: %s%s" % (
            i, g[0][0], " ".join("(%d,%d)" % (cx, cy) for _, cx, cy in g), tag))


def ensure_foreground(tag=""):
    """确保本 App 在前台（2026-09-26 加）。

    为什么需要：`排数 = 0` 有两种完全不同的原因 ——
      ① 页面正在重建；② **App 根本不在前台**。
    实测：`[1.5]` 原来用 `BACK` 关那个"挡路模态"，而 **BACK 直接把 App 退到了后台**
    （前台变成 `com.android.quicksearchbox/.SearchActivity`），
    于是屏幕上没有顶栏可找 —— 而报错却是"找不到顶栏那一格"，让人以为是布局问题。

    ⇒ 凡是要看界面之前、或动过 BACK 之后，都调它一次。
    """
    out = subprocess.run([ADB, "shell", "dumpsys", "activity", "activities"],
                         capture_output=True, text=True).stdout
    m = re.search(r"topResumedActivity.*?\s(\S+/\S+)", out)
    top = m.group(1) if m else "?"
    if "dev.aircontrol.app" in top:
        return True
    print("      [%s] 前台是 %s -> 拉起本 App" % (tag, top))
    subprocess.run([ADB, "shell", "monkey", "-p", "dev.aircontrol.app",
                    "-c", "android.intent.category.LAUNCHER", "1"],
                   stdout=DEVNULL, stderr=DEVNULL)
    time.sleep(6)
    return False


def main():
    status_only = len(sys.argv) > 1 and sys.argv[1] == "status"
    g = cells(dump())
    # ⚠️⚠️ **前台断言**（2026-09-26 加 ✓）：`排数 = 0` 有两种完全不同的原因 ✗ ——
    #   ① 页面正在重建 ✓；② **App 根本不在前台** ✓（实测：某次 BACK 把它退到了后台，
    #      前台变成 `com.android.quicksearchbox/.SearchActivity`，于是屏幕上没有顶栏可找 ✗）。
    # 原来这里直接报"找不到顶栏那一格"✗ ⇒ 让人以为是布局问题 ✗。
    # 现在：**先看一眼前台是谁** ✓ —— 不是本 App 就先把它拉起来 ✓，再继续 ✓。
    _fg = subprocess.run([ADB, "shell", "dumpsys", "activity", "activities"],
                         capture_output=True, text=True).stdout
    _m = re.search(r"topResumedActivity.*?\s(\S+/\S+)", _fg)
    _top = _m.group(1) if _m else "?"
    if "dev.aircontrol.app" not in _top:
        print("[0] 前台是 %s ⇒ **不是本 App** ✓ ⇒ 先把它拉起来" % _top)
        subprocess.run([ADB, "shell", "monkey", "-p", "dev.aircontrol.app",
                        "-c", "android.intent.category.LAUNCHER", "1"],
                       stdout=DEVNULL, stderr=DEVNULL)
        time.sleep(6)
        _fg = subprocess.run([ADB, "shell", "dumpsys", "activity", "activities"],
                             capture_output=True, text=True).stdout
        _m = re.search(r"topResumedActivity.*?\s(\S+/\S+)", _fg)
        print("[0] 拉起后前台 = %s" % (_m.group(1) if _m else "?"))
    else:
        print("[0] 前台是本 App ✓")


    report(g)

    if status_only:
        i, row = view_row(g)
        print("    视图行 = %s" % ("row%d" % i if i else "（没找到 ⇒ 面板多半没开）"))
        return 0

    # ⭐ `close`：把面板关掉，**以"视图行消失"为判据**（2026-09-26 加 ✓）。
    # 为什么不用排数 ✗：软键盘弹起会把布局压扁 ⇒ 排数既可能"关着+键盘"也可能"开着但被压扁" ✓
    #（round 369 / 375 各吃一次 ✓）⇒ 只有"视图行在不在"是可靠的 ✓。
    if len(sys.argv) > 1 and sys.argv[1] == "close":
        for attempt in range(3):
            g = cells(dump())
            if view_row(g)[0] is None:
                print("  ✅ 面板已经关着（视图行不在）✓")
                return 0
            tc = toolbar_cell(g)
            if tc is None:
                print("  ✗ 找不到顶栏那一格 ⇒ 不猜，退出")
                return 4
            _, cx, cy = tc
            print("  第 %d 次：点顶栏那一格 (%d,%d)" % (attempt + 1, cx, cy))
            press(cx, cy)
            time.sleep(4)
            if view_row(cells(dump()))[0] is None:
                print("  ✅ 面板已关（视图行消失了）✓")
                return 0
        print("  ✗ CLOSE_FAILED 三次都没关掉 ⇒ 不往下做")
        return 9

    dlg = blocking_dialog(g)
    if dlg is not None:
        # ⚠️⚠️ **2026-09-26 降级：只记录，不动手。**
        #
        # 原来这里会"按 BACK"或"按它的第 2 格"去关这个"挡路模态" —— 两条路都错过：
        #   * 按 BACK ⇒ 把整个 App 退到后台（前台变 SearchActivity、排数变 0）；
        #   * 按第 2 格 ⇒ 实测按的是控制台里一颗正常按钮，什么也关不掉。
        #
        # 而更要紧的是：**这个判据本身可能是误报** ——
        # 实测 `am force-stop` 全新启动之后（设置面板必然不在），
        # `row1 (982,147)` / `row2 (84,208)(216,208)` / `row4 (125,272)(990,292)`
        # **一字不差地还在** ⇒ 那些是**控制台的正常布局**，不是模态。
        #
        # ⇒ 控制台本来就没有"挡路模态"，这一步就不该存在。
        # ⇒ 改成：发现了就**存图 + 打印坐标**，然后继续往下做；
        #    真遇到点不动，让后面自然失败并打印现场（这条规矩早就有了）。
        with open("/tmp/ui_modal.png", "wb") as _f:
            _f.write(subprocess.run([ADB, "exec-out", "screencap", "-p"],
                                    capture_output=True).stdout)
        print("      [1.5] 疑似挡路：单格 (%d,%d) —— 只记录不动作（存 /tmp/ui_modal.png）"
              % (dlg[0][1], dlg[0][2]))

    if view_row(g)[0] is None:
        tc = toolbar_cell(g)
        if tc is None:
            print("  ✗ 找不到顶栏那一格 ⇒ 不猜，退出")
            return 4
        _, cx, cy = tc
        print("[2] 面板像没开 ⇒ 点顶栏第 2 格 (%d,%d)" % (cx, cy))
        press(cx, cy)
        time.sleep(4)
        after = cells(dump())
        print("[3] 点后：", end="")
        report(after)
        if len(after) <= len(g):
            print("  ✗ PANEL_NOT_OPEN 排数 %d -> %d ⇒ 不往下点" % (len(g), len(after)))
            return 5
        g = after
    else:
        print("[2] 面板已经开着 ⇒ 不动它")

    i, row = view_row(g)
    if i is None:
        print("  ✗ 面板开了但找不到视图行（4~5 格且在 y<%d）⇒ 不猜，退出" % KEYROW_Y)
        return 6
    cols = [(cx, cy) for _, cx, cy in row]
    print("[4] 视图行 = row%d，%d 格：%s" % (i, len(cols), cols))
    if len(cols) < 2:
        print("  ✗ 该行不足 2 格 ⇒ 不点")
        return 7
    cx, cy = cols[1]
    print("[5] 点第 2 格（屏幕）(%d,%d)" % (cx, cy))
    press(cx, cy)
    time.sleep(20)
    print("[6] 完成 ✓（接下来看执行端日志里的 /screen attach ✓）")
        # ⚠️⚠️ **这一步【工具自己验不了】—— 必须人工看两眼** ✗✓（2026-09-26 加 ✓）：
        #
        # 为什么验不了 ✗：Kuikly 的界面是**自绘**的 ✓ ⇒ `uiautomator dump` **读不到任何文本** ✗
        # ⇒ 本工具**看不见**"屏幕区到底开没开" ✓。实测踩过（round 433 ✓）：
        # 这里报"完成" ✓，而**手机上状态区仍写着「键盘输入 → 终端」** ✗ —— **那一步压根没生效** ✓。
        #
        # ⇒ **请人工确认这两条**（都很便宜 ✓）：
        #   ① **状态区**应写【键盘输入 → 屏幕区】✓（还是"→ 终端"就说明没成 ✗）；
        #   ② 执行端日志里应有 **`/screen attach`** ✓。
        #
        # ⚠️ **而软键盘是常见干扰源** ✗（实测 round 473 ✓）：它一弹起就把布局**压扁** ✓
        # ⇒ dump 里的行**变成别的样子、坐标全挤上去** ✗ ⇒ 按那些坐标点就会**点到别处** ✓
        # ⇒ **先收键盘再跑** ✓（`adb shell input keyevent 4` ✓）。
        # ⚠️ 但**别无条件按** ✗ —— 没键盘时 `BACK` 会**退出 App** ✗；
        # 而"键盘在不在"**找不到可靠判据** ✗（`mInputShown` 与 `InputMethod` 窗口实测都**不反映可见性** ✗）
        # ⇒ 所以这一条**留给人工判断** ✓，不写成自动步骤 ✓。
    return 0


if __name__ == "__main__":
    sys.exit(main())
