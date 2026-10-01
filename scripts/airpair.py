#!/usr/bin/env python3
"""走一遍 AirControl 的**配对握手**，把设备令牌打出来 ✓。

## ⚠️⚠️ **2026-10-01 的实测结论：这条路【没走通 ✗】，而原因【查到了 ✓】**

**先说来龙去脉 ✓**，免得下一个人重挖一遍 ✗：

### 试过的两条路，各自卡在哪 ✗

| 试法 | 现象 | 原因 |
|---|---|---|
| **把码放在 `?pin=` 查询串里**<br>（`acws.py` 就是这么干的 ✓） | ✅ **认证过了 ✓**、`input` 能力帧收到了 ✓、**画面推了 362 帧 ✓** | ⚠️ **但服务端直接把这次连接当成"已认证" ✓ ⇒ 【根本不走配对 ✗】⇒ 不建 `devices.tsv` ✗、不发 `Paired` ✗** |
| **不带 `?pin=`、把码放进 `hello`** ✓ | 服务端**确实收到了** ✓：<br>`/screen 收到控制帧 type=hello {"pin":"6608",…}` ✓ | ✗ 判 **`拿码=false`** ⇒ 卡在**码的校验**上 |

### 那个 `拿码=false` 最可能是什么 ✗

**码过期了** ✓ —— 临时码**3 分钟就作废** ✓（`connect.txt` 上自己写着 ✓），
而我读它、起脚本、等审批，中间**超了 3 分钟** ✗✓。

**⇒ 下一次要试的话 ✓，正解是【先把永久码换出来** ✓**】**（服务进程里按 `d` ✓，
日志里那句「按 d 换一个」✓）—— **永久码不过期 ✓**，然后再用 `hello` 那条路 ✓。

### ⚠️ 还有一条【别搞混 ✗】

**`?pin=` 那条路"连上了、画面也来了"，【不等于"配对成功"】✗** ——
它只是**一条认证过的会话** ✓，**没有设备令牌** ✓ ⇒ **App 那边照样显示"连接码已失效"** ✓
（因为自动重连要的是令牌 ✓）。

## ⚠️⚠️ 而后来【读到代码了 ✓，答案比"码过期"更硬** ✗**】

`daemon/src/main/kotlin/dev/aircontrol/daemon/Main.kt:1016` ✓：

```kotlin
when (val msg = decodeMessageOrNull(first.readText())) {   // ← 读【第一条】消息当 Hello ✓
    is Hello -> { … 令牌 → 永久码 → 临时码 三条路 … }
```

**⇒ 而带 `?pin=` 连接时，服务端【已经把它当成 `/screen` 附着** ✓**】** ——
那条 `hello` 于是落到 `:1965` 的「收到控制帧」日志里 ✗
（**实测日志里确实就是这一句** ✓：`/screen 收到控制帧 type=hello {…}` ✓）
**⇒ 它【再也到不了配对分支** ✗**】。**

**⚠️ 所以这不只是"码过期" ✗ —— 是【两条路互斥 ✓】：**
* **`?pin=`** ⇒ 会话 ✓、画面 ✓（实测推了 362 帧 ✓），**但没有令牌** ✗
  （**它就是"临时码连一次"那条路 ✓**）；
* **要令牌** ⇒ **必须让 `hello` 当【第一条】消息** ✓ ——
  **而那样握手就【不带码** ✗**】** ⇒ 卡在认证上 ✓
  （实测那句是 `拿码=false` ✓，**而这一句【还没解释清** ✗**】**）。

**⇒ 老实说：这一条【没走完 ✗】。**
上面的行号是**读出来的** ✓、日志是**实测的** ✓ ——
**但"到底怎么才能拿到令牌"【还不知道 ✗】。**
**别把这份文件当成"接着跑就行"** ✗ ——
**它是一份【已经排除掉两条路的记录** ✓**】。**

## 为什么还是把它留下来 ✓

**它把上面这些【一次问清楚** ✓**】**：会话怎么开 ✓、帧怎么编解 ✓、
`hello` 发出去之后服务端【认不认** ✓**、日志里会留下哪一句 ✓ ——
这些都是**重新挖一遍要花一晚上的东西** ✓。

**⚠️ 而"脚本本身是对的、只差一个不过期的码"这句【我收回** ✗**】** ——
**照上面那条，光换码【解决不了** ✗**】**（两条路互斥 ✓）。

## 用法 ✓

    python3 scripts/airpair.py <host> <port> <pin> [deviceId] [--show-token]

**⚠️ 码要现拿现用** ✓（临时码 3 分钟 ✓）；要么先用永久码 ✓。
**它会在需要人点头时等你** ✓ —— 终端里按 `y` ✓，或者 `echo y > <实例目录>/approve` ✓。

## ⚠️ 令牌是【凭据】✗✓

**它等于"这台设备的钥匙"** ✓。所以**默认只打前 12 位** ✓，
要完整的得显式加 `--show-token` ✓ —— **免得它顺手落进某份日志里** ✗。
"""
import base64
import json
import os
import socket
import struct
import sys
import time

PROTOCOL_VERSION = 1  # 和 CLIENT_PROTOCOL_VERSION 对不上时服务端会明说「该升级 App 了」✓


def connect(host, port, path):
    s = socket.create_connection((host, port), timeout=20)
    key = base64.b64encode(os.urandom(16)).decode()
    s.sendall(
        (
            f"GET {path} HTTP/1.1\r\nHost: {host}:{port}\r\nUpgrade: websocket\r\n"
            f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
            f"Sec-WebSocket-Version: 13\r\n\r\n"
        ).encode()
    )
    buf = b""
    while b"\r\n\r\n" not in buf:
        chunk = s.recv(4096)
        if not chunk:
            raise SystemExit("  ✗ 连接被关闭（握手没完成）")
        buf += chunk
    head, _, rest = buf.partition(b"\r\n\r\n")
    if b"101" not in head.split(b"\r\n")[0]:
        raise SystemExit("  ✗ 不是 101 Switching Protocols：" + head.split(b"\r\n")[0].decode(errors="replace"))
    return s, rest


def send_text(s, text):
    payload = text.encode()
    mask = os.urandom(4)
    n = len(payload)
    if n < 126:
        header = struct.pack("!BB", 0x81, 0x80 | n)
    elif n < 65536:
        header = struct.pack("!BBH", 0x81, 0x80 | 126, n)
    else:
        header = struct.pack("!BBQ", 0x81, 0x80 | 127, n)
    masked = bytes(b ^ mask[i % 4] for i, b in enumerate(payload))
    s.sendall(header + mask + masked)


def recv_frame(s, buf):
    """收一个帧 ✓ —— 返回 (opcode, payload, 剩下的 buf) ✓。"""
    while len(buf) < 2:
        buf += s.recv(65536)
    b0, b1 = buf[0], buf[1]
    opcode = b0 & 0x0F
    masked = b1 & 0x80
    n = b1 & 0x7F
    need = 2
    if n == 126:
        need += 2
    elif n == 127:
        need += 8
    if masked:
        need += 4
    while len(buf) < need:
        buf += s.recv(65536)
    if n == 126:
        n = struct.unpack("!H", buf[2:4])[0]
        off = 4
    elif n == 127:
        n = struct.unpack("!Q", buf[2:10])[0]
        off = 10
    else:
        off = 2
    if masked:
        off += 4
    while len(buf) < off + n:
        buf += s.recv(65536)
    payload = buf[off : off + n]
    return opcode, payload, buf[off + n :]


def main():
    if len(sys.argv) < 4:
        raise SystemExit(__doc__.strip().split("## 用法 ✓")[1].split("**它会在")[0].strip())
    host, port, pin = sys.argv[1], int(sys.argv[2]), sys.argv[3]
    device_id = sys.argv[4] if len(sys.argv) > 4 else "iOSTestDevice0001"
    show = "--show-token" in sys.argv

    # ⚠️⚠️ **查询串里【不许带 `?pin=`】** ✗✓（2026-10-01 实测的 ✓）——
    # 带上它确实能【认证成功 ✓】、画面照推 ✓（实测推了 362 帧 ✓），
    # **可服务端会把这次连接当成"已认证"** ✓ ⇒ **根本不走配对** ✗
    # ⇒ 不建 `devices.tsv` ✗、不发 `Paired` ✗ ⇒ **白连一场** ✓。
    # ⇒ **码必须放进 `hello`** ✓ —— 那才是"请求配对"那条路 ✓。
    s, buf = connect(host, port, "/screen")
    print(f"  ✓ 已连上 ws://{host}:{port}/screen（**故意不带 ?pin=** ✓，码走 hello ✓）")

    hello = json.dumps(
        {
            "type": "hello",
            "pin": pin,
            "clientName": "配对脚本（airpair.py）",
            "protocol": PROTOCOL_VERSION,
            "version": "0.2.4",
            "deviceId": device_id,
            "token": "",
        },
        ensure_ascii=False,
    )
    send_text(s, hello)
    print(f"  → 已发 hello（deviceId={device_id} ✓，码=**已发** ✓）")
    print("  ⚠️ 服务端那边要有人点头 ✓：终端里按 y ✓，或者：")
    print(f"       echo y > <实例目录>/approve      # 例如 /tmp/ac-and/approve ✓")

    deadline = time.time() + 150
    token = None
    while time.time() < deadline:
        s.settimeout(max(1.0, deadline - time.time()))
        try:
            opcode, payload, buf = recv_frame(s, buf)
        except socket.timeout:
            break
        if opcode == 0x8:
            print("  ✗ 服务端关了连接（多半是没批准 / 或者码不对 ✓）")
            break
        if opcode != 0x1:
            continue  # 二进制帧（jpeg）不看 ✓
        try:
            msg = json.loads(payload.decode())
        except Exception:
            continue
        t = msg.get("type")
        print(f"  ← {t}  {json.dumps({k: v for k, v in msg.items() if k != 'type'}, ensure_ascii=False)[:150]}")
        if t == "paired":
            token = msg.get("token")
            break
        if t == "error":
            print("  ✗ 服务端给了 error ⇒ 配对没成 ✓（上面那条就是原因 ✓）")
            break

    if token:
        print()
        print("  ✅ 拿到设备令牌了 ✓")
        print(f"     长度 {len(token)} ✓")
        print(f"     前 12 位 {token[:12]}…" + ("" if show else "（要完整的加 --show-token ✓）"))
        if show:
            print(f"     token:{host}:{port}\t{token}")
    else:
        print()
        print("  ✗ 没拿到令牌 ✗ —— 上面那几行就是过程 ✓")
        sys.exit(1)


if __name__ == "__main__":
    main()
