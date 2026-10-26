#!/usr/bin/env bash
#
# **按屏幕上的文字点一下** —— 截图 → OCR → 找字 → 点它的中心 ✓✓（2026-10-25 建 ✓）。
#
# ## 为什么不是"量坐标再点" ✗✓
#
# 这个 App 是 Kuikly 自绘，`axe describe-ui` 只有 AXGroup（没有控件）✓ ⇒ 只能看图 ✓。
# 而**手算坐标已经栽过** ✗：键盘提示行一出现/消失，底部按键行整体挪 ~33pt，
# 同一个 (x,y) 会落到隔壁键（实测：想点 ☰ 点到了 CTRL）✓。
# ⇒ 用系统 OCR 把"字在哪"量出来再点，**布局怎么漂都不怕** ✓。
#
# ## 用法
#
#   bash scripts/e2e-tap-text.sh "断开"                 # 精确匹配优先，点第一个
#   bash scripts/e2e-tap-text.sh "屏幕" --list          # 只列候选（不点）
#   bash scripts/e2e-tap-text.sh "连接" --index 1       # 点第 2 个候选
#   E2E_UDID=<别的模拟器> bash scripts/e2e-tap-text.sh "设置"
#
# ## 坐标换算
#
# OCR 给的是**截图像素**；`axe` 要的是 **point**。
#   point = px / E2E_SCALE（默认 3：iPhone 17 Pro Max 1320×2868 = 440×956 @3x ✓）
#   换机型/换 iPad（2x）时显式给 E2E_SCALE=2 ✓。
#
# 退出码：0 点成功 / 1 没找到 / 2 OCR 或截图失败
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2

UDID="${E2E_UDID:-6257D501-3EE5-46DE-9058-0F4E6850992B}"
SCALE="${E2E_SCALE:-3}"
AXE="${AXE:-$HOME/.local/bin/axe}"
# 没它 xcrun 可能找不到 Xcode（脚本被别的 shell 调时常见）✓
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
TEXT="${1:-}"
[ -n "$TEXT" ] || { echo "用法：bash scripts/e2e-tap-text.sh <文字> [--index N] [--list]" >&2; exit 64; }
shift

INDEX=0
LIST=0
while [ $# -gt 0 ]; do
    case "$1" in
        --index) INDEX="${2:?--index 需要数字}"; shift 2 ;;
        --list)  LIST=1; shift ;;
        *) echo "未知参数：$1" >&2; exit 64 ;;
    esac
done

BIN=/tmp/ac-ocr
if [ ! -x "$BIN" ] || [ scripts/mac/ocr.swift -nt "$BIN" ]; then
    echo "==> 编译 OCR（首次几秒）…" >&2
    swiftc -O scripts/mac/ocr.swift -o "$BIN" >/dev/null 2>&1 || { echo "❌ OCR 编译失败" >&2; exit 2; }
fi

SHOT="$(mktemp -t e2e-ocr).png"   # macOS 的 mktemp 不接受后缀紧跟在 X 后面 ✗
xcrun simctl io "$UDID" screenshot "$SHOT" >/dev/null 2>&1 || { echo "❌ 截图失败（模拟器没启动？）" >&2; exit 2; }

# 候选：精确 > 包含 > 去空格包含（OCR 常在中文两边补空格）
# ⚠️ OCR（Vision）偶尔会**卡住不返回**（实测两次：截到复杂画面时 ✓）——
#   加 20 秒硬超时，宁可报"这次没识别出来"，也别把整轮 E2E 挂死 ✗。
OCR_OUT="$(mktemp -t e2e-ocr-out)"
perl -e 'alarm 20; exec @ARGV' "$BIN" "$SHOT" > "$OCR_OUT" 2>/dev/null || {
    echo "❌ OCR 超时/失败（20s）—— 这次不点，重试一次或换张截图" >&2
    rm -f "$OCR_OUT"; exit 2
}
cat "$OCR_OUT" | TEXT="$TEXT" python3 -c '
import os, sys, json
want = os.environ["TEXT"].strip()
rows = []
for line in sys.stdin:
    p = line.rstrip("\n").split("\t")
    if len(p) < 6:
        continue
    try:
        x, y, w, h = map(float, p[1:5])
    except ValueError:
        continue
    rows.append({"text": p[0].strip(), "x": x, "y": y, "w": w, "h": h, "conf": p[5]})
exact = [r for r in rows if r["text"] == want]
cands = exact or [r for r in rows if want in r["text"]]
if not cands:
    nw = want.replace(" ", "")
    cands = [r for r in rows if nw in r["text"].replace(" ", "")]
cands = cands[:9]
for i, r in enumerate(cands):
    print("  [%d] %-24s x=%-7.1f y=%-7.1f w=%-6.1f h=%-5.1f conf=%s" %
          (i, r["text"][:24], r["x"], r["y"], r["w"], r["h"], r["conf"]))
if not cands:
    print("  （没有匹配）")
    sys.exit(1)
json.dump(cands, open("/tmp/e2e-ocr-cands.json", "w"), ensure_ascii=False)
' || { echo "❌ 屏幕上没有「${TEXT}」（不退化成旧候选再点一次）" >&2; exit 1; }

[ "$LIST" = 1 ] && exit 0

IFS=$'\t' read -r X Y LABEL <<< "$(python3 - "$INDEX" "$SCALE" <<'PY'
import json, sys
idx, scale = int(sys.argv[1]), float(sys.argv[2])
cands = json.load(open("/tmp/e2e-ocr-cands.json"))
if idx < 0 or idx >= len(cands):
    sys.exit(2)
r = cands[idx]
print(f"{(r['x'] + r['w'] / 2) / scale:.1f}\t{(r['y'] + r['h'] / 2) / scale:.1f}\t{r['text']}")
PY
)" || { echo "❌ 候选索引越界" >&2; exit 2; }

echo "==> 点「${LABEL}」→ (${X}, ${Y})"
"$AXE" tap -x "$X" -y "$Y" --udid "$UDID" >/dev/null || { echo "❌ axe tap 失败" >&2; exit 2; }
