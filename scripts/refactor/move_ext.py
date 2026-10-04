#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
把【类里声明的扩展函数】搬到顶层 ✓ —— 比 move_method 更简单：
★ 它已经是扩展函数 ⇒ 不用改造 ✗，只要 `private` ⇒ `internal` ＋ 原样搬 ✓。
边界判据：下一个【缩进 ≤ 4 的声明】✓（★ 不数括号 ✗）+ 尾部注释回退 ✓。
"""
import pathlib, re, sys


def main() -> int:
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--cls", required=True)
    ap.add_argument("--sig", required=True, help="签名片段（用来唯一定位 ✓）")
    ap.add_argument("--dst", required=True)
    a = ap.parse_args()
    src = pathlib.Path(a.src)
    L = src.read_text(encoding="utf-8", newline="").split("\n")
    ci = next(k for k, l in enumerate(L) if re.match(r'^(?:internal |private )?class %s\b' % re.escape(a.cls), l))
    # ★★★ 类的范围【必须用花括号深度判】✗✓（2026-10-05 修 ✓ —— ★ 被 `DeviceSession.kt` 逮到 ✓）
    #   原来靠【顶格】判"类结束了" ✗ ⇒ ★【遇到一个【顶格写的类内属性】✗
    #   （`val session = AirSession(…).apply {` ✓）就以为类完了 ✓
    #   ⇒ ★ 类的范围被截断在 82 行 ✗ ⇒ 后面的方法【全都"不存在"】✓✓
    #   ★ 实测 ✓：`DeviceSession.kt` 881 行 ✓，而工具只看到 53~81 行 ✓
    #   ⚠️ ★ 这和第 230 轮那个坑【是同一个错误的方向 ✗】：
    #      ★【Kotlin 按【花括号】判归属 ✗，不按缩进 ✓】—— 而【人和工具都爱看缩进 ✗】✓✓
    #   ⇒ ★ 正解：从类声明那一行开始【数括号】✗，回到 0 就是类尾 ✓。
    j = ci + 1
    _d = L[ci].count("{") - L[ci].count("}")
    while j < len(L) and _d > 0:
        _d += L[j].count("{") - L[j].count("}")
        j += 1
    if j >= len(L):
        j = len(L)
    fi = next((k for k in range(ci, j) if a.sig in L[k]), None)
    assert fi is not None, f"没找到签名: {a.sig}"
    fe = fi + 1
    while fe < j:
        s = L[fe]
        # ★★ 边界也要认【注解行】✗✓（2026-10-05 补 ✓ —— 被 `closeSessionsByCred` 逮到 ✓）
        #   原来只认 `(fun|val|var|…)` 开头的行 ✗ ⇒ `@Volatile` 那一行【不算边界】✗
        #   ⇒ 于是边界一路滑到【再下一个】声明 ✓ ⇒ 差点把 `integration` 属性的
        #   KDoc + `@Volatile` 一起搬走 ✓ —— ★ 那和第 38 轮"init 块被搬走"是同一族事故 ✗✓。
        #   ★ 而它当时【被 assert 拦下了】✓（末行是 `@Volatile` ≠ `}` ✓）⇒ 没出事 ✓。
        if s.strip() and (len(s) - len(s.lstrip())) <= 4 and re.match(
                r'^\s{0,4}(?:@\w+|internal |private |override |suspend |tailrec |open |abstract )*'
                r'(fun|val|var|class|object|init|companion|interface|enum class|data class)\b', s):
            break
        fe += 1
    # ★★ 尾部回退也要认【注解行】✗✓（2026-10-05 补 ✓，和边界正则是【一对】✓）：
    #   原来只回退"空行 与 `//`／`*` 开头的行" ✗ ⇒ 遇到 `@Volatile` 就停 ✓
    #   ⇒ 于是那一行【留在了块里】✓（它属于【下一个】属性 ✓）。
    while fe - 1 > fi and (not L[fe-1].strip()
                           or L[fe-1].strip().startswith(("//", "*", "/**", "/*", "*/", "@"))):
        fe -= 1
    # ★★ 还要【在裸 `}` 处停】✗✓（2026-10-05 补 ✓ —— ★ 被 `diagnostics` 逮到 ✓）
    #   ★ 边界靠"找下一个【声明】"✗ —— 而 ★【`}` 不是声明】✗✓。
    #   ⇒ 当方法是【类里最后一个成员】时 ✗ ⇒ `fe` 会【越过类自己的收尾 `}`】✓
    #   ⇒ ★【把那个 `}` 一起搬走 ✗】⇒ 源文件净括号 +1 ／ 新文件 −1 ✓✓
    #   实测 ✓：`MacHostInput.diagnostics`（单表达式、且是最后一个成员 ✓）
    #     ⇒ `InjectionCore.kt` 末尾多一个 `}` ✗ ⇒ `Syntax error: Expecting a top level declaration.` ✓
    # ★★★ 而【不能无条件剥】✗✓（2026-10-05 再修 ✓ —— ★ 被 `mouseEvent` 逮到 ✓）
    #   ★ 上一版是【无条件】剥掉结尾的 `}` ✗ ⇒ ★【把方法【自己的收尾】也剥了】✗✓
    #   ⇒ `body[-1]` 成了 `        return null` ⇒ ★ "末行不是 }" ⇒
    #     ★【于是它开始【拒绝合法的方法】✗】—— ★ 修一个 bug 引入了它的镜像 ✓✓
    #   ★ 正确规则 ✓：★【只有在"剥掉之后剩下的仍然平衡"时，那个 `}` 才是多余的】✗✓
    #     （★ 平衡 ⇒ 它是类自己的收尾 ✓ ⇒ 剥 ✓；不平衡 ⇒ 它是方法的收尾 ✓ ⇒ 留 ✓）
    def _net(ls):
        return sum(x.count("{") - x.count("}") for x in ls)
    while fe - 1 > fi and L[fe-1].strip() in ("}", "};", "})") and _net(L[fi:fe-1]) == 0:
        fe -= 1
        break
    body = L[fi:fe]
    print(f"  ✓ 块 {fi+1}~{fe}（{len(body)} 行 ✓）")
    print(f"     首行 {body[0].strip()[:80]!r}")
    print(f"     末行 {body[-1].strip()[:80]!r}")
    # ★★ 单表达式函数 ✓（2026-10-05 补 ✓，被 `whichSucceeds` 逮到 ✓）：
    #     `internal fun f(x: Int): Boolean =` ＋ 注释 ＋ 一行值 ✓
    #     ⇒ ★【值那一行就是结尾】✗ —— 它当然不是 `}` ✓。
    #   ★ 判据：签名行以 `=` 结尾 ⇒ 这是单表达式 ✓ ⇒ 末行【允许】不是 `}` ✓
    #     （★ 但仍然要求：末行【不是】一个声明 ✓ —— 那由边界保证 ✓）
    single_expr = body[0].rstrip().endswith("=")
    if single_expr:
        print("  ★ 单表达式函数（签名以 `=` 结尾）⇒ 末行不必是 `}` ✓")
    else:
        assert body[-1].strip() == "}", f"末行不是 }} ✗"
    # ① 去掉多余缩进 4 ✓，签名 private ⇒ internal ✓
    # ★ 普通方法 => 补上接收者，变成扩展函数 ✓（2026-10-05 加 ✓ —— §10.9 说清了两者的区别 ✓）
    first = body[0]
    # ★ 修饰符要【认全】✗✓（2026-10-05 补 ✓，被 `override fun cursorSelfTest` 逮到 ✓）
    #   原来只认 `private|internal|protected` ✗ ⇒ `override` 那一类直接"签名认不出" ✓
    m = re.match(r'^    (?:(?:private|internal|protected|public|override|open|final|suspend|tailrec|operator|inline|external)\s+)*'
                 r'fun\s+(?:([\w<>,.* ]+)\.)?([A-Za-z_]\w*)\s*\(', first)
    assert m is not None, f"签名认不出: {first!r}"
    # ★★★ 【先归一修饰符，再补接收者】✗✓（2026-10-05 修 ✓ —— ★ 原来【顺序反了】✗）
    #   原来：先按 `^    internal fun ` 补接收者 ✓，★ 而那时行首还是 `private fun ` ／ `override fun ` ✗
    #        ⇒ `re.sub` 【一个都没换】✗ ⇒ ★ 而它【照样 print "OK 补接收者"】✗✓（静默失败 ✓）
    #   实测 ✓：`move_ext.py` 产出的 `InjectionProbe.kt` 第 12 行是
    #        `    internal fun injectionProbe(): String {` ✗ —— ★ 前面【没有 `MacHostInput.`】✓✓
    #   ⇒ 正解：先把修饰符整组换成 `internal ` ✗（`override` 在扩展函数里【不合法】✓ ⇒ 去掉 ✓），
    #      ★ 再补接收者 ✓。
    # ★★ 【`suspend` 不是可见性 ✗，是签名的一部分】✗✓（2026-10-05 修 ✓ —— 被 `dispatch` 逮到 ✓）
    #   上面那条把【整组修饰符】换成 `internal ` ✗ ⇒ ★ 连 `suspend` 一起吃掉 ✓
    #   ⇒ 后果 ✗：`suspend fun` 变成 `fun` ⇒ ★【"该在协程里调"的检查】✗✓
    #     ⇒ `Suspend function … should be called only from a coroutine` ✓✓
    _susp = "suspend " if re.match(r'^    (?:\w+\s+)*suspend\s', first) else ""
    first = re.sub(r'^    (?:(?:private|internal|protected|public|open|final|override|suspend|tailrec|operator|inline|external)\s+)*',
                   '    internal ' + _susp, first, count=1)
    # ★★★ 【判据是 `group(1)`，不是 `group(2)`】✗✓（2026-10-05 修 ✓ —— ★ 一个字符 ✓）
    #   正则 `(?:([\w<>,.* ]+)\.)?([A-Za-z_]\w*)` 的语义 ✓：
    #     · `group(1)` = ★【receiver】✗（`Session.` 那个 ✓）
    #     · `group(2)` = ★【函数名】✗✓
    #   而这里原来问的是 `m.group(2) is None` ✗ ⇒ ★【它在问"函数名是 None 吗"】✓
    #   ⇒ ★ 函数名【永远不是 None】✗ ⇒ ★【这个分支【永远不进】✗✓】
    #   ⇒ 后果 ✗：★ 搬出来的普通方法【没有接收者】✗ ⇒ 它调用的兄弟成员全部解析不了 ✓
    #     （★ 实测 57 个编译错 ✗✓ —— 而它【一声不响】✗）
    if m.group(1) is None:
        before = first
        first = re.sub(r'^(    internal (?:suspend )?fun\s+)', r'\g<1>' + a.cls + '.', first, count=1)
        # ★ 而"补了没有"要【看结果】✗，不能靠"我调了 sub"✓（★ 上面那个 bug 就是这么来的 ✓）
        if first == before:
            print(f"  ⚠️ 补接收者【没换成】✗ —— 签名形状不认识: {before.strip()[:70]}")
        else:
            print(f"  OK 普通方法 => 补接收者 {a.cls}. ✓")
    out = [first]
    out += [(l[4:] if l.startswith("    ") else l) for l in body[1:]]
    # ② 建新文件 ✓
    imports = [l for l in L if l.startswith("import ")]
    # ★★ package 与来源说明【必须从实参来】✗✓（2026-10-05 修 ✓ ——
    #   被 `MacHostInput.kt` 逮到 ✓：它在【子包】`…daemon.input` 下 ✓，
    #   而这里【写死了 `dev.aircontrol.daemon`】✗ ⇒ ★ 产出的新文件 package 错 ✓
    #   ⇒ 里面每个兄弟成员都"找不到" ✓（★ 实测 57 个编译错 ✗✓）。
    #   ★ 而它【不报错】✗ —— ★ 只是安静地产出一个错文件 ✓（又是这一族 ✓）。
    pkg = next((l.split(None, 1)[1].strip() for l in L if l.startswith("package ")),
               "dev.aircontrol.daemon")
    hdr = ["package " + pkg, "",
           "// ⚠️ **从 `" + src.name + "` 的 `" + a.cls + "` 里搬出来的** ✗✓。",
           "//", "// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒",
           "//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`" + a.cls + ".xxx()` 照样调 ✓）。",
           "", ] + imports + ["", ""]
    # ★★★ 搬之前【先核净括号】✗✓（2026-10-05 加 ✓ —— ★ 上一版【没有这一步】✗）
    #   ★ 教训 ✓：第 154 轮我把 `assert` 【放宽】了（★ 单表达式末行不必是 `}` ✓），
    #     ★ 而【没有同时加"净括号必须为 0"】✗✓ ——
    #     ★ 于是"多搬一行"这个真错【从此畅通无阻】✗，而工具【一路报"✓ 追加"】✓✓。
    #   ⇒ ★【"放宽判据"和"补上真判据"是两件事 ✗：只做前者 = 拆掉防线 ✓】
    def net_braces(lines):
        return sum(l.count("{") - l.count("}") for l in lines)
    nb = net_braces(body)
    assert nb == 0, f"★ 搬出来的块【净括号 {nb:+d} ≠ 0】✗ ⇒ 边界算错了 ⇒ 不写文件 ✓"
    dst = src.parent / a.dst
    if dst.exists():
        # ★ 追加模式 ✓（2026-10-05 加 ✓ —— 不然一刀一个新文件，47 行的碎文件太多 ✗）
        prev = dst.read_text(encoding="utf-8", newline="").rstrip("\n").split("\n")
        # ★★ 还要把【新块用到的、源文件 import 过的名字】补进目标文件 ✗✓
        #   （2026-10-05 补 ✓，被 `PtySession` 逮到 ✓ —— 它在【子包】里 ✓，
        #    而追加模式原来【只带块本身】✗ ⇒ 那个 import 没跟过来 ✓。
        #    ★ 这和"新建模式带上全量 import"是【两回事】✗✓：
        #      新建时源文件的 import 全都抄过去了 ✓；追加时【一条都不抄】✗。）
        block_text = "\n".join(out)
        have = {l for l in prev if l.startswith("import ")}
        carry = []
        for l in L:
            if not l.startswith("import "):
                continue
            if l in have:
                continue
            simple = l.rsplit(".", 1)[-1].strip()
            # ★ 简单名在块里出现（按词边界 ✓）⇒ 带上它 ✓
            if re.search(r'\b' + re.escape(simple) + r'\b', block_text):
                carry.append(l)
        if carry:
            last = max((k for k, l in enumerate(prev) if l.startswith("import ")), default=None)
            if last is None:
                # 目标文件还没有 import ⇒ 插在 package 之后 ✓
                pk = next((k for k, l in enumerate(prev) if l.startswith("package ")), 0)
                prev[pk+1:pk+1] = [""] + carry
            else:
                prev[last+1:last+1] = carry
            print(f"  ✓ 带上 {len(carry)} 条 import ✓：{', '.join(c.rsplit('.',1)[-1] for c in carry)}")
        dst.write_text("\n".join(prev + ["", ""] + out + [""]), encoding="utf-8", newline="")
        print(f"  ✓ 追加到 {a.dst}（+{len(out)} 行 ⇒ {len(prev)+len(out)+2} 行 ✓）")
    else:
        dst.write_text("\n".join(hdr + out + [""]), encoding="utf-8", newline="")
        print(f"  ✓ 新建 {a.dst}（{len(hdr)+len(out)} 行 ✓）")
    del L[fi:fe]
    src.write_text("\n".join(L), encoding="utf-8", newline="")
    print(f"  ✓ {a.src.split('/')[-1]}：{len(L)+len(body)} → {len(L)} 行 ✓")
    return 0


if __name__ == "__main__":
    sys.exit(main())
