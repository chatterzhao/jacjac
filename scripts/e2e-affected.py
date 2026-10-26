#!/usr/bin/env python3
"""**改了哪些文件 ⇒ 该回归哪些 E2E 用例**（e2e/catalog.json 的 covers 匹配）。

为什么要它（2026-10-25）：用户定的规矩是「**不是每个功能变都全盘测试，只测试变化相关的**」
—— 而"变化相关"不能靠人记：catalog 里每条用例都写了 `covers`（文件 glob），
这里做一次确定的匹配，输出要跑的 id。

用法：
    python3 scripts/e2e-affected.py                 # 工作区 + 暂存区 + 未跟踪文件
    python3 scripts/e2e-affected.py --base develop  # 与某个 ref 比（含未跟踪文件）
    python3 scripts/e2e-affected.py path/a.kt ...   # 指定文件
    python3 scripts/e2e-affected.py --all           # 全量（这次"全盘梳理"才用）
    python3 scripts/e2e-affected.py --json          # 给机器读

退出码：0 = 正常（哪怕 0 条命中，也会明说）；2 = catalog/参数有问题。
"""
from __future__ import annotations

import argparse
import fnmatch
import json
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CATALOG = os.path.join(ROOT, "e2e", "catalog.json")


def sh(cmd: list[str]) -> str:
    try:
        return subprocess.run(
            cmd, cwd=ROOT, check=True, capture_output=True, text=True
        ).stdout
    except (subprocess.CalledProcessError, FileNotFoundError):
        return ""


def changed_files(base: str | None) -> list[str]:
    files: list[str] = []
    if base:
        files += sh(["git", "diff", "--name-only", f"{base}..."]).splitlines()
    else:
        # HEAD ↔ 工作区（含暂存区之外）；再用 --cached 补上暂存区；未跟踪单列
        files += sh(["git", "diff", "--name-only", "HEAD"]).splitlines()
        files += sh(["git", "diff", "--cached", "--name-only"]).splitlines()
    files += sh(["git", "ls-files", "--others", "--exclude-standard"]).splitlines()
    # 去重、去空、统一成 / 分隔
    seen: set[str] = set()
    out: list[str] = []
    for f in files:
        f = f.strip().replace("\\", "/")
        if f and f not in seen:
            seen.add(f)
            out.append(f)
    return out


def load_catalog() -> dict:
    try:
        with open(CATALOG, encoding="utf-8") as fh:
            data = json.load(fh)
    except FileNotFoundError:
        sys.exit(f"❌ 找不到 {CATALOG}")
    except json.JSONDecodeError as e:
        sys.exit(f"❌ catalog.json 不是合法 JSON：{e}")
    if not isinstance(data.get("areas"), list):
        sys.exit("❌ catalog.json 缺 areas")
    return data


def matches(path: str, glob: str) -> bool:
    g = glob.replace("\\", "/")
    if fnmatch.fnmatch(path, g):
        return True
    # 目录形式（`x/*`）在 fnmatch 里 * 会跨层，这里再兜一层前缀匹配
    if g.endswith("/*") and path.startswith(g[:-1]):
        return True
    return False


def main() -> int:
    ap = argparse.ArgumentParser(description="列出受本次改动影响的 E2E 用例")
    ap.add_argument("--base", help="与某个 git ref 比较（如 develop）")
    ap.add_argument("--all", action="store_true", help="输出全部用例")
    ap.add_argument("--json", action="store_true", help="输出 JSON")
    ap.add_argument("files", nargs="*", help="显式给文件（不给就读 git）")
    args = ap.parse_args()

    data = load_catalog()
    files = args.files or changed_files(args.base)

    hits: list[dict] = []
    for area in data["areas"]:
        covers = area.get("covers") or []
        cases = area.get("cases") or []
        if args.all:
            for c in cases:
                hits.append({"area": area["id"], "id": c["id"],
                             "priority": c.get("priority", "P?")})
            continue
        matched = [f for f in files if any(matches(f, g) for g in covers)]
        if not matched:
            continue
        for c in cases:
            hits.append({"area": area["id"], "id": c["id"],
                         "priority": c.get("priority", "P?"),
                         "because": matched[:3]})

    if args.json:
        print(json.dumps({"changed": files, "cases": hits}, ensure_ascii=False, indent=2))
        return 0

    if not args.all:
        print(f"改了 {len(files)} 个文件：")
        for f in files[:12]:
            print(f"  · {f}")
        if len(files) > 12:
            print(f"  … 另 {len(files) - 12} 个")
        print()

    if not hits:
        print("✅ 没有用例的 covers 命中这些文件。")
        print("   （若这是行为改动 ⇒ **catalog 需要补 covers**，别默认『不用测』✗）")
        return 0

    by_area: dict[str, list[dict]] = {}
    for h in hits:
        by_area.setdefault(h["area"], []).append(h)
    for area, items in by_area.items():
        print(f"── {area} ──")
        for it in sorted(items, key=lambda x: (x["priority"], x["id"])):
            why = "" if "because" not in it else f"   ← {it['because'][0]}"
            print(f"  [{it['priority']}] {it['id']}{why}")
    print(f"\n共 {len(hits)} 条要跑（--all 可看全量）。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
