#!/bin/bash
# 「按键」的**Client客户端**记录器（Windows 版）：跑在一个终端窗口里，
# 把从 stdin 收到的每个字节立刻写进输出文件。
#
# 与 macOS/Linux 那份 `key-reporter.sh` 的**唯一区别**只是输出路径与解释器名字：
#   * macOS：/usr/bin/python3 + /tmp/ac-key-out.txt
#   * Windows：python（PATH 里那个）+ 用户目录下的文件
# 判据本身不变 —— **Client客户端自己报出来的字节**，不是"Server服务端说它发了"。
#
# ⚠️ 必须 `stty raw -echo`：不然 tty 是行缓冲的，TAB / 方向键要等到回车才送进来 ——
# 那样"按了没反应"和"键没到"就分不清了 ✗。
#
# 用法（Windows，需要一个真正的终端窗口）：
#   cmd /c start "AC-KEY-REPORTER" bash scripts/key-reporter-win.sh
# 然后确认那个窗口是**前台**（按键送给焦点）。
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${AIRCONTROL_KEY_REPORTER:-$HOME/ac-key-out.txt}"
printf '\033]0;AC-KEY-REPORTER\007'
stty raw -echo
clear
echo "== 收到的每个按键字节都会写进 $OUT =="
python "$HERE/tty-byte-reporter.py" "$OUT"
stty sane
