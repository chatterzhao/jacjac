#!/usr/bin/env bash
# 可靠截图 —— ★【**"截到了" ≠ "截的是我们的界面"**】。
#
# ## 为什么要这个脚本 ✗✓（2026-10-05 两连踩）
#
# `adb exec-out screencap -p` 【成功】✗ 只说明【命令跑完了】——
# 它【证明不了】【画面是谁的】✗。而真机上【随时可能】是别的 App：
#
#   · 第一次：`screencap` 成功、1080×2412、300 KB，★ 而内容是【浏览器里的一个交易页】✗。
#   · 第二次：`input keyevent BACK` 成功，★ 而它把我们的 App 【退出】了 ✗，
#     截到的【还是那个浏览器】✗。
#
# ⇒ 所以这个脚本【每一步都核】✗✓：
#   ① 把 App 拉到前台（`am start`，★ 不用 BACK —— 它会退出 ✗）；
#   ② 核 `topResumedActivity` 【必须是我们】✗，否则直接失败；
#   ③ 才截图，并在截图【之后再核一次】（★ 防止截的瞬间被抢前台）。
#
# 用法：bash scripts/shot.sh <输出路径> [Activity]
# ★ EXIT=0 ⇒ 图可信；EXIT=2 ⇒ 图不可信（且不会留下误导性的文件）。
set -uo pipefail

OUT="${1:?用法: bash scripts/shot.sh <输出路径> [Activity]}"
ACTIVITY="${2:-dev.aircontrol.app/.android.KuiklyRenderActivity}"
PKG="${ACTIVITY%%/*}"

for _c in "${ADB:-}" \
          /opt/homebrew/share/android-commandlinetools/platform-tools/adb \
          "$HOME/Library/Android/sdk/platform-tools/adb" \
          /usr/local/share/android-commandlinetools/platform-tools/adb; do
  [ -n "$_c" ] && [ -x "$_c" ] && { ADB="$_c"; break; }
done
ADB="${ADB:-adb}"
command -v "$ADB" >/dev/null 2>&1 || { echo "❌ 找不到 adb（设 ADB=… ）"; exit 2; }

foreground() {
  "$ADB" shell dumpsys activity activities 2>/dev/null \
    | grep -oE 'topResumedActivity=ActivityRecord\{[^ ]* [^ ]* [^ ]*' \
    | head -1 | awk '{print $3}'
}

# ① 拉前台 ✓（★ 不是 BACK —— 它会退出我们的 App ✓）
# ★ 不再去解析 `am start` 的输出 ✗✓ —— 它的【成功】输出里也含
#   `Warning: Activity not started, its current task has been brought to the front`，
#   把那句当失败会【全部误报】。★ 只信下面 ② 那一条判断就够了。
"$ADB" shell am start -n "$ACTIVITY" >/dev/null 2>&1
sleep 2

# ② 核前台 ✓ —— ★【**必须【等于】要求的那个 Activity**】✗
#    ★ 不能只判「属于这个包」：`am start` 失败时，前台【还是原来那个】，
#      而「属于这个包」这个条件【照样成立】⇒ 判据【看不出区别】。
FG="$(foreground)"
[ "$FG" = "$ACTIVITY" ] || {
  echo "❌ 前台不是【要求的那个】：期望 $ACTIVITY ／ 实际 ${FG:-（取不到）} ⇒ 不截图 ✓"
  exit 2
}

# ③ 截图 ✓
"$ADB" exec-out screencap -p > "$OUT" 2>/dev/null
[ -s "$OUT" ] || { echo "❌ 截图为空 ✓"; rm -f "$OUT"; exit 2; }

# ④ 再核一次 ✓（★ 防止截的瞬间被抢前台 ✓）
FG2="$(foreground)"
[ "$FG2" = "$ACTIVITY" ] || {
  echo "❌ 截图后前台变成了：${FG2:-（取不到）} ⇒ 图不可信，已删 ✓"
  rm -f "$OUT"; exit 2
}

echo "✅ $OUT ✓（前台 $FG ✓）"
