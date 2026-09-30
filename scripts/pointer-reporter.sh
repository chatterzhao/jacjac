#!/bin/bash
# 「点 / 拖 / 滚」的**Client客户端**记录器：跑在一个终端窗口里，把收到的每个字节写进
# /tmp/ac-pointer-out.txt。打开**鼠标追踪**（SGR 编码）之后，终端会把鼠标事件当字节送出来：
#
#   按下 \x1b[<0;X;YM   拖动 \x1b[<32;X;YM   松开 \x1b[<0;X;Ym   滚轮 \x1b[<64/65;X;YM
#
# 用法： open -a Terminal scripts/pointer-reporter.sh   （并确认它是**前台应用**）
# ⚠️ 鼠标事件落在**坐标所在的那个窗口**（键盘才是送给焦点 ✗），所以测试里的坐标要对准这个窗口。
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
printf '\033]0;AC-POINTER-REPORTER\007'
stty raw -echo
clear
echo "== 点/拖/滚的字节都会写进 /tmp/ac-pointer-out.txt =="
/usr/bin/python3 "$HERE/tty-byte-reporter.py" /tmp/ac-pointer-out.txt --mouse
stty sane
