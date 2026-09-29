#!/usr/bin/env bash
#
# Gitee 附件名的**规范化比较** —— 一处实现，供发布脚本和守卫共用。
#
# ## 为什么需要它（2026-09-29 实测踩到 ✓）
#
# **Gitee 会把附件名里的 `+` 规范化成一个空格** ✗✓：
#
# ```
#   本地文件            AirControl-macos11+-silicon-0.2.0.dmg   ✓（`+`）
#   Gitee 报回来的附件名 AirControl-macos11 -silicon-0.2.0.dmg   ✓（**真空格**）
#   Gitee 给的下载地址   …/AirControl-macos11%20-silicon-….dmg   ✓（`%20` 只是 URL 里的写法）
# ```
#
# 而 `publish-public.sh` 的"同名附件就跳过"原来是拿**本地名**去 `grep -Fxq`
# 精确比**它报回来的名** ✗ ⇒ **永远比不上** ✓ ⇒ 每次重跑都**再挂一份同名附件** ✗。
# 实测后果：v0.2.0 的 dmg 在 Gitee 上挂了**两条**（`assets` 里两个一模一样的名字 ✓）——
# 而 GitHub 那条路是 `--clobber` ✓，不受影响 ✓。
#
# Gitee **没有附件级删除接口**（`assets` 里只有 name / browser_download_url，没有 id ✓），
# 所以一旦重传，多出来的那份**删不掉** ✗ ⇒ 这个判据必须**在上传之前**就正确 ✓。
#
# ## 规矩
#
# * 比较**两边都规范化**（不能只规范化一边 ✓ —— 那正是原来的错 ✗）；
# * 用 `grep -Fx`（**整行、定长字符串** ✓）—— 别用子串匹配 ✗：
#   附件名之间常常只差平台后缀，子串匹配会把 `…-0.2.0.dmg` 当成 `…-x64-0.2.0.dmg` ✓；
# * **空清单返回"不在"** ✓ —— "查不到"绝不能当成"都在" ✗（那是本项目踩过多次的坑 ✓）。
#
# 用法（`publish-public.sh` 与 `scripts/check-gitee-asset-skip.sh` 各一处 ✓）：
#
#   . "$REPO_ROOT/scripts/lib-gitee-assets.sh"
#   if gitee_asset_present "$existing_names" "$name"; then …跳过…; fi

# 把名字（或一整份多行清单 ✓）里的 `+` 换成空格 —— 与 Gitee 的规范化对齐。
gitee_asset_norm() { printf '%s' "$1" | tr '+' ' '; }

# 用法：gitee_asset_present <已有附件名清单，多行> <本地文件名>
# 返回 0 = 清单里已经有它（**别重传** ✓）；1 = 没有（该传 ✓）。
gitee_asset_present() {
    gitee_asset_norm "$1" | grep -Fxq "$(gitee_asset_norm "$2")"
}
