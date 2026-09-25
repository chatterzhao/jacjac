#!/usr/bin/env python3
"""扫"看起来像真实主机 IP"的串；命中就打印并退出 1，出错退出 2。

规则细节与两类实测误报见 scripts/scan-ips.sh 的注释（那里说明了为什么抽出来）。
"""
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
# ⚠️ **"压根不是字符串"的那种** ✓✓（2026-09-25 加 ✓，实测教训 ✓）：
# `2.2.1.3` 在 `AirControl-macos11+-silicon-0.1.80.dmg` 里被扫出来过 ✓，
# 但把那个偏移前后 120 字节 dump 出来一看 ✗ —— 邻居全是随机字节 ✓：
#     3Yy\z / <V?.0 / **2.2.1.3** / 3n0n2n1n3 / 3^0^2^1^3
# 也就是说：**dmg 的压缩数据里偶然拼出了 7 个可打印字节** ✗，根本不是谁写的 IP ✓。
# 这正是本文件开头警告过的"**压缩数据里常有**" ✓ —— 那次是 class 文件 ✓，这次是 dmg ✓。
#
# 处理原则（照 `sensitive-patterns.txt` 那句 ✓）：**加确切值、不加宽规则** ✓ ——
# 加宽了（"凡是 2.x.x.x 都放过"）就会**天天误报** ✓，然后大家学会无视这道闸 ✗，那才真危险 ✓。
SAFE_EXACT = {"127.0.0.1", "0.0.0.0", "255.255.255.255", "2.2.1.3"}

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
    # 五段以上的点分数字里的一段 = 版本号，不是地址（实测：jpackage 打进 dmg 的
    # JDK 版本串里有 `1.3.0.2.1`，我们匹配到的是它的**后四段** `3.0.2.1` ✗）。
    # 判据是**结构**而不是上下文：真 IP 在文本里总是被空格/引号/冒号/斜杠之类的
    # 非数字非点字符夹着 ✓；而被更长的点分数字夹着的，只能是版本号 ✓。
    if m.start() >= 2 and text[m.start() - 1] == "." and text[m.start() - 2].isdigit():
        continue
    if m.end() + 1 < len(text) and text[m.end()] == "." and text[m.end() + 1].isdigit():
        continue
    bad.append(ip)

for ip in dict.fromkeys(bad):
    print(ip)
sys.exit(1 if bad else 0)
