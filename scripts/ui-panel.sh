#!/usr/bin/env bash
# 面板操作助手：**把"先 dump 再点"这件事机械化** ✓✓
#
# 为什么需要它 ✓：2026-09-26 我连着三轮栽在同一个坑上 ✗ ——
#   把"面板是开关、状态会变"这件事靠记性去管 ✓，结果三次都把面板点关了 ✗，
#   后面几下全落在别处 ✓（详见 docs/testing.md 的两条必做动作 ✓）。
#   ⇒ **规则靠记不管用，得让错误做不出来** ✓。
#
# 用法 ✓：
#   scripts/ui-panel.sh rows              # 开面板（必要时）并打印各排按钮坐标
#   scripts/ui-panel.sh press <排> <第几个>  # 现取坐标 → 按住式点击（1 起）
#
# 约定 ✓：排/序号都从 1 开始 ✓；坐标一律**当场 dump 现取** ✓，绝不复用历史值 ✓。
set -u
ADB="${ADB:-/opt/homebrew/share/android-commandlinetools/platform-tools/adb}"
COLS=()
while IFS= read -r line; do COLS+=("$line"); # ⚠️ 必须透传**全部**参数 ✗✓（2026-09-26 修 ✓）：原来只传 $1..$3 ⇒
# `fill-and-press` 的第 4、5 个参数是空的 ⇒ IndexError ✓（我加模式时踩的 ✓）。
done < <(python3 - "$@" <<'PY'
import re, subprocess, sys, time, os
adb = os.environ.get("ADB", "/opt/homebrew/share/android-commandlinetools/platform-tools/adb")
def dump():
    subprocess.run([adb, "shell", "uiautomator", "dump", "/sdcard/uipanel.xml"],
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return subprocess.run([adb, "shell", "cat", "/sdcard/uipanel.xml"],
                          capture_output=True, text=True).stdout
def press(x, y):
    subprocess.run([adb, "shell", "input", "swipe", str(x), str(y), str(x), str(y), "150"],
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
def rows(xml):
    out = []
    for n in re.findall(r'<node[^>]*>', xml):
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if not b: continue
        x1, y1, x2, y2 = map(int, b.groups())
        w, h = x2 - x1, y2 - y1
        # range_loosened: 原来 y1 下界写 250、上界 1000 => 工具栏(y1=199)被滤掉、键行(2075)也被滤掉 => 换个分辨率就静默失效(2026-09-26 修)
        # ⚠️⚠️ **宽度上限【不能是 300** ✗✓（2026-09-27 修 ✓）：
        # 实测转录面板里那 5 个 chip（`Generic CLI` / `Qwen Code` / `OpenCode` / … ✓）
        # 是 **x=549 宽 458 高 77** ✓ —— **458 > 300** ✗ ⇒ 它们**全被滤掉** ✗，
        # 于是那一屏只剩 1 格（`还没有结构化会话` 那行 273x40 ✓），
        # 而我据此**猜坐标点错了两次** ✗（点到了 qwen、然后点空 ✓）。
        # ⇒ 判据改成 **h 小（按钮矮 ✓）＋ 宽不超过半屏** ✓ ——
        #   用"矮"来区分按钮和容器 ✓，用"不占满整屏"来排除大容器 ✓。
        if 60 <= w <= 520 and 40 <= h <= 140 and 120 <= y1 <= 2300 and x1 >= 20:
            out.append((y1, (x1 + x2) // 2, (y1 + y2) // 2))
    out.sort()
    grouped = []
    for y1, cx, cy in out:
        if grouped and abs(grouped[-1][0][0] - y1) <= 25:
            grouped[-1].append((y1, cx, cy))
        else:
            grouped.append([(y1, cx, cy)])
    return grouped
# ⚠️⚠️ **动手之前先验前台** ✓✓（2026-09-26 加 ✓）——
# 这个脚本【会点屏幕】✗（探路那几下 ✓），而它以前**不检查前台是谁** ✗。
# 实测踩到：App 不在前台时（比如停在 Android 设置页 ✓），
# 它会【拿那个界面的格子当候选】✗ ⇒ **按到别处** ✗ ⇒
# 表现为"莫名其妙跳进设置页 / 抽屉被收了" ✗，而且现场看起来像是**我**点的 ✗。
# ⇒ 判据要拿**系统给的事实**（`dumpsys` 的前台 Activity ✓），别猜 ✓。
def foreground():
    r = subprocess.run([adb, "shell", "dumpsys", "activity", "activities"],
                       capture_output=True, text=True).stdout
    for ln in r.split("\n"):
        if "topResumedActivity" in ln:
            # 形如 `topResumedActivity=ActivityRecord{... u0 dev.aircontrol.app/.android.X t123}`
            m = re.search(r"u0\s+([\w.]+/[\w.$]+)", ln)
            if m: return m.group(1)
    return ""

_fg = foreground()
if "aircontrol" not in _fg:
    print("NOT_IN_APP 前台=%s ⇒ 不点任何东西就退出 ✓（先把它切回 AirControl ✗）" % (_fg or "?"))
    sys.exit(4)

cmd = sys.argv[1] if len(sys.argv) > 1 else "rows"
xml = dump()
g = rows(xml)
# ⚠️ **不能用"g 为空"判断面板关没关** ✗✓（2026-09-26 实测 ✓）：顶栏那两个按钮
# （☰ / 控制 ✓）**一直在** ✓ ⇒ g 永远非空 ✗ ⇒ 自动开门永不触发 ✗（我第一版就是这么错的 ✓）。
# 正确判据：**面板开着时会有好几排** ✓（现在截屏那一排 + 视图 / 布局 / 输入 ✓）；
# 关着时只剩顶栏那一排 ✓ ⇒ 用**排数 >= 4** 判定 ✓。
# ⚠️⚠️ **不能靠"排数阈值"猜面板开没开** ✗✗（2026-09-26 实测更正 ✓）：
# 老写法是 `if len(g) < 4: 点开关` ✓ —— 它**在竖屏下够用** ✓，但**在横屏下失效** ✗：
# 横屏时【关着】的状态本来就有 4 排（工具栏 + 折行后的两排按键行 ✓）
# ⇒ `len(g) < 4` 为假 ⇒ **它压根没去点开关** ✗ ⇒ 我以为面板开着、其实没开 ✗
#（代价：我据此写了一条"横屏下面板只有 4 行"的假陷阱 ✗，下一轮才用截图自我更正 ✓）。
#
# ⇒ 改成**看"按一下之后排数怎么变"** ✓✓：
#   * 排数【变多】⇒ 刚才是关的、现在开了 ✓
#   * 排数【变少】⇒ 刚才是开的、被我按关了 ⇒ **再按一次回来** ✓
#   * 排数不变 ⇒ 这个位置不是开关 ⇒ 试下一个 ✓
# 并且**两个朝向的开关位置都要试** ✓（横屏下「… 控制」在 ≈(140,267) ✓，
# 2026-09-26 从截图上量的 ✓ —— 硬编码一个位置正是上一轮点空的原因 ✗）。
# ⚠️⚠️ **开关位置【不能硬编码】** ✓✓（2026-09-26 修 ✓）：
# 原来是写死的 `[(294,263), (140,267)]` ✗ —— 那是按 `1080` 宽校准的 ✓，
# 换到平板（`1600x2560`）后**两个位置全点空** ✗ ⇒ 面板一直打不开 ✓
#（实测：七次尝试全是 `0排` ✓，见 roadmap #707 ✓）。
# ⇒ 现在**从 dump 自己算** ✓：
#   * 候选一：**dump 第一行的每个格子** ✓ —— 「☰ / … 控制」永远在**最左上那一行** ✓，
#     而且 dump 给的**就是真实坐标** ✓ ⇒ **天然适配任何分辨率** ✓；
#   * 候选二：**按 dump 推出的屏宽/屏高**，在左上角再撒两个点 ✓（兜底 ✓）。
# 判据仍然是"按一下看排数变多变少" ✓（那套逻辑没动 ✓）。
def _toggle_spots(gs):
    # ⚠️⚠️ **只点第一行的第二个格子** ✓✓（2026-09-26 修 ✓，这是三轮排查的结论 ✓）：
    # 顶栏那一行有两个按钮：**第 1 个是 `☰`（会话/设备抽屉 ✗）、第 2 个是「… 控制」（控制面板 ✓）**。
    # `☰` 打开的是**模态覆盖**✗ —— 它一开就把后面所有点击都吃掉 ✓ ⇒
    # 一旦候选里含 `☰`，脚本就会"按下去 → 什么都没变 → 再按 → 还是没变"✗，
    # 最后报 `PANEL_FAIL` ✓（实测：连点三下全落空，而排数一直是 `2排` ✓）。
    # 而"排数变化"这个判据本身一直是对的 ✓（实测 `5→7→5→15` ✓）。
    # ⇒ 规则：**有第二个就点第二个 ✓；只有一个才点它** ✓（有些状态下顶栏只有一个 ✓）。
    spots = []
    if gs:
        _row0 = sorted(gs[0], key=lambda t: t[1])
        _pick = _row0[1] if len(_row0) >= 2 else _row0[0]
        spots.append((_pick[1], _pick[2]))
    _maxx = 0
    _maxy = 0
    for _grp in gs:
        for _c in _grp:
            _maxx = max(_maxx, _c[1])
            _maxy = max(_maxy, _c[2])
    if _maxx > 0 and _maxy > 0:
        spots.append((int(_maxx * 0.10), int(_maxy * 0.115)))
        spots.append((int(_maxx * 0.18), int(_maxy * 0.115)))
    # 去重、保序
    _seen = set()
    _out = []
    for _p in spots:
        if _p not in _seen:
            _seen.add(_p)
            _out.append(_p)
    return _out


TOGGLE_SPOTS = []
# ⚠️⚠️ **开的动作要"慢一点、多试几次、失败自证"** ✓✓（2026-09-26 修 ✓）：
# 上一版是"按一下、等 3 秒、dump 一次" ✗ ⇒ **连续调用时第二次就失败** ✗
#（面板展开的动画/布局没画完 ⇒ dump 到"还没展开"的画面 ⇒ 直接判 PANEL_CLOSED ✗）。
# ⇒ 现在：**每个位置最多等 3 次 × 2 秒 ✓**，并且**失败时把每次尝试的排数打出来** ✓
#   —— **让失败也能自证，而不是只说一句 PANEL_CLOSED** ✗。
_trace = []


def _snap():
    return rows(dump())


g = _snap()
TOGGLE_SPOTS = _toggle_spots(g)
_trace.append(f"初始={len(g)}排 候选={TOGGLE_SPOTS}")
if len(g) < 6:  # 竖屏"明显开着"是 11 排 ✓；小于 6 就先当成没开 ✓
    _done = False
    for _tx, _ty in TOGGLE_SPOTS:
        press(_tx, _ty)
        for _ in range(3):
            time.sleep(2)
            _cur = _snap()
            _trace.append(f"按({_tx},{_ty})后={len(_cur)}排")
            if len(_cur) > len(g):
                g = _cur; _done = True; break
            if len(_cur) < len(g):
                # 本来是开着的、被我按关了 ⇒ 再按一次按回来 ✓
                press(_tx, _ty)
                for _ in range(3):
                    time.sleep(2)
                    _back = _snap()
                    _trace.append(f"再按({_tx},{_ty})后={len(_back)}排")
                    if len(_back) >= len(g):
                        g = _back; _done = True; break
                break
            g = _cur  # 没变化 ⇒ 也许还没画完 ⇒ 继续等 ✓
        if _done:
            break
    if not _done:
        print("PANEL_FAIL " + " / ".join(_trace)); sys.exit(3)
if len(g) < 4:
    print(f"PANEL_CLOSED rows={len(g)} ({' / '.join(_trace)})"); sys.exit(3)
if cmd == "rows":
    for i, grp in enumerate(g, 1):
        cells = " ".join(f"({c[1]},{c[2]})" for c in sorted(grp, key=lambda t: t[1]))
        print(f"row{i} y~{grp[0][0]}: {cells}")
elif cmd == "press":
    r = int(sys.argv[2]); c = int(sys.argv[3])
    if r < 1 or r > len(g) or c < 1 or c > len(g[r - 1]):
        print(f"BAD_INDEX rows={len(g)}"); sys.exit(4)
    grp = sorted(g[r - 1], key=lambda t: t[1])
    x, y = grp[c - 1][1], grp[c - 1][2]
    press(x, y)
    # ⚠️⚠️ **必须把"这一行有几格、每格在哪"一起打出来** ✓✓（2026-09-26 加 ✓）：
    # 面板的**格子数会随状态变** ✗ —— 例如「视图」那一行：
    #   * 平时 **4 格**（终端 / 屏幕 / 截图 / 转录 ✓）
    #   * **屏幕开着时 5 格**（终端 / 屏幕 / **省流量** / 截图 / 转录 ✓
    #     —— 源码里 `vif({ ctx.showScreen }) { toggleChip("省流量", …) }` ✓）
    # ⇒ **同一对 `(row, col)` 在不同状态下指向【不同的按钮】** ✗
    #（实测代价：我按 `row6 col2` 时它插进来过 ⇒ 我把「省流量」点关了 ✗，
    #  还误判成"重连丢失设置"✗，白追两轮 ✓）。
    # ⇒ 所以每次 press 都把该行的布局打出来 ✓ —— **"格子数变了"在日志里就看得见** ✓。
    _cells = sorted(g[r - 1], key=lambda t: t[1])
    _layout = " ".join(f"{i + 1}:({cc[1]},{cc[2]})" for i, cc in enumerate(_cells))
    print(f"PRESSED row{r} col{c}/{len(_cells)} -> ({x},{y})")
    print(f"  该行 {len(_cells)} 格: {_layout}")
elif cmd == "fill-and-press":
    # ⚠️⚠️ **一次调用完成"点输入框 → 打字 → 收起键盘 → 点按钮"** ✓✓（2026-09-26 加 ✓）。
    # 为什么不能分两次 `press-shape` 做 ✗：**点输入框会弹键盘 ⇒ 面板整体挪位** ✓
    # （实测同一条命令里 y 从 489 变 532，正好一行 ✓）⇒ 第二次按的是**别的行** ✗。
    # 所以这里：**打完字、按 Back 收键盘、等布局稳定、【重新 dump】** ✓✓ 再按按钮 ✓。
    want = int(sys.argv[2]); fc = int(sys.argv[3]); txt = sys.argv[4]; bc = int(sys.argv[5])
    cand = [grp for grp in g if len(grp) == want]
    if not cand:
        print(f"NO_SHAPE nodes={want} shapes={[len(x) for x in g]}"); sys.exit(5)
    grp = sorted(cand[0], key=lambda t: t[1])
    fx, fy = grp[fc - 1][1], grp[fc - 1][2]
    press(fx, fy); time.sleep(2)
    subprocess.run([adb, "shell", "input", "keyevent", "123"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(40):
        subprocess.run([adb, "shell", "input", "keyevent", "67"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    subprocess.run([adb, "shell", "input", "text", txt], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(1)
    subprocess.run([adb, "shell", "input", "keyevent", "4"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    time.sleep(5)                                     # 等键盘收完、布局稳定 ✓
    xml = dump(); g2 = rows(xml)                      # ⭐ 重新 dump（这一步是关键 ✓）
    cand2 = [grp for grp in g2 if len(grp) == want]
    if not cand2:
        print(f"NO_SHAPE_AFTER nodes={want} shapes={[len(x) for x in g2]}"); sys.exit(5)
    grp2 = sorted(cand2[0], key=lambda t: t[1])
    bx, by = grp2[bc - 1][1], grp2[bc - 1][2]
    press(bx, by)
    print(f"FILLED ({fx},{fy}) <- {txt}   PRESSED ({bx},{by})")
elif cmd == "press-shape":
    # ⚠️ **按"形状"按压，而不是按"排号"** ✓✓（2026-09-26 加 ✓）：
    # 排号会随展开/收起整体漂移 ✗ —— 实测栽过：`rows` 说工具条在 row3，
    # 可 `press` 内部重新 dump 后它变成了别的排 ⇒ 点到了别处 ✗。
    # **形状（这一排有几个节点）是稳的** ✓：文件工具条恒为 6 个 ✓。
    want = int(sys.argv[2]); c = int(sys.argv[3])
    cand = [grp for grp in g if len(grp) == want]
    if not cand:
        print(f"NO_SHAPE nodes={want} shapes={[len(x) for x in g]}"); sys.exit(5)
    grp = sorted(cand[0], key=lambda t: t[1])
    if c < 1 or c > len(grp):
        print(f"BAD_COL col={c} nodes={want}"); sys.exit(6)
    x, y = grp[c - 1][1], grp[c - 1][2]
    press(x, y)
    print(f"PRESSED shape={want} col{c} -> ({x},{y})")
else:
    print("USAGE: ui-panel.sh rows | press <排> <列> | press-shape <节点数> <列> | fill-and-press <节点数> <框列> <文本> <按钮列>"); sys.exit(2)
PY
); for line in "${COLS[@]:-}"; do [ -n "$line" ] && echo "  $line"; done
