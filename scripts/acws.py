#!/usr/bin/env python3
"""**纯标准库**的 AirControl `/screen` 客户端 —— 没有手机/模拟器时驱动执行端用 ✓。

2026-09-26 加 ✓。动机：在 mac 上远程调 Windows 时**没有客户端可用** ✗
（模拟器起不来 ✓），而 `/screen` 通道的报文是明文的 ✓ —— 只依赖标准库就能直接驱动 ✓。

用法：
    python3 scripts/acws.py <host> <port> <pin> [命令...]
      click <nx> <ny> [left|right|middle]   # 归一化 0..1
      text <字符串>                          # 不带修饰键
      combo <mods+mods> <字符串>             # 带修饰键（如 ctrl）
      key <名称> [mods+mods]                 # 具名按键（ESC/TAB/ENTER…）
      read <秒>                              # 只读若干秒
    ACWS_GAP=0.03 …   # 连发（默认每条之间停 0.6 秒 ✓）

⚠️ **只发文本帧** ✓、不解 jpeg 帧 ✗ —— 验"指令到没到、执行端怎么说"足够 ✓。
"""
import base64, json, os, socket, struct, sys, time

def connect(host, port, path):
    s = socket.create_connection((host, port), timeout=15)
    key = base64.b64encode(os.urandom(16)).decode()
    s.sendall((f"GET {path} HTTP/1.1\r\nHost: {host}:{port}\r\nUpgrade: websocket\r\n"
               f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
               f"Sec-WebSocket-Version: 13\r\n\r\n").encode())
    buf = b""
    while b"\r\n\r\n" not in buf:
        chunk = s.recv(4096)
        if not chunk:
            raise SystemExit("连接被关闭")
        buf += chunk
    head, rest = buf.split(b"\r\n\r\n", 1)
    if b" 101 " not in head.split(b"\r\n")[0]:
        raise SystemExit("握手失败：" + head.decode(errors="replace")[:160])
    return s, rest

def send_text(s, text):
    data = text.encode()
    n = len(data)
    hdr = bytearray([0x81])
    if n < 126:
        hdr.append(0x80 | n)
    elif n < 65536:
        hdr.append(0x80 | 126); hdr += struct.pack(">H", n)
    else:
        hdr.append(0x80 | 127); hdr += struct.pack(">Q", n)
    mask = os.urandom(4); hdr += mask
    s.sendall(bytes(hdr) + bytes(b ^ mask[i % 4] for i, b in enumerate(data)))

def read_frame(s, buf):
    while len(buf) < 2:
        buf += s.recv(65536)
    b0, b1 = buf[0], buf[1]
    op, ln, idx = b0 & 0x0F, b1 & 0x7F, 2
    if ln == 126:
        while len(buf) < 4: buf += s.recv(65536)
        ln = struct.unpack(">H", buf[2:4])[0]; idx = 4
    elif ln == 127:
        while len(buf) < 10: buf += s.recv(65536)
        ln = struct.unpack(">Q", buf[2:10])[0]; idx = 10
    while len(buf) < idx + ln:
        buf += s.recv(65536)
    return op, buf[idx:idx + ln], buf[idx + ln:]

host, port, pin = sys.argv[1], int(sys.argv[2]), sys.argv[3]
cmds = sys.argv[4:]
path = f"/screen?pin={pin}&caps=jpeg&maxWidth=1280&maxFps=5"
s, buf = connect(host, port, path)
print(f"[ws] 已连上 ws://{host}:{port}{path.split('?')[0]} ✓")
s.settimeout(4)
t0 = time.time()
texts, frames = [], 0
while time.time() - t0 < 3:
    try:
        op, payload, buf = read_frame(s, buf)
    except socket.timeout:
        continue
    if op == 0x1:
        texts.append(payload.decode(errors="replace"))
        print("[ws] 文本帧:", payload.decode(errors="replace")[:300])
    elif op == 0x2:
        frames += 1
print(f"[ws] 3 秒内收到 文本帧 {len(texts)} 个 / 二进制帧 {frames} 个")
for c in cmds:
    parts = c.split()
    kind = parts[0]
    if kind == "click":
        msg = {"type": "click", "x": float(parts[1]), "y": float(parts[2]),
               "button": parts[3] if len(parts) > 3 else "left"}
    elif kind == "move":
        # ⭐ 只挪光标、不点击 ✓（光标模式用 ✓）：`move <nx> <ny>`（归一化 0..1 ✓）
        msg = {"type": "move", "x": float(parts[1]), "y": float(parts[2])}
    elif kind == "text":
        msg = {"type": "text", "text": " ".join(parts[1:])}
    elif kind == "combo":
        msg = {"type": "text", "text": " ".join(parts[2:]), "mods": parts[1].split("+")}
    elif kind == "key":
        msg = {"type": "key", "name": parts[1],
               "mods": parts[2].split("+") if len(parts) > 2 else []}
    elif kind == "read":
        # ⚠️ **秒数要是可选的** ✗✓（2026-09-26 修）：原来写的是 `float(parts[1])` ✗，
        # 于是裸写一个 `read` 就 IndexError ✓（在 lefi 上实测撞到 ✓）。
        time.sleep(float(parts[1]) if len(parts) > 1 else 2.0); continue
    else:
        print("[ws] 跳过未知命令:", c); continue
    send_text(s, json.dumps(msg))
    print("[ws] 已发送:", json.dumps(msg, ensure_ascii=False)[:160])
    time.sleep(float(os.environ.get("ACWS_GAP", "0.6")))
time.sleep(1.5)
s.close()
print("[ws] 完成 ✓")
