#!/usr/bin/env python3
"""把**从 stdin 收到的每个字节**立刻写进输出文件（不缓冲、不解释）。

用法：  python3 tty-byte-reporter.py <输出文件> [--mouse]

⚠️ 为什么单独一个文件、而不是写进 shell 脚本里的 heredoc：
`python3 - <<'PY' … PY` 会把**程序正文**喂给 stdin ✗ ——
于是程序一启动就把自己的源码读完、立刻 EOF 退出 ✗（实测踩到：
文件里只有一行 READY，之后什么都没记到，看起来像"鼠标事件根本没到" ✗）。
"""
import sys

out_path = sys.argv[1] if len(sys.argv) > 1 else "/tmp/tty-bytes.txt"
mouse = "--mouse" in sys.argv[2:]

out = open(out_path, "w")

if mouse:
    # 打开鼠标追踪（SGR 编码）：终端会把点/拖/滚当成字节序列送进来，于是能逐字节验 ✓
    sys.stdout.write("\033[?1003h\033[?1006h")
    sys.stdout.flush()

out.write("READY\n")
out.flush()

while True:
    b = sys.stdin.buffer.read(1)
    if not b:
        break
    out.write(repr(b) + "\n")
    out.flush()

if mouse:
    sys.stdout.write("\033[?1003l\033[?1006l")
    sys.stdout.flush()
