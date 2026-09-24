#!/usr/bin/env bash
# 盯住"**测试/临时的大文件混进仓库**"—— 2026-09-23 真发生过一次 ✗。
#
# 事故经过 ✓：我为了让"断点续传"能真机验，在工作区造了一个 **29MB** 的 `resume-e2e.bin` ✓，
# 提交时用的是 `git add -A` ✗ —— 它**一起被提交了** ✗✓。仓库胖了 29MB ✓，
# 而 `git status` 看着一切正常 ✓（它就是个"新文件" ✓）。
#
# 判据（一句话）✓：**仓库里不该有超过 [LIMIT] 的大文件**，除了**明知故犯**的 `vendor/`
#（那里放的是 tmux 之类的随包素材 ✓ —— 它们是**故意的** ✓，而且各有来源与许可证 ✓）。
#
# ⚠️ 这条守卫**只报事实**（哪个文件、多大 ✓）—— 不猜它该不该在 ✓：
# 真要放个大文件，就把它挪进 `vendor/` ✓ 或者说明清楚 ✓。
set -u

if ! git rev-parse --git-dir >/dev/null 2>&1; then
  echo "不是 git 仓库，跳过"
  exit 0
fi

LIMIT_BYTES=$((8 * 1024 * 1024))   # 8MB：够宽松（源码不可能到这个量级 ✓），又能拦住"顺手加的大文件" ✓
bad=0
count=0
while IFS=$'\t' read -r size path; do
  [ -n "${path:-}" ] || continue
  count=$((count + 1))
  case "$path" in
    vendor/*) continue ;;   # 随包素材是故意的 ✓（见上面的注释 ✓）
  esac
  if [ "$size" -gt "$LIMIT_BYTES" ]; then
    bad=$((bad + 1))
    echo "❌ $(awk -v s="$size" 'BEGIN{printf "%.1fMB", s/1048576}')  $path"
  fi
done < <(git ls-files -z | xargs -0 -n1 -I{} sh -c 'printf "%s\t%s\n" "$(wc -c < "{}" | tr -d " ")" "{}"' 2>/dev/null | sort -rn | head -40)

if [ "$bad" -gt 0 ]; then
  echo "有 $bad 个超过 8MB 的文件 —— 别往下走。"
  echo "  （要放就放进 vendor/ ✓ 那里是随包素材 ✓；测试用的大文件请加进 .gitignore ✓）"
  exit 1
fi
echo "✅ 扫了最大的 $count 个文件，没有超过 8MB 的（vendor/ 除外）"
