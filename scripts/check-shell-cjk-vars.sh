#!/usr/bin/env bash
#
# 守卫：shell 里 `$VAR` **紧跟非 ASCII 字符**会被 bash 当成变量名的一部分。
#
# 实测踩过三次（第三次就在这个项目里，而它早就写在验证手册上了）：
#   echo "打包 $VERSION（元数据…）"     → VERSION（: unbound variable
# 报错长得像"变量没定义"，很难往"中文括号"上想。
#
# **光记手册拦不住这个错 —— 必须由机器拦。**
#
# ⚠️ 第一版是用 `grep -P` 写的，而 **macOS 的 BSD grep 不支持 -P** ——
# 于是它**永远返回"通过"**，是个假守卫（我故意种错试出来的）。
# 所以这里用 python3 扫。
set -uo pipefail
# ⚠️ Windows（Git Bash / MSYS）上 Python 的 stdout 默认是 GBK ✗✓（2026-09-26 实测 ✓）：
# 脚本里带 ✅/❌ 的 print 会抛 UnicodeEncodeError ✓ —— **守卫自己崩了**，
# 看起来像"检查失败" ✗（其实一个检查都没跑 ✓）。钉成 UTF-8 ✓（macOS/Linux 本来就 UTF-8 ✓）。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"
cd "$(dirname "$0")/.." || exit 2

python3 - <<'PY'
import pathlib, re, sys

# 只看 scripts/ 下的 shell 脚本；跳过本文件自己（下面那行注释里就有反例）
pat = re.compile(r'\$[A-Za-z_][A-Za-z0-9_]*(?=[^\x00-\x7F])')
bad = []
files = sorted(pathlib.Path('scripts').glob('*.sh')) + sorted(pathlib.Path('scripts').glob('*.sh.example'))
for f in files:
    if f.name == 'check-shell-cjk-vars.sh':
        continue
    for i, line in enumerate(f.read_text(errors='replace').splitlines(), 1):
        if line.lstrip().startswith('#'):
            continue
        if pat.search(line):
            bad.append((str(f), i, line.strip()[:90]))

if bad:
    print('❌ 有 $VAR 后面紧跟非 ASCII 字符的写法（bash 会把它当成变量名的一部分）：')
    for f, i, l in bad[:8]:
        print(f'     {f}:{i}  {l}')
    print('     改成 ${VAR}（加花括号）')
    sys.exit(1)
print('✅ shell 里没有「$VAR 紧跟中文」的写法')
PY
