#!/usr/bin/env bash
# 从截图里【精确量】一个按钮的坐标 —— 别再靠猜。
#
# ## 为什么有它
#
# §134 实测：三种"随手量"都不准 ✗
#   * `ui-panel.sh rows` 的坐标：y 可以差 ~320（不是点击坐标系）
#   * 211×470 缩略图上量：1 px = 原图 5.1 px ⇒ ±150 误差
#   * 只有【裁剪放大再量】验过是对的 ✓
#
# ⇒ 把它固化下来，不用每次手敲 sips 的偏移和换算 ✓。
#
# ## 用法
#
#   scripts/zoom.sh <y1> <y2> [x1] [x2]
#
# 它做三件事：
#   1. 截当前屏（`adb exec-out screencap`）
#   2. 裁出 `[y1,y2) × [x1,x2)`（默认整宽）并放大到 900 宽
#   3. **打印换算公式** —— 你在放大图上量到的 (X,Y)，
#      按公式换成原图坐标，就是 `adb shell input tap` 该用的值 ✓
#
# ⚠️ **它不猜、不点** ✗ —— 量完你自己看放大图（硬规矩①），
#    再按打印出来的公式算 ✓。
set -euo pipefail

ADB="${ADB:-/opt/homebrew/share/android-commandlinetools/platform-tools/adb}"
OUT="${OUT:-/tmp/zoom}"

y1="${1:?用法: zoom.sh <y1> <y2> [x1] [x2]}"
y2="${2:?用法: zoom.sh <y1> <y2> [x1] [x2]}"
x1="${3:-0}"
x2="${4:-1080}"

"$ADB" exec-out screencap -p > "$OUT.png"

W=$(sips -g pixelWidth "$OUT.png" | awk '/pixelWidth/{print $2}')
H=$(sips -g pixelHeight "$OUT.png" | awk '/pixelHeight/{print $2}')

crop_h=$((y2 - y1))
crop_w=$((x2 - x1))
sips -c "$crop_h" "$crop_w" --cropOffset "$y1" "$x1" "$OUT.png" --out "$OUT.crop.png" >/dev/null
sips -Z 900 "$OUT.crop.png" --out "$OUT.big.png" >/dev/null

BW=$(sips -g pixelWidth "$OUT.big.png" | awk '/pixelWidth/{print $2}')
BH=$(sips -g pixelHeight "$OUT.big.png" | awk '/pixelHeight/{print $2}')

echo "  原图      : ${W}×${H}"
echo "  裁的区域  : y ${y1}~${y2}, x ${x1}~${x2}  ⇒ ${crop_w}×${crop_h}"
echo "  放大图    : ${BW}×${BH}   ($OUT.big.png)"
echo
python3 - "$crop_w" "$crop_h" "$BW" "$BH" "$x1" "$y1" <<'PY'
import sys
cw, ch, bw, bh, x1, y1 = map(int, sys.argv[1:7])
sx, sy = cw / bw, ch / bh
print("  ⭐ 换算（在放大图上量到 (X,Y) ⇒ 原图坐标）:")
print("      原图 x = %d + round(X × %.4f)" % (x1, sx))
print("      原图 y = %d + round(Y × %.4f)" % (y1, sy))
print()
print("  ⭐ 例子：放大图上 (450, %d) ⇒ 原图 (%d, %d)" % (
    bh // 2, x1 + round(450 * sx), y1 + round(bh / 2 * sy)))
PY
echo
echo "  ⚠️ 先【看】那张放大图（硬规矩①），按上面公式算，再 input tap ✓"
