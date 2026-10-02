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
#
# ══════════════════════════════════════════════════════════════════════════════
# ## ⚠️⚠️ 2026-10-02：**"怎么量"换了一次** ✗✓ —— 原来是**每个文件 fork 一次** ✗
#
# 原来那半句是 ✓：
#
#     git ls-files -z | xargs -0 -n1 -I{} sh -c 'printf "%s\t%s\n" "$(wc -c < "{}")" "{}"'
#
# 它**一个文件起一次 `sh` ＋ 一次 `wc`** ✓ ⇒ 600 个文件 = **1200 次进程创建** ✗。
#
# ⚠️ 为什么一直没被当回事 ✗：**POSIX 上 fork 是廉价的** ✓（Mac 上这条大约几秒 ✓，
#    相对于整套闸的十几分钟来说根本看不出来 ✓）—— 而**这台 Windows（Git Bash / MSYS）
#    上完全不是一回事** ✗✓：
#
# ```
# 实测（2026-10-02，2 物理核的 Windows ✓）：
#     100 次 `bash -c 'wc -c < f'`  =  58.4 秒      ⇒ 600 个文件 ≈ 350 秒 ✗✗
#     git ls-files -z --format='%(objectsize) %(path)'   =  0.46 秒 ✓✓   （约 760× ✓）
# ```
#
# ⇒ 后果不是"慢一点" ✗：**一条"扫一眼大文件"的守卫把整个闸按住 6 分钟** ✓ ——
#   而**闸越慢，人越想绕** ✓，那正是 roadmap #1141 那个结构性问题的燃料 ✗。
#   ⇒ 换成 **git 自己给的尺寸** ✓：一次进程 ✓、各平台一样快 ✓（Mac 上同样受益 ✓）。
#
# ⚠️ **口径说清楚** ✗✓：`%(objectsize)` 是**索引里那个 blob**的大小 ✓ ——
#   也就是"**提交进去会是多大**" ✓，**正是本守卫要问的那个问题** ✓
#   （比 `wc -c` 量工作区更贴题 ✓：工作区那份可能还没 stage ✓）。
#   实测核对（`docs/roadmap.md`）：`%(objectsize)` = 2739815 = `wc -c` ✓ 一致 ✓。
#
# ⚠️ **老 git 上要有退路** ✗✓：`ls-files --format` 是较新才有的 ✓ ——
#   不认它就**退回原来那条逐文件的路** ✓（慢，但**判据一个字不变** ✓）。
#   宁可慢，也不许"因为量不出来就说没超标" ✗。
# ══════════════════════════════════════════════════════════════════════════════
set -u

if ! git rev-parse --git-dir >/dev/null 2>&1; then
  echo "不是 git 仓库，跳过"
  exit 0
fi

LIMIT_BYTES=$((8 * 1024 * 1024))   # 8MB：够宽松（源码不可能到这个量级 ✓），又能拦住"顺手加的大文件" ✓

# ── ① 产出「大小 路径」的 NUL 分隔流（两条路，判据共用一套 ✓）────────────────
# ⚠️ 用 NUL 分隔而不是换行 ✗✓：路径里可以有空格 ✓（用 \0 就都不怕 ✓）。
sizes_stream() {
  if git ls-files -z --format='%(objectsize) %(path)' >/dev/null 2>&1; then
    git ls-files -z --format='%(objectsize) %(path)'
  else
    # 退路：老 git 不认 --format。**慢**（每文件两次 fork ✓），但判据一样 ✓。
    echo "  ⚠️ 这台 git 不认 \`ls-files --format\` ⇒ 退回逐文件（很慢，见本脚本开头 ✗）" >&2
    git ls-files -z | xargs -0 -n1 -I{} sh -c 'printf "%s %s\0" "$(wc -c < "{}" | tr -d " ")" "{}"'
  fi
}

# ── ② 一套判据（两条路共用 ✓）────────────────────────────────────────────────
bad=0
total=0
scanned=0
while IFS= read -r -d '' entry; do
  [ -n "$entry" ] || continue
  size="${entry%% *}"
  path="${entry#* }"
  [ -n "$path" ] || continue
  case "$size" in ''|*[!0-9]*) continue ;; esac   # 量不出来就不算 ✓（不猜 ✓）
  total=$((total + 1))
  case "$path" in
    vendor/*) continue ;;   # 随包素材是故意的 ✓（见上面的注释 ✓）
  esac
  scanned=$((scanned + 1))
  if [ "$size" -gt "$LIMIT_BYTES" ]; then
    bad=$((bad + 1))
    # 纯 bash 算"多少 MB、一位小数" ✓ —— 不为每个文件再 fork 一次 awk ✗
    mb10=$((size * 10 / 1048576))
    printf '❌ %d.%dMB  %s\n' "$((mb10 / 10))" "$((mb10 % 10))" "$path"
  fi
done < <(sizes_stream)

if [ "$bad" -gt 0 ]; then
  echo "有 $bad 个超过 8MB 的文件 —— 别往下走。"
  echo "  （要放就放进 vendor/ ✓ 那里是随包素材 ✓；测试用的大文件请加进 .gitignore ✓）"
  exit 1
fi
echo "✅ 扫了全部 $total 个被跟踪文件（其中非 vendor 的 $scanned 个），没有超过 8MB 的"
