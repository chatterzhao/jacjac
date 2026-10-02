package dev.aircontrol.app.terminal

/**
 * 终端的**显示缓冲**——字节进、文本出，**平台无关** ✓✓。
 *
 * ## 为什么它在 commonMain（而不是各写一份）✗✓
 *
 * 这里装的是一条**有历史的规矩** ✓：终端的转义剥离、行缓冲、回车覆写，
 * 原来 iOS 一份（ObjC ✓）、Android 靠 Termux 一份 ✓ ⇒ **同一件事两个真相** ✓。
 * 而它**一行平台代码都没有** ✗ —— 全是"字节 → 文本"的状态机 ✓ ⇒
 * 按本仓 ADR-11：**它就该待在 commonMain** ✓。
 *
 * ## 它到底处理什么（每一条都踩过坑 ✓）
 *
 * 1. **转义序列要跨帧拼** ✗✓ —— 序列**会被 WebSocket 分帧劈开** ✓。
 *    实测：`ESC [ 1 B`（光标下移）被劈成 `ESC[1` 与 `B` ✓ ⇒ 前半被当"没结束的序列"吃掉 ✗、
 *    后半**当成普通文字打了出来** ✓（屏幕上就多一个孤零零的 `B` ✓）。
 * 2. **有些转义是【三字节】的** ✗✓ —— `ESC ( B`（选 ASCII 字符集 ✓）之类"设计符" ✓。
 *    按两字节吃就会**只剩一个 `B`** ✓（同上那个 bug 的另一半 ✓）。
 * 3. **多字节 UTF-8 也要跨帧拼** ✗✓ —— 一个中文字被劈成两帧时，
 *    各帧独立解码会变成**乱码** ✓（原来 iOS 就是这么写的 ✗）。这里按"首字节算出还差几个"等齐再解 ✓。
 * 4. **回车是"回到行首"，不是"清空这一行"** ✗✓ ——
 *    写成"清空"的话，`\r\n`（tmux 用的就是它 ✓）会变成**一整屏空白** ✓（实测撞到过 ✓）。
 *    正确语义是**覆写**：光标拨回 0 ✓，之后的字从头盖上去 ✓✓ —— 进度条才因此是对的 ✓。
 */
class TerminalBuffer(private val maxChars: Int = 20_000) {

    private val committed = StringBuilder()
    private val currentLine = StringBuilder()

    /** 当前行的写入位置（列 ✓）—— `\r` 把它拨回 0 ✓，之后的字覆写 ✓。 */
    private var col = 0

    /** 上一帧没读完的**转义尾巴** ✓。 */
    private var escPending = ""

    /** 上一帧没读完的**多字节 UTF-8 尾巴** ✓。 */
    private var utf8Pending = ByteArray(0)

    // ── 样式（2026-09-30 加 ✓，goal ④ 的正解 ✓）──────────────────────────
    //
    // ⚠️ **为什么必须在 `consume` 里就记下来** ✗✓：
    //   原来试过"事后从 `text` 反推"（`TerminalStyles.split(text)` ✓）—— **行不通** ✗：
    //   `text` 是**已经剥掉转义**的纯文本 ✓，SGR 码早没了 ✓ ⇒ **一个颜色也解不出来** ✓。
    //   ⇒ 样式只能**在消费字节时同步记** ✓（信息一旦丢掉就找不回来 ✓）。
    //
    // ⚠️ **为什么存"索引"而不存对象** ✗✓：一段终端里样式**大量重复** ✓
    //   ⇒ 每个字符存一个 `Int`（指向调色板 ✓）比存对象省得多 ✓，也不会有装箱 ✓。
    private val stylePalette = ArrayList<TerminalStyles.TerminalStyle>(8).apply {
        add(TerminalStyles.TerminalStyle.Plain)
    }
    private var curStyle = 0

    /**
     * **应用光标键模式（DECCKM ✓）** —— 由 `ESC [ ? 1 h / l` 开关 ✓（见 `consume` 里那段 ✓）。
     *
     * ⚠️ 它**必须由这里跟踪** ✗✓：模式是**从字节流里来的** ✓，
     * 而"看着字节流过去"的只有这个类 ✓ ⇒ 别让调用方自己去猜 ✓。
     * 调用方（按键那一侧 ✓）只需把它**当参数**传给 `TerminalKeys.bytes` ✓。
     */
    var appCursorKeys = false
        private set

    /** 与 [committed] **逐字符并行**的样式索引 ✓（回车覆写要改它、裁剪要删它 ✓）。 */
    private var committedStyle = IntArray(256)
    private var committedStyleN = 0

    /** 与 [currentLine] **逐字符并行**的样式索引 ✓。 */
    private var lineStyle = IntArray(64)
    private var lineStyleN = 0

    private fun paletteIndexFor(style: TerminalStyles.TerminalStyle): Int {
        val i = stylePalette.indexOf(style)
        if (i >= 0) return i
        stylePalette.add(style)
        return stylePalette.size - 1
    }

    private fun pushStyle(arr: IntArray, n: Int, v: Int): Pair<IntArray, Int> {
        var a = arr
        if (n >= a.size) a = a.copyOf(a.size * 2)
        a[n] = v
        return a to (n + 1)
    }

    /** 现在该显示成什么样 ✓。 */
    val text: String
        get() {
            val all = committed.toString() + currentLine.toString()
            return if (all.length <= maxChars) all else all.substring(all.length - maxChars)
        }

    /**
     * **带样式的当前画面** ✓✓（2026-09-30 加 ✓，goal ④ 的接口 ✓）。
     *
     * ## ⚠️ 为什么是**派生**的，而不是存下来的 ✗✓
     *
     * 见 `TerminalStyles` 的说明 ✓：那边的铁律是"**只增不改**"✓ ——
     * 这个 getter **不动 `text` 那条老路** ✗（不新增字段 ✓、不改 `consume` ✓），
     * 只是拿着**已经算好的** [text] 再过一次纯函数 ✓。
     * ⇒ 就算样式这块有问题 ✓，**已被截图验证过的 `text` 也绝不会受影响** ✓。
     *
     * 代价：每次调用都要重新切一遍 ✓（一段文本、一次线性扫描 ✓，刷新时一次 ✓，
     * 相对绘制本身可以忽略 ✓）。**先要正确、再谈快** ✓。
     */
    val styledRuns: List<TerminalStyles.StyledRun>
        get() = run {
            // ⚠️ 现在是**读记下来的样式** ✓（2026-09-30 修 ✓）——
            //   原来是 `TerminalStyles.split(text)` ✗，而 `text` 已被剥掉转义
            //   ⇒ **永远解不出颜色** ✓（这条弯路值得留着提醒 ✓）。
            val sb = StringBuilder(committed.length + currentLine.length)
            val styles = ArrayList<Int>(committedStyleN + lineStyleN)
            sb.append(committed).append(currentLine)
            for (k in 0 until committedStyleN) styles.add(committedStyle[k])
            for (k in 0 until lineStyleN) styles.add(lineStyle[k])
            val out = ArrayList<TerminalStyles.StyledRun>(8)
            var i = 0
            val n = sb.length
            while (i < n) {
                // 样式索引和字符**一一对齐** ✓；万一对不齐（理论上不会 ✓）就按默认画 ✓，绝不越界 ✗
                val idx = styles.getOrElse(i) { 0 }
                var j = i + 1
                while (j < n && styles.getOrElse(j) { 0 } == idx) j++
                out.add(
                    TerminalStyles.StyledRun(
                        sb.substring(i, j),
                        stylePalette.getOrElse(idx) { TerminalStyles.TerminalStyle.Plain },
                    ),
                )
                i = j
            }
            out
        }

    /** 喂一段**原始字节** ✓（可以只是某个序列的一半 ✓）。 */
    fun feed(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        val all = if (utf8Pending.isEmpty()) bytes else utf8Pending + bytes
        utf8Pending = ByteArray(0)
        val cut = completeUtf8End(all)
        if (cut < all.size) utf8Pending = all.copyOfRange(cut, all.size)
        consume(all.copyOfRange(0, cut).decodeToString())
    }

    /** 直接喂文本（给测试与"已经确定是文本"的调用方 ✓）。 */
    fun feed(text: String) = consume(text)

    private fun completeUtf8End(b: ByteArray): Int {
        if (b.isEmpty()) return 0
        var i = b.size - 1
        var back = 0
        while (i >= 0 && back < 4) {
            val v = b[i].toInt() and 0xFF
            if (v and 0x80 == 0) return b.size
            if (v and 0xC0 == 0xC0) {
                val need = when {
                    v and 0xE0 == 0xC0 -> 2
                    v and 0xF0 == 0xE0 -> 3
                    v and 0xF8 == 0xF0 -> 4
                    else -> 1
                }
                return if (i + need <= b.size) b.size else i
            }
            i--; back++
        }
        return b.size
    }

    private fun consume(input: String) {
        val s = escPending + input
        escPending = ""
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == ESC) {
                val r = matchEscape(s, i)
                if (r == null) { escPending = s.substring(i); break }
                // ⚠️ **SGR（`ESC [ … m`）不只是"要跳过"，它还要【改样式】** ✗✓
                //   —— 这正是原来缺的那一步 ✓：跳过之后颜色信息就没了 ✓。
                if (s[i + 1] == '[' && s[r - 1] == 'm') {
                    val params = s.substring(i + 2, r - 1)
                    val next = TerminalStyles.apply(stylePalette[curStyle], params)
                    curStyle = paletteIndexFor(next)
                }
                // ⚠️⚠️ **`ESC [ 2 J`（清屏）必须【真的清** ✗✓**】**，不能"跳过就算" ✓
                //   —— 2026-10-02 实测逮到 ✓，症状是**每连一次终端，整屏内容就多出一遍** ✗✓。
                //
                //   判据（抓的 tmux attach 原始字节 ✓）：它开头就是
                //     ```
                //     ESC[?1049h            ← 切备用屏
                //     ESC[H ESC[2J          ← 归位 ＋ 清屏     ★ 就是这两条被剥掉了 ✗
                //     … ESC[H MARKER-A …
                //     ```
                //   ⇒ tmux 的"重连重绘"是**先清屏、再整屏重画** ✓（它本来就是终端模拟器 ✓）。
                //     而这里原来把清屏当噪音剥掉 ✗ ⇒ **旧内容留着、新内容往后追加** ✓
                //     ⇒ 屏幕翻倍 ✓，而且**每重绘一次就再翻一倍** ✓。
                //
                //   ⚠️ 只认 `2`（整屏）和 `3`（连回滚一起）✓ ——
                //     `0`（光标到屏尾）与 `1`（到屏首）**语义依赖光标位置** ✗，
                //     而这个缓冲区**没有行/列光标模型** ✓（只有"当前行 ＋ 列" ✓）
                //     ⇒ **宁可不动，也不猜** ✓（猜错会把用户看得见的内容删掉 ✓）。
                if (s[i + 1] == '[' && s[r - 1] == 'J') {
                    val body = s.substring(i + 2, r - 1)
                    if (body == "2" || body == "3") clearAll()
                }
                // ⚠️ **切【备用屏】= 换了一块屏** ✗✓（`ESC [ ? 1049 h` ✓）——
                //   vim / less / htop / tmux 一进去就发它 ✓。新屏上**不该留着上一屏的字** ✓
                //   ⇒ 与 `2J` 同一条道理：不清就是"两屏内容叠在一起" ✓。
                //   ⚠️ 只认 `h`（进）✗ **不认 `l`（出）** ✓ ——
                //     退出时那台机器上的程序**会自己把主屏重画出来** ✓，
                //     而我们**没有保存主屏** ✗ ⇒ 清了反而多丢一份内容 ✓（宁可留着 ✓）。
                if (s[i + 1] == '[' && i + 2 < s.length && s[i + 2] == '?') {
                    if (s[r - 1] == 'h') {
                        for (part in s.substring(i + 3, r - 1).split(';')) {
                            if (part.trim() == "1049") clearAll()
                        }
                    }
                }
                // ⚠️⚠️ **`ESC [ ? … h / l` 是【模式开关】，不是"跳过就算"** ✗✓（2026-09-30 加 ✓）
                //   —— 其中 `?1` 就是**应用光标键模式**（DECCKM ✓），它决定方向键发哪种编码 ✓
                //   （见 `TerminalKeys.bytes` 的注释 ✓）。**远端程序全靠它** ✗✓：
                //   vim / less / htop 一进去就发 `?1h` ✓，退出时发 `?1l` ✓。
                //   ⇒ **原来跳过之后模式信息就丢了** ✗ ⇒ iOS 的方向键在全屏程序里是坏的 ✗✓。
                if (s[i + 1] == '[' && i + 2 < s.length && s[i + 2] == '?') {
                    val set = s[r - 1] == 'h'
                    val unset = s[r - 1] == 'l'
                    if (set || unset) {
                        // 参数可能是 `?1` 也可能是 `?1;25` 这种一串 ✓ ⇒ 逐个看 ✓
                        for (part in s.substring(i + 3, r - 1).split(';')) {
                            if (part.trim() == "1") appCursorKeys = set
                        }
                    }
                }
                i = r
                continue
            }
            when (c) {
                '\n' -> {
                    committed.append(currentLine).append('\n')
                    // 样式跟着一起"落盘" ✓：本行已有字符 ＋ **换行符自己也算一格** ✓
                    //（只追加、不裁掉尾部空白 ✓ —— 和文本路径的写法保持一致 ✗）
                    for (k in 0 until lineStyleN) {
                        val (a, n) = pushStyle(committedStyle, committedStyleN, lineStyle[k])
                        committedStyle = a; committedStyleN = n
                    }
                    val (a2, n2) = pushStyle(committedStyle, committedStyleN, curStyle)
                    committedStyle = a2; committedStyleN = n2
                    lineStyleN = 0
                    currentLine.setLength(0)
                    col = 0
                }
                '\r' -> col = 0        // 样式**不动** ✓（回车只挪光标 ✓）
                else -> {
                    if (col < currentLine.length) {
                        currentLine[col] = c
                        if (col < lineStyleN) lineStyle[col] = curStyle   // ⚠️ **覆写时样式也要跟着换** ✗✓
                    } else {
                        currentLine.append(c)
                        val (a, n) = pushStyle(lineStyle, lineStyleN, curStyle)
                        lineStyle = a; lineStyleN = n
                    }
                    col++
                }
            }
            i++
        }
        trimIfNeeded()
    }

    private fun matchEscape(s: String, start: Int): Int? {
        if (start + 1 >= s.length) return null
        when (s[start + 1]) {
            '[' -> {
                var j = start + 2
                while (j < s.length) {
                    val e = s[j]
                    if (e in 'A'..'Z' || e in 'a'..'z' || e == '@') return j + 1
                    j++
                }
                return null
            }
            ']' -> {
                var j = start + 2
                while (j < s.length) {
                    val e = s[j]
                    if (e == BEL) return j + 1
                    if (e == ESC && j + 1 >= s.length) return null
                    if (e == ESC && s[j + 1] == '\\') return j + 2
                    j++
                }
                return null
            }
            // ⚠️ **设计符是【三字节】** ✗✓ —— 少算一个就漏出那个 `B` ✓。
            //    字母表取自 `util/Ansi.kt` ✓（**只此一份** ✗✓ —— 两边各写就会漂移 ✓，
            //    2026-09-30 就是这么发现 `stripAnsi` 那边漏了 `* + #` 的 ✓）。
            in dev.aircontrol.app.util.ESC_DESIGNATOR_INTROS ->
                return if (start + 2 >= s.length) null else start + 3
            else -> return if (start + 2 > s.length) null else start + 2
        }
    }

    /**
     * **把整块屏清掉** ✓（`ESC [ 2 J` / `ESC [ 3 J` / 切备用屏时调 ✓）。
     *
     * ⚠️ **两个缓冲区都要清，而且样式数组的下标要一起归零** ✗✓ ——
     * `committedStyle` / `lineStyle` 是**与正文逐字符并行**的 ✓（见字段注释 ✓）：
     * 只清正文不清下标的话，下一次落盘会**从旧下标接着写** ✓ ⇒ 颜色整体错位 ✓。
     * 这也是本仓那条"两份真相必然漂移"的又一次应验 ✓ —— 所以它俩**只能一起动** ✓。
     *
     * ⚠️ **`escPending` / `utf8Pending` 不在这里清** ✗✓：它们属于**输入流**（半截转义、半截汉字 ✓），
     * 与"屏上有什么"是两件事 ✓ —— 在这儿清会把下一帧要接的那半截弄丢 ✓。
     */
    private fun clearAll() {
        committed.setLength(0)
        committedStyleN = 0
        currentLine.setLength(0)
        lineStyleN = 0
        col = 0
    }

    private fun trimIfNeeded() {
        val over = committed.length + currentLine.length - maxChars
        if (over <= 0) return
        if (over >= committed.length) {
            val drop = over - committed.length
            if (drop >= currentLine.length) {
                currentLine.setLength(0); col = 0
                lineStyleN = 0
            } else {
                currentLine.deleteRange(0, drop)   // 共有层是 deleteRange ✗（delete 是 JVM 专有 ✓）
                col = (col - drop).coerceAtLeast(0)
                // ⚠️ 样式数组也要**同步前移** ✗✓ —— 忘了这一步，颜色就会**整体错位** ✓
                for (k in 0 until (lineStyleN - drop)) lineStyle[k] = lineStyle[k + drop]
                lineStyleN = (lineStyleN - drop).coerceAtLeast(0)
            }
            committed.setLength(0)
            committedStyleN = 0
        } else {
            committed.deleteRange(0, over)
            for (k in 0 until (committedStyleN - over)) committedStyle[k] = committedStyle[k + over]
            committedStyleN = (committedStyleN - over).coerceAtLeast(0)
        }
    }

    private companion object {
        // ESC 也从共有字母表取 ✓（避免又一个"各写一份" ✓）
        const val ESC = dev.aircontrol.app.util.ESC_CHAR
        const val BEL = '\u0007'
    }
}
