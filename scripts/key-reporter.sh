#!/bin/bash
# 「按键」的**Client客户端**记录器：跑在一个终端窗口里，把收到的每个字节写进 /tmp/ac-key-out.txt。
#
# ⚠️ 必须 `stty raw -echo`：不然 tty 是行缓冲的，一个 TAB / 一个方向键
# 要等到回车才会送进来 —— 那样"按了没反应"和"键没到"就分不清了 ✗。
#
# 用法： open -a Terminal scripts/key-reporter.sh   （并确认它是**前台应用** —— 按键送给焦点）
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
printf '\033]0;AC-KEY-REPORTER\007'
stty raw -echo
clear
echo "== 收到的每个按键字节都会写进 /tmp/ac-key-out.txt =="
/usr/bin/python3 "$HERE/tty-byte-reporter.py" /tmp/ac-key-out.txt
stty sane
