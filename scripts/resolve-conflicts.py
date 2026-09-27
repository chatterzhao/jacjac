#!/usr/bin/env python3
"""按【逐块决定】解 git 冲突标记 —— 把"手工删标记"这件事机械化。

为什么需要它（照 scripts/ui-panel.sh / roadmap-add.sh 的先例）：
  解冲突最危险的错是【漏删一个标记】或【删错了边】✗ ——
  两者都可能编译过（标记落在注释里时）或者报一个和真因无关的语法错 ✓。
  手工做十几遍迟早出错 ⇒ 让"取哪边"变成一条命令，
  而"有没有解干净"由【退出码】回答 ✓（不是由一句 print ✓）。

用法：
  scripts/resolve-conflicts.py --check                     # 全仓扫还有没有标记
  scripts/resolve-conflicts.py --list <文件>                # 看有几块、每块多大
  scripts/resolve-conflicts.py <文件> <决定1> <决定2> ...    # 决定【按块顺序】

决定：
  ours    = 取我这边（HEAD，即当前分支）
  theirs  = 取对方（被合进来的那条）
  both    = 两边都要（ours 在前，theirs 在后 —— 追加式冲突用这个）
"""
import pathlib, re, subprocess, sys

MARK = re.compile(r'^<{7} |^={7}$|^>{7} ', re.M)


def blocks_of(lines):
    """返回 [(start, mid, end)]，都是 0 基行号。"""
    out, i = [], 0
    while i < len(lines):
        if lines[i].startswith('<<<<<<<'):
            st, mid, end, j = i, None, None, i + 1
            while j < len(lines):
                if lines[j].startswith('=======') and mid is None:
                    mid = j
                elif lines[j].startswith('>>>>>>>'):
                    end = j
                    break
                j += 1
            if mid is None or end is None:
                raise SystemExit('第 %d 行的冲突块没有闭合 ✗' % (st + 1))
            out.append((st, mid, end))
            i = end
        i += 1
    return out


def main(argv):
    # ── 无文件参数的子命令 ────────────────────────────────
    if argv and argv[0] == '--check':
        r = subprocess.run(['git', 'grep', '-l', '-E', r'^(<{7} |={7}$|>{7} )'],
                           capture_output=True, text=True)
        bad = [x for x in r.stdout.split('\n') if x.strip()]
        if bad:
            print('还有 %d 个文件带冲突标记 ✗：' % len(bad))
            for f in bad:
                print('  %s' % f)
            return 1
        print('没有冲突标记了 ✓')
        return 0

    if not argv:
        print(__doc__)
        return 2

    if len(argv) == 2 and argv[0] == '--list':
        path = pathlib.Path(argv[1])
        lines = path.read_text(encoding='utf-8').splitlines(keepends=True)
        bs = blocks_of(lines)
        print('%s：%d 块' % (path.name, len(bs)))
        for n, (st, mid, end) in enumerate(bs, 1):
            print('  块 %-3d 行~%-7d 我 %-4d 行  对方 %-4d 行'
                  % (n, st + 1, mid - st - 1, end - mid - 1))
        return 0

    # ── 解冲突：argv[0] 是文件，argv[1:] 是逐块决定 ──────────
    path = pathlib.Path(argv[0])
    if not path.is_file():
        print('不是文件：%s ✗  （要扫全仓用 --check）' % argv[0])
        return 3
    lines = path.read_text(encoding='utf-8').splitlines(keepends=True)
    bs = blocks_of(lines)
    decisions = argv[1:]
    if len(decisions) != len(bs):
        print('块数 %d，而给了 %d 个决定 ✗' % (len(bs), len(decisions)))
        return 4

    out, prev = [], 0
    for (st, mid, end), d in zip(bs, decisions):
        out.extend(lines[prev:st])
        mine, theirs = lines[st + 1:mid], lines[mid + 1:end]
        if d == 'ours':
            out.extend(mine)
        elif d == 'theirs':
            out.extend(theirs)
        elif d == 'both':
            out.extend(mine)
            out.extend(theirs)
        else:
            print('看不懂的决定：%s ✗（只能是 ours / theirs / both）' % d)
            return 5
        prev = end + 1
    out.extend(lines[prev:])
    new = ''.join(out)

    if MARK.search(new):
        print('解完【还剩标记】✗ —— 拒绝写入')
        return 6
    path.write_text(new, encoding='utf-8')
    back = path.read_text(encoding='utf-8')       # ⭐ 读回验证（手册第 7 条）
    if MARK.search(back):
        print('写回后【仍有标记】✗')
        return 7
    print('%s：%d 块已解（%s），读回无标记 ✓' % (path.name, len(bs), ' '.join(decisions)))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
