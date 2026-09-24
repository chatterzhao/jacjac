#!/usr/bin/env bash
# 在 Windows 上跑一条命令，并**保证输出是 UTF-8**（中文/本地化输出不再变成乱码）。
#
# ## 为什么需要它（2026-09-24 实测）
#
# 直接 `ssh <win> 'cmd /c "query session"'` 拿到的是**系统 ANSI 代码页**（中文机器 936）的字节：
#
#     �Ự��            �û���                   ID  ״̬    ����        �豸
#
# 在我这边按 UTF-8 读 → 全是乱码，**连"会话是不是 Active"都看不出来** ✗ ——
# 而那一轮我正需要它来判断"有没有可注入的桌面"。
#
# ## 配方来源：参考项目 rustdesk（`references/rustdesk`）
#
# `src/server/terminal_helper.rs` 的 `utf8_shell_args()` 是这么做的：
#   - `cmd.exe`        → `/K "chcp 65001 >NUL"`
#   - `pwsh`/`powershell` → `-NoLogo -NoExit -Command "chcp.com 65001 > $null;
#                            [Console]::InputEncoding = [Console]::OutputEncoding = UTF8"`
# 另外 `installer_handoff.rs` 里用的是 **chcp.com 的绝对路径** + `> nul || exit /b <码>`：
# 既躲开 PATH 被劫持，也让"设编码失败"变成**明确退出码**而不是悄悄继续 ✓。
#
# 这里取它的形：**先 chcp 65001，再跑命令**；PowerShell 那条同时设 Input/OutputEncoding。
# ⚠️ 注意：`chcp` 改的是**这个控制台**的代码页 —— 只影响本次命令 ✓（不动用户那个窗口 ✓）。
#
# ## 用法
#
#     ./scripts/win-run.sh 'query session'                 # 走 cmd
#     ./scripts/win-run.sh --ps 'Get-Process | Select -First 3'   # 走 PowerShell
#
# ⚠️ PowerShell 那条会往 **stderr** 写一行 `#< CLIXML` —— 那是它在"输出被重定向"时的
# 包装格式 ✓（不是错误 ✓）。真正的报错还会照常出现在后面 ✓，所以这里**不过滤**它 ✓
#（过滤掉就等于把真错误也一起吞了 ✗）。
#
# 主机名默认 `winos-c`，可用 `AIRCONTROL_WIN_HOST` 覆盖 ✓。
set -u

HOST="${AIRCONTROL_WIN_HOST:-winos-c}"
mode="cmd"
if [ "${1:-}" = "--ps" ]; then mode="ps"; shift; fi
CMD="$*"
if [ -z "$CMD" ]; then
  echo "用法: $0 [--ps] <命令>" >&2
  exit 2
fi

case "$mode" in
  cmd)
    # 注意 `chcp 65001 >nul` 必须和命令在**同一个 cmd 里**（用 && 串起来）——
    # 分成两条 ssh 调用的话，第二条又是新控制台，白设 ✓。
    exec ssh -o ConnectTimeout=15 "$HOST" "cmd /c \"chcp 65001 >nul && $CMD\""
    ;;
  ps)
    # ⚠️ **不要在命令行里拼 PowerShell 代码**（2026-09-24 实测踩过）：
    # 里面的双引号会被远端 cmd 提前"闭合"✓ → 命令被拆坏 ✓ → 回来的是一句
    # **cp936 的错误信息** ✗（于是又变乱码 ✓，跟没修一样 ✓）。
    # 改用 `-EncodedCommand`：本地把脚本编成 **UTF-16LE + base64** ✓，
    # 命令行上只剩 `[A-Za-z0-9+/=]` ✓ —— 一个引号都不用 ✓✓
    #（这也是 PowerShell 自己的推荐做法 ✓）。
    # 编码设置**写在脚本里**（chcp 管控制台 ✓、[Console]::*Encoding 管它自己 ✓）。
    enc=""
    enc=$(python3 - "$CMD" <<'PYEOF'
import base64, sys
prelude = ("chcp.com 65001 > $null; "
           "[Console]::OutputEncoding=[System.Text.Encoding]::UTF8; "
           "[Console]::InputEncoding=[System.Text.Encoding]::UTF8; ")
sys.stdout.write(base64.b64encode((prelude + sys.argv[1]).encode("utf-16-le")).decode())
PYEOF
)
    exec ssh -o ConnectTimeout=15 "$HOST" "powershell -NoProfile -NoLogo -EncodedCommand $enc"
    ;;
esac
