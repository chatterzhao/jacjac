#!/usr/bin/env bash
#
# 扫"看起来像真实主机 IP"的串。命中打印并退出 1；出错退出 2。
#
# ⚠️ **规则本体在 scripts/scan-ips.py**，这里只是薄包装。
# 为什么不把 python 内联在这里：`python3 - <<'PY'` 会**用 stdin 装程序** ——
# 于是管道里的数据（我们要扫的内容）**根本读不到**，而且 `printf` 会拿到 SIGPIPE（退出码 141），
# 表现成"扫描器执行失败"。**实测撞到过**（0.1.54 的第二次发布）。
set -uo pipefail
cd "$(dirname "$0")/.." || exit 2
exec python3 scripts/scan-ips.py "$@"
