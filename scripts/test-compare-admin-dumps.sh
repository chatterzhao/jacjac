#!/usr/bin/env bash
# compare-admin-dumps.py 的判据自测 —— **该红的会红吗**。
#
# ★ 为什么要有它（2026-10-05 立，被一次假阴性逼出来）：
#   那一刀把管理窗口改坏了（`lateinit property home has not been initialized`，
#   窗口根本打不开）。而两次 dump 都是【空的】（0 行 bounds），
#   两个空的一比 ⇒ 判据报「✅ 完全一致」⇒ **假阴性，我差点当成"改对了"**。
#   ⇒ 判据"该红的时候会不会红"，必须单独立一条测 —— 这和仓库里其它守卫是同一条规矩。
#
# 用法：bash scripts/test-compare-admin-dumps.sh [临时目录]
set -uo pipefail
TMP="${1:-/tmp/ac-cmp-selftest}"
rm -rf "$TMP"; mkdir -p "$TMP/good" "$TMP/empty"

# 造一份"好的"和一份"空的"
{
  echo "[diag] 窗口 bounds=0,0 100x100"
  echo "[diag]   JPanel  bounds=0,0 100x50  pref=100x50  min=100x50"
} > "$TMP/good/stdout.log"
: > "$TMP/empty/stdout.log"          # 一条 bounds 都没有 = 窗口没起来

fail=0
python3 scripts/compare-admin-dumps.py "$TMP/good" "$TMP/good" >/dev/null 2>&1
[ $? -eq 0 ] || { echo "  ❌ 两份一样的，判据却报了'变了'"; fail=1; }
python3 scripts/compare-admin-dumps.py "$TMP/good" "$TMP/empty" >/dev/null 2>&1
[ $? -eq 1 ] || { echo "  ❌ 【关键】一份是空的，判据没报错 —— 这个假阴性会让人把改坏的东西当成对的"; fail=1; }
python3 scripts/compare-admin-dumps.py "$TMP/empty" "$TMP/good" >/dev/null 2>&1
[ $? -eq 1 ] || { echo "  ❌ 【关键】基线是空的，判据没报错"; fail=1; }

if [ "$fail" -eq 0 ]; then
  echo "  ✅ 判据自测通过：一样的报 0；有空的报 1（两个方向都测了）"
else
  echo "  ❌ 判据自测不过"
fi
rm -rf "$TMP"
exit "$fail"
