#!/usr/bin/env bash
#
# 截一张模拟器的屏（可选裁剪），把路径打出来。
#
# ## 为什么要有它
#
# 我在这上面栽过**三次**：点按钮时**凭记忆/推算按坐标**，结果点空 ——
# 而那个界面根本不是我以为的样子（有一次冒出来的是"通知权限"框 ✗，
# 猜一百次也猜不中）。每次的解法都一样：**先截图看一眼**。
#
# 手册里早就写着这条 ✗ —— **但我还是犯**。所以别指望"记得"，
# 把这一步压到**一条命令**：门槛足够低，才可能每次都做。
#
# ## 用法
#
#     scripts/adb-shot.sh                  # 全屏，存到 /tmp/acshots
#     scripts/adb-shot.sh 视图行            # 带个名字，方便回头找
#     scripts/adb-shot.sh --crop 0,420,1080,700 视图行
#
# 打完路径会提醒一句：**读它**（用 read_image）**再点**。
set -euo pipefail
cd "$(dirname "$0")/.." || exit 2

export ANDROID_HOME="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
ADB="$ANDROID_HOME/platform-tools/adb"
[ -x "$ADB" ] || { echo "❌ 找不到 adb：$ADB" >&2; exit 2; }

CROP=""
if [ "${1:-}" = "--crop" ]; then
    CROP="${2:?--crop 后面要给 x1,y1,x2,y2}"; shift 2
fi
NAME="${1:-shot}"

OUT_DIR="${AIRCONTROL_SHOTS:-/tmp/acshots}"
mkdir -p "$OUT_DIR"
# 编号递增，回头按序号找最省事
N=$(ls "$OUT_DIR" 2>/dev/null | grep -cE '^[0-9]{4}-' || true)
FILE="$OUT_DIR/$(printf '%04d' $((N + 1)))-${NAME}.png"

"$ADB" exec-out screencap -p > "$FILE"
[ -s "$FILE" ] || { echo "❌ 截出来是空文件（模拟器在跑吗？）" >&2; exit 1; }

if [ -n "$CROP" ]; then
    python3 - "$FILE" "$CROP" <<'PY'
import sys
from PIL import Image
f, c = sys.argv[1], sys.argv[2]
x1, y1, x2, y2 = (int(v) for v in c.split(","))
im = Image.open(f)
im.crop((x1, y1, x2, y2)).save(f)
print(f"   已裁到 ({x1},{y1})-({x2},{y2})")
PY
fi

SIZE=$(python3 -c "
from PIL import Image
im = Image.open('$FILE')
print(f'{im.width}x{im.height}')")
echo "$FILE"
echo "   ${SIZE}px"
echo "   ⚠️ 先 read_image 看它，**再**决定点哪里 —— 别凭记忆按坐标。"
