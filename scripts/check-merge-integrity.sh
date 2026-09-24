#!/usr/bin/env bash
# 盯住"**假合并**"—— 2026-09-23 真发生过一次 ✗。
#
# 事故经过 ✓：`git merge … | tail -1` 把失败信息藏掉了 ✗（只看见最后一行 ✓），
# 我以为合并成功了 ✓，接着 `git commit -m "merge: 界面上的断点续传"` ✗ ——
# 结果那**不是**一个 merge 提交 ✓（只有一个父 ✓：git 没完成合并就不会造 merge 提交 ✓），
# 分支对已有文件的改动**一个都没进来** ✗（`DeviceSession.kt` / `AirSession.kt` / `roadmap.md` ✓）。
# 当时是"数 roadmap 条目数"（#182 记 0 条 ✓）才发现的 ✓ —— 不能每次都靠运气 ✓。
#
# 判据（一句话）✓：**标题写着 `merge:` 的提交，必须是真的合并（恰好两个父）** ✓。
#   假合并的树 = 只把"新文件"放进去了 ✓，已有文件的改动**静静消失** ✗，
#   而 `git log` 里看起来完全正常 ✗ —— 这正是它危险的地方 ✓。
#
# 想故意留一个"看起来像合并但不是"的提交？把标题改掉就行 ✓（别写 `merge:` ✓）。
# 另外：合并失败时工作区会留下冲突/未合并状态 ✓ —— **别用 `git merge … | tail -1` 看结果** ✗。
#
# ⚠️ **只看最近 [SCAN] 个提交** ✓：历史上还有两个更早的假合并
#  （`f414f5c` "merge: 发布脚本的代理回退"、`2c429d5` "merge: macOS 双击安装体验" ✓）——
#   它们**后面都紧跟着一次真合并** ✓，所以活没丢 ✓（已逐个核过：`lib-network.sh` 在且被两个脚本
#   引用 ✓、`StatusWindow.kt` 在且 `jpackage` 里只剩"不要加 UIElement"的注释 ✓）。
#   既成事实改不了 ✓（main 的历史不重写 ✓），所以守卫只盯**还能改的**最近这一段 ✓。
set -u

# 扫最近多少个提交（够抓住"刚刚那次合并出问题" ✓，又不至于把历史旧账翻出来 ✓）
SCAN=15

if ! git rev-parse --git-dir >/dev/null 2>&1; then
  echo "不是 git 仓库，跳过"
  exit 0
fi

checked=0
bad=0
while read -r H; do
  [ -n "$H" ] || continue
  subject=$(git log -1 --format=%s "$H" 2>/dev/null)
  case "$subject" in
    merge:*|Merge:*) ;;
    *) continue ;;
  esac
  checked=$((checked + 1))
  parents=$(git log -1 --format=%P "$H" | wc -w | tr -d ' ')
  if [ "$parents" != "2" ]; then
    bad=$((bad + 1))
    echo "❌ $H 标题写着 merge 但**只有 $parents 个父** —— 这是假合并 ✗"
    echo "   标题：$subject"
    echo "   （分支的改动很可能没进来 ✓ —— 用 git log --oneline $H^..feat/screen-input 之类核一遍 ✓）"
  fi
done < <(git log --format=%H -n "$SCAN" 2>/dev/null)

if [ "$bad" -gt 0 ]; then
  echo "有 $bad 个假合并 —— 别往下走。"
  exit 1
fi
echo "✅ 最近 $checked 个 merge: 提交都是真的合并（两个父）"
