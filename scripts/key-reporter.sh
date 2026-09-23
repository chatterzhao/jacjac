#!/bin/bash
# 一个"目标端自报状态"的记录器：跑在一个终端窗口里，把**收到的每个按键字节**
# 立刻写进 /tmp/ac-key-out.txt（不缓冲、不做任何解释）。
#
# 为什么要它：执行端说"我发了 TAB"**证明不了焦点那头的程序收到了 TAB** ✗ ——
# 焦点可能在别的窗口、事件可能被吃掉、键码可能错一位。
# 判据必须放在**目标端**：它收到什么就写什么 ✓。
#
# 用法（配合 `ScreenKeyLiveTest`）：
#   1) 在本机图形界面里跑：  open -a Terminal scripts/key-reporter.sh
#      （跑完确认它是**前台应用** —— 合成按键是送给当前焦点的）
#   2) AIRCONTROL_LIVE_KEY=1 ./gradlew :daemon:test --tests '*ScreenKeyLiveTest'
#
# ⚠️ 必须 `stty raw -echo`：不然 tty 是行缓冲的，一个 TAB / 一个方向键
# 要等到回车才会送进来 —— 那样"按了没反应"和"键没到"就分不清了 ✗。
set -u
printf '\033]0;AC-KEY-REPORTER\007'
stty raw -echo
echo "== 收到的每个按键字节都会写进 /tmp/ac-key-out.txt =="
/usr/bin/python3 - <<'PY'
import sys
out = open('/tmp/ac-key-out.txt', 'w')
out.write('READY\n')
out.flush()
while True:
    b = sys.stdin.buffer.read(1)
    if not b:
        break
    out.write(repr(b) + '\n')
    out.flush()
PY
stty sane
