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
        get() = TerminalStyles.split(text)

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
                i = r
                continue
            }
            when (c) {
                '\n' -> {
                    committed.append(currentLine).append('\n')
                    currentLine.setLength(0)
                    col = 0
                }
                '\r' -> col = 0
                else -> {
                    if (col < currentLine.length) currentLine[col] = c else currentLine.append(c)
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

    private fun trimIfNeeded() {
        val over = committed.length + currentLine.length - maxChars
        if (over <= 0) return
        if (over >= committed.length) {
            val drop = over - committed.length
            if (drop >= currentLine.length) {
                currentLine.setLength(0); col = 0
            } else {
                currentLine.deleteRange(0, drop)   // 共有层是 deleteRange ✗（delete 是 JVM 专有 ✓）
                col = (col - drop).coerceAtLeast(0)
            }
            committed.setLength(0)
        } else {
            committed.deleteRange(0, over)
        }
    }

    private companion object {
        // ESC 也从共有字母表取 ✓（避免又一个"各写一份" ✓）
        const val ESC = dev.aircontrol.app.util.ESC_CHAR
        const val BEL = '\u0007'
    }
}
