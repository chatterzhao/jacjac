#!/usr/bin/env python3
"""把 CHANGELOG 里某一节压成**一句话**，输出成 JSON 字符串（带引号）。

## 为什么要它

App 的「检查更新」原来只告诉用户"有新版本"，**不说变了什么** ——
而 `latest.json` 里也**没有**这个字段。用户在手机上没法看 release 页面。

发布说明（GitHub/Gitee 的 Release 正文）用的是 CHANGELOG 那一整节，
这里把它压成一句话放进 `latest.json` 的 `notes` 字段。

## 用法

    scripts/release-notes-brief.py <版本号> [CHANGELOG 路径]

输出：`"修了 X；新增 Y"`（含引号，可直接往 JSON 里塞）。
找不到那一节时输出 `""`。
"""
import json
import re
import sys
from pathlib import Path

ver = sys.argv[1] if len(sys.argv) > 1 else ""
path = Path(sys.argv[2]) if len(sys.argv) > 2 else Path("dist/public-repo/CHANGELOG.md")

section = ""
if ver and path.is_file():
    collecting = False
    for line in path.read_text(encoding="utf-8").splitlines():
        if re.match(rf"^##\s*\[{re.escape(ver)}\]", line):
            collecting = True
            continue
        if collecting and line.startswith("## "):
            break
        if collecting:
            section += line + "\n"

# 压成一句话 —— **优先用这一节里的 `###` 小标题**。
#
# 为什么不用正文：正文是**按宽度折行的段落**，取前几行会切在句子中间
#（我第一版就是这么干的，得到"……特殊按键条；盖住 ——"这种半个句子 ✗）。
# 而小标题是**作者自己写的要点**，天然就是一句话一个意思。
headings, paragraphs = [], []
for raw in section.splitlines():
    t = raw.strip()
    if t.startswith("### "):
        headings.append(t[4:].strip())
    elif t.startswith("## ") or t.startswith("#"):
        continue
    elif t:
        paragraphs.append(t)

clean = lambda t: re.sub(r"\s+", " ", re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", t)).replace("**", "").replace("`", "").replace("~~", "").strip()

if headings:
    brief = "；".join(clean(h) for h in headings[:3])
else:
    # 没有小标题：退回到"第一段"（把折行的段落合成一段，而不是取前两行）
    first = []
    for t in paragraphs:
        if t.startswith(("-", "*", "+")) and first:
            break
        first.append(re.sub(r"^[-*+]\s+", "", t))
        if not t.startswith(("-", "*", "+")):
            break
    brief = clean(" ".join(first))

if len(brief) > 120:
    cut = brief[:120]
    for mark in ("。", "；", "，"):
        k = cut.rfind(mark)
        if k > 60:
            cut = cut[: k + 1]
            break
    brief = cut.rstrip("；，") + "…"

print(json.dumps(brief, ensure_ascii=False))
