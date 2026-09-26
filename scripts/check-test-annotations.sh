#!/bin/bash
# 每条测试函数都得有 @Test ✓✓（2026-09-25 加，第 15 条守卫）。
#
# 为什么要有它 ✓（两个**真实**例子，都在同一天撞到）：
#   ① 我自己给 `CapturerFallbackTest` 插新测试时，**吃掉了上面那条的 `@Test`** ✗ ——
#      于是那条测试**静默不跑**了 ✗，而它正是我为你那个反馈（"开好了还提醒去开权限"）写的那条 ✓；
#      补回注解之后它**立刻红了** ✓ —— 而它是对的红 ✓（我的新文案改了措辞，它的断言过时了 ✓）。
#   ② 顺手全仓扫了一遍，又逮到一条 ✓：`AcpWiringE2ETest.kt:375` 也是**没有 `@Test`** ✗
#      —— 一条从来没跑过的测试 ✓。
#
# 这类问题的可怕之处 ✓：**它看起来在测** ✓ —— 测试文件在 ✓、函数名字写得像模像样 ✓、
# 全量跑起来也是绿的 ✓ —— 而那条**根本没执行** ✗。正是本项目最忌讳的那类（"看起来成功了" ✓）。
#
# 规矩很简单 ✓：`fun \`…\`` 的**前 3 行**里必须出现 `@Test` ✓（允许中间夹注解/注释 ✓）。
set -u
cd "$(dirname "$0")/.."
# ⚠️ Windows（Git Bash / MSYS）上 Python 的 stdout 默认是 GBK ✗✓（2026-09-26 实测 ✓）：
# 下面带 ✅/❌ 的 print 会抛 UnicodeEncodeError ✓ —— **守卫自己崩了**，
# 看起来像"检查失败" ✗（其实一个检查都没跑 ✓）。钉成 UTF-8 ✓。
export PYTHONIOENCODING="${PYTHONIOENCODING:-utf-8}"
bad=0
while IFS= read -r f; do
    case "$f" in */build/*) continue ;; esac
    python3 - "$f" <<'PY' || bad=1
import re, sys
path = sys.argv[1]
lines = open(path, encoding='utf-8').read().split('\n')
for i, l in enumerate(lines):
    if re.match(r'\s*fun `', l):
        window = [x.strip() for x in lines[max(0, i - 3):i] if x.strip()]
        if '@Test' not in window:
            print('  ❌ %s:%d 这条测试没有 @Test —— 它**不会跑**：%s' % (path, i + 1, l.strip()[:70]))
            sys.exit(1)
PY
done < <(find . -name '*Test.kt' -not -path '*/build/*' 2>/dev/null)
if [ "$bad" -ne 0 ]; then
    echo "  测试函数缺 @Test —— 它会静默不跑 ✗。补上注解再提交 ✓（或者确认它本来就不该跑，那就删掉 ✓）。"
    exit 1
fi
echo "  ✅ 每条测试函数都带 @Test（扫了所有 *Test.kt ✓）"
