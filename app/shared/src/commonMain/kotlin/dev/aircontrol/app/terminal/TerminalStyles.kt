package dev.aircontrol.app.terminal

/**
 * 终端**样式模型** —— ANSI SGR 参数 → 与平台无关的样式 ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么要有它 ✗✓（这是 goal 第 ④ 项的正解 ✓）
 *
 * 终端这块的历史是「**同一件事两个真相**」✓：
 * - **iOS** 只有 `TerminalBuffer`（文本 ＋ 回车覆写 ✓），**颜色全被剥掉** ✗ ——
 *   截图里那句「绿 红 普通」✓ 其实就是**转义剥完剩下的纯文本** ✓，一点颜色都没有 ✓；
 * - **Android** 靠 **Termux** 那套（`TerminalColors`/`TextStyle` ✓），**颜色是有的** ✓。
 *
 * ⇒ 把 ANSI **渲染模型**收进共有层 ✓，等于**给 iOS 补上颜色** ✓，
 * 顺带把两个真相合成一个 ✓（这正是 goal 说的"④ 终端 ANSI 渲染模型也收进共有层" ✓）。
 *
 * ## ⚠️ 设计上的铁律：**只增不改** ✗✓
 *
 * 这个文件是**纯新增** ✓ —— `TerminalBuffer.text` 那条老路**一个字都不动** ✗。
 * 理由：那条路**已经被截图验证过** ✓（`testEnterConsoleAfterConnect` ✓），
 * 在它旁边加新东西不会让它失效 ✓；而"重构一下，行为不变"在这里**是假话** ✗ ——
 * **行为就是会变**（颜色会出来 ✓），所以必须**小步走 ＋ 每步都能验** ✓。
 *
 * ## 它做什么
 *
 * 把一段 SGR 参数（`ESC [ 1;32m` 里面的 `1;32` ✓）解成一个 [TerminalStyle] ✓。
 * **不认识的一律忽略** ✓（终端的规矩：看不懂的序列不能把画面弄坏 ✗）。
 */
object TerminalStyles {

    /** 未指定 ⇒ 用默认前景 ✓（与 ANSI 的 `39` 同义 ✓）。 */
    const val DEFAULT = -1

    /**
     * 一段样式 ✓ —— **值语义** ✓（`data class` ✓），平台侧怎么画是它自己的事 ✓。
     *
     * @param fg 前景色索引 ✓：`DEFAULT` = 默认 ✓；`0..15` = ANSI 基本 16 色 ✓；
     *           `16..255` = 256 色表 ✓；`>= 0x1000000` = 真彩 ✓（低 24 位是 RGB ✓）。
     * @param bg 背景色 ✓，编码同 [fg] ✓。
     */
    data class TerminalStyle(
        val fg: Int = DEFAULT,
        val bg: Int = DEFAULT,
        val bold: Boolean = false,
        val underline: Boolean = false,
        val inverse: Boolean = false,
    ) {
        companion object {
            val Plain = TerminalStyle()
        }
    }

    /** 真彩的编码方式 ✓（和 256 色表错开 ✓）。 */
    private const val TRUECOLOR_FLAG = 0x1000000

    fun trueColor(r: Int, g: Int, b: Int): Int =
        TRUECOLOR_FLAG or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    fun isTrueColor(v: Int): Boolean = v >= TRUECOLOR_FLAG

    /**
     * 把 [style] 应用上一段 SGR 参数 ✓（**就地演进** ✓ —— 终端的 SGR 本来就是有状态的 ✓）。
     *
     * @param params `ESC [ ` 与 `m` 之间的那串 ✓（如 `"1;32"` ✓、`""`（= `ESC[m` ✓，等价于 `0` ✓））。
     */
    fun apply(style: TerminalStyle, params: String): TerminalStyle {
        val parts = params.split(';')
        var s = style
        var i = 0
        while (i < parts.size) {
            // 空段当 0 ✓（`ESC[;32m` 这种写法合法 ✓）
            val code = parts[i].trim().toIntOrNull() ?: 0
            when {
                code == 0 -> s = TerminalStyle.Plain
                code == 1 -> s = s.copy(bold = true)
                code == 4 -> s = s.copy(underline = true)
                code == 7 -> s = s.copy(inverse = true)
                code == 22 -> s = s.copy(bold = false)
                code == 24 -> s = s.copy(underline = false)
                code == 27 -> s = s.copy(inverse = false)
                code == 39 -> s = s.copy(fg = DEFAULT)
                code == 49 -> s = s.copy(bg = DEFAULT)
                code in 30..37 -> s = s.copy(fg = code - 30)
                code in 90..97 -> s = s.copy(fg = code - 90 + 8)
                code in 40..47 -> s = s.copy(bg = code - 40)
                code in 100..107 -> s = s.copy(bg = code - 100 + 8)
                // ── 扩展色 ✓：`38;5;n`（256 色 ✓）/ `38;2;r;g;b`（真彩 ✓）──
                code == 38 || code == 48 -> {
                    val isFg = code == 38
                    val next = parts.getOrNull(i + 1)?.trim()?.toIntOrNull()
                    when (next) {
                        5 -> {
                            val n = parts.getOrNull(i + 2)?.trim()?.toIntOrNull()
                            if (n != null) {
                                s = if (isFg) s.copy(fg = n and 0xFF) else s.copy(bg = n and 0xFF)
                                i += 2
                            }
                        }
                        2 -> {
                            val r = parts.getOrNull(i + 2)?.trim()?.toIntOrNull()
                            val g = parts.getOrNull(i + 3)?.trim()?.toIntOrNull()
                            val b = parts.getOrNull(i + 4)?.trim()?.toIntOrNull()
                            if (r != null && g != null && b != null) {
                                val v = trueColor(r, g, b)
                                s = if (isFg) s.copy(fg = v) else s.copy(bg = v)
                                i += 4
                            }
                        }
                    }
                }
                // ⚠️ **不认识的忽略** ✓ —— 看不懂的序列绝不能把画面弄坏 ✗（终端的老规矩 ✓）
            }
            i++
        }
        return s
    }

    /**
     * 一行里**样式相同的一段** ✓ —— 渲染侧就按这个逐段画 ✓。
     *
     * ⚠️ 之所以给"段"而不是"每个字符一个样式" ✗✓：终端里**大部分行是同一样式** ✓，
     *    逐字符会把内存和绘制调用都放大好几倍 ✓。
     */
    data class StyledRun(val text: String, val style: TerminalStyle)

    /**
     * 把**带 SGR 的文本**切成若干 [StyledRun] ✓（**纯函数** ✓，无状态 ✓，好测 ✓）。
     *
     * 用途：平台侧拿到原始文本后，**一次**切成段 ⇒ 逐段画 ✓。
     */
    fun split(text: String, initial: TerminalStyle = TerminalStyle.Plain): List<StyledRun> {
        val out = ArrayList<StyledRun>()
        var style = initial
        val buf = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\u001B' && i + 1 < text.length && text[i + 1] == '[') {
                var j = i + 2
                while (j < text.length && text[j] !in 'A'..'Z' && text[j] !in 'a'..'z' && text[j] != '@') j++
                if (j >= text.length) break   // 没读完的序列：剩下的丢掉 ✓（下一帧会补 ✓）
                val finalChar = text[j]
                if (finalChar == 'm') {
                    if (buf.isNotEmpty()) {
                        out.add(StyledRun(buf.toString(), style))
                        buf.setLength(0)
                    }
                    style = apply(style, text.substring(i + 2, j))
                }
                i = j + 1
                continue
            }
            buf.append(c)
            i++
        }
        if (buf.isNotEmpty()) out.add(StyledRun(buf.toString(), style))
        return out
    }
}
