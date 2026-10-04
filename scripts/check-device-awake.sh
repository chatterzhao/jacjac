#!/usr/bin/env bash
# ★ 截图判据的【前提】✗✓：设备是不是醒着、且解锁了？
#
# ## 为什么要有它 ✗✓（2026-10-05 立 ✓，被一次"全黑"逼出来 ✓）
#
# 这一程一直拿【真机截图】当判据 ✓ —— 而它有一个【从来没被检查过】的前提 ✗：
#   ★ 设备必须是【醒着】且【解锁】的 ✗✓。
# 不满足时，`screencap` 不会报错 ✗ —— ★ 它忠实地返回一张【全黑】的图 ✓，
#   和「App 白屏」长得【一模一样】✗✓。
# 实测代价 ✓：我据此判定"我的改动弄坏了 App"✗，还原了一次【本来是对的】改动 ✓。
#
# ★★ 教训（比这一条脚本更普适 ✓）：
#   ★【任何"通过某个通道取得的判据"，都要先确认那个通道是通的】✗✓ ——
#   通道坏了的时候，它【不会报错】✗，只会给你一个【看起来合法的坏结果】✓。
#
# 用法：bash scripts/check-device-awake.sh        # 只看状态 ✓
#       bash scripts/check-device-awake.sh --wait # 等它醒并解锁（最多 ~2 分钟 ✓）
set -uo pipefail
# ★ adb 的默认位置 ✗：Homebrew 的 android-commandlinetools 把它装在 platform-tools 下，
# 而那个目录【不在 PATH 里】⇒ 于是这个脚本【默认跑不起来】。
# ★ 先按【已知位置】找，找不到再退回 PATH 上的 adb。
for _c in /opt/homebrew/share/android-commandlinetools/platform-tools/adb \
          "$HOME/Library/Android/sdk/platform-tools/adb" \
          /usr/local/share/android-commandlinetools/platform-tools/adb; do
  [ -x "$_c" ] && { _default_adb="$_c"; break; }
done
ADB="${ADB:-${_default_adb:-adb}}"
command -v "$ADB" >/dev/null 2>&1 || { echo "❌ 找不到 adb（设 ADB=… ✓）"; exit 2; }
"$ADB" get-state >/dev/null 2>&1 || { echo "❌ 没有连着的设备 ✓"; exit 2; }

WAIT=0
[ "${1:-}" = "--wait" ] && WAIT=1

check() {
    local p w
    p=$("$ADB" shell dumpsys power 2>/dev/null | grep -oE 'mWakefulness=[A-Za-z]+' | head -1 | cut -d= -f2)
    w=$("$ADB" shell dumpsys window 2>/dev/null | grep -oE 'mDreamingLockscreen=(true|false)' | head -1 | cut -d= -f2)
    printf '%s %s\n' "${p:-?}" "${w:-?}"
}

n=0
while :; do
    read -r P W <<<"$(check)"
    if [ "$P" = "Awake" ] && [ "$W" = "false" ]; then
        echo "✅ 设备就绪 ✓（mWakefulness=Awake ✓／锁屏不在 ✓）⇒ ★ 现在截图可信 ✓"
        exit 0
    fi
    n=$((n + 1))
    if [ "$WAIT" = "0" ] || [ "$n" -gt 12 ]; then
        echo "❌ 设备【没就绪】✗ —— ★ 现在截出来的图【不可信】✗（别拿它判 App ✓）"
        echo "     mWakefulness=${P:-?}（该 Awake ✓）"
        echo "     mDreamingLockscreen=${W:-?}（该 false ✓ —— true ⇒ ★ 锁屏挡着，多半是纯黑 ✓）"
        echo "   ⇒ ★ 请【解锁一次手机】✓，再跑这条；或跑 --wait 等它 ✓"
        exit 1
    fi
    [ "$n" = "1" ] && echo "  ⏳ 等设备醒并解锁 ✓（最多 ~2 分钟 ✓）…"
    "${ADB}" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
    "${ADB}" shell wm dismiss-keyguard >/dev/null 2>&1 || true
    sleep 10
done
