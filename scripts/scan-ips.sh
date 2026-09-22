#!/usr/bin/env bash
#
# 扫"看起来像真实主机 IP"的串。命中就打印出来并退出 1。
#
# ## 为什么单独成一个脚本
#
# 这条规则原来**内联在 publish-public.sh 的 `scan_ips` 里**，于是
# **没法单测** —— 而它恰恰是需要单测的那种规则（见下面的误报）。
#
# ## 两类误报（都是实测撞到的，真实发版被它拦住过）
#
# ① `17.0.20.1` —— 这是 **jpackage 元数据里的 JDK 版本号**（`version="17.0.20.1"`），
#    四个段都 ≤255，所以旧规则把它当成合法 IP ✗，于是 **0.1.54 的发布被拦下**。
# ② `0.2.1.3` —— **压缩数据里的随机字节**碰巧长得像 IP（首段 0）。
#
# 做法：先排除这两类（首段为 0；紧跟在 `version` 之后的四段数字），再报其余的。
#
# 用法：scripts/scan-ips.sh <文件>   （没有参数则读 stdin）
set -uo pipefail

python3 - "${1:-}" <<'PY'
import re, sys

path = sys.argv[1] if len(sys.argv) > 1 else ""
try:
    text = open(path, "rb").read().decode("latin-1") if path else sys.stdin.buffer.read().decode("latin-1")
except OSError as e:
    print(f"读取失败：{e}", file=sys.stderr)
    sys.exit(2)

SAFE_PREFIX = (
    "192.0.2.", "198.51.100.", "203.0.113.",   # RFC 5737 文档专用
    "192.168.1.100", "10.0.0.1",               # 常见示例写法
)
SAFE_EXACT = {"127.0.0.1", "0.0.0.0", "255.255.255.255"}

# 紧跟在这些词后面的四段数字 = 版本号，不是 IP（实测：version="17.0.20.1"）
VERSIONISH = re.compile(r"(?i)version[\"'\s:=]{0,4}$")

bad = []
for m in re.finditer(r"\b(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\b", text):
    ip = m.group(0)
    if any(int(o) > 255 for o in m.groups()):
        continue                                # 不是合法 IP（版本号之类）
    if ip in SAFE_EXACT or any(ip.startswith(p) for p in SAFE_PREFIX):
        continue
    if m.group(1) == "0":
        continue                                # 首段 0 = 不是主机地址（压缩数据噪声）
    if VERSIONISH.search(text[max(0, m.start() - 40):m.start()]):
        continue                                # 版本号，不是地址
    bad.append(ip)

for ip in dict.fromkeys(bad):
    print(ip)
sys.exit(1 if bad else 0)
PY
