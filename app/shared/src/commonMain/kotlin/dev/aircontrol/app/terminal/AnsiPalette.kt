package dev.aircontrol.app.terminal

/**
 * **ANSI 色索引 → RGB** ✓✓（2026-09-30 从两端收进共有层 ✓）。
 *
 * ## 为什么它在 commonMain（这是本仓第二次收同一件事 ✗✓）
 *
 * 索引空间**早就定义在共有层了** ✓（`TerminalStyles` 的 `fg`/`bg` 参数：
 * `-1` 默认 ✓、`0..15` 基本 16 色 ✓、`16..255` 256 色表 ✓、`>= 0x1000000` 真彩 ✓）——
 * 而**"索引怎么变成颜色"两端各写了一份** ✗：
 * · **iOS**：`AirTerminal.m` 里一张 `kRgb[16][3]` ✓ —— **而且只做到 16 色** ✗
 *   （它自己的注释就写着「256 色/真彩**先按默认**，下一轮再补」✗）；
 * · **Android**：借 Termux 的 `TerminalColors.COLOR_SCHEME` ✓（完整 256 ✓）。
 *
 * ⇒ **同一个 App、同一个远端、同一段 256 色输出，两端颜色不一样** ✗✓ ——
 * 这次是把"**能共有的那部分**"（纯查表 ＋ 纯算术 ✓，**一行平台类型都没有** ✗）收上来 ✓。
 *
 * ## 边界（这里**只到 RGB**，不碰任何平台类型 ✓）
 *
 * 返回 `Int`（`0xRRGGBB` ✓）而不是 `UIColor`/`Color` ✗ ——
 * **"怎么画"是渲染的事** ✓，归各自平台 ✓（这正是本仓那条判据 ✓）。
 *
 * ## ⚠️ `0..15` 用的**不是** xterm 那套经典色 ✗✓
 *
 * 用的是**本仓一直在用的那一套** ✓（`AirTerminal.m` 里那张表 ✓，偏 One Dark 的调子 ✓）——
 * **原样搬过来、一个数都没改** ✗✓：收拢代码**不能顺手改配色** ✗（那是另一件事，得单独决定 ✓）。
 */
object AnsiPalette {

    /** 真彩标记 ✓（与 `TerminalStyles` 同一个约定 ✓）：`>= 0x1000000` 时低 24 位就是 RGB ✓。 */
    const val TRUECOLOR_FLAG = 0x1000000

    /** 低 24 位掩码 ✓。 */
    private const val RGB_MASK = 0xFFFFFF

    /**
     * 基本 16 色 ✓ —— **逐字搬自 `AirTerminal.m` 的 `kRgb[16][3]`** ✓（见类注释：不改色 ✗）。
     */
    private val BASE_16 = intArrayOf(
        0x3B4046, 0xE05A5A, 0x5AC96E, 0xE0B05A,
        0x5A8FE0, 0xB07AE0, 0x5AC9C9, 0xC8CCD0,
        0x6B727A, 0xFF7B72, 0x7BE88E, 0xFFCF7B,
        0x7BAFFF, 0xD09BFF, 0x7BE8E8, 0xFFFFFF,
    )

    /**
     * 索引 → RGB（`0xRRGGBB` ✓）。
     *
     * @param index 见 `TerminalStyles` 的约定 ✓：
     *   `DEFAULT`(-1) ⇒ **返回 null** ✓（"用主题默认色"是**调用方**的事 ✓——
     *   而默认色两端本来就不同 ✓：iOS 是 0.88 的浅灰 ✓、Android 跟着 Termux 主题 ✓）；
     *   `0..15` ⇒ [BASE_16] ✓；`16..255` ⇒ xterm 标准算法 ✓；
     *   `>= 0x1000000` ⇒ **真彩** ✓，低 24 位原样返回 ✓。
     *   其它越界值 ⇒ null ✓（**宁可退成默认色，也不要瞎画一个** ✗）。
     */
    fun rgb(index: Int): Int? = when {
        index >= TRUECOLOR_FLAG -> index and RGB_MASK
        index < 0 -> null
        index < 16 -> BASE_16[index]
        // ---- 16..231：6×6×6 立方体 ✓（xterm 的标准算法 ✓，不是我们发明的 ✗）----
        index < 232 -> {
            val i = index - 16
            val r = i / 36
            val g = (i / 6) % 6
            val b = i % 6
            (cube(r) shl 16) or (cube(g) shl 8) or cube(b)
        }
        // ---- 232..255：24 级灰阶 ✓（xterm 的标准算法 ✓）----
        index < 256 -> {
            val v = 8 + (index - 232) * 10
            (v shl 16) or (v shl 8) or v
        }
        else -> null
    }

    /**
     * 立方体里每一级的分量 ✓ —— `0` 就是全黑 ✓，其余按 `55 + 40n` ✓
     * （这是 xterm 的实测值 ✓：40 的间隔而不是 42.5 ✓）。
     */
    private fun cube(v: Int): Int = if (v == 0) 0 else 55 + v * 40

    /** 拼一个 `0xRRGGBB` ✓（给调用方与测试用 ✓）。 */
    fun rgbOf(r: Int, g: Int, b: Int): Int =
        ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    /** `0xRRGGBB` 拆成三个分量 ✓。 */
    fun red(rgb: Int): Int = (rgb shr 16) and 0xFF
    fun green(rgb: Int): Int = (rgb shr 8) and 0xFF
    fun blue(rgb: Int): Int = rgb and 0xFF
    /**
     * **索引 ⇒ 最终颜色** ✓✓ —— 查不出来的（★ `256` ／ `257` ／ 越界 ✓）
     * 【交给调用方】✗。
     *
     * ## 为什么要这一层 ✗✓（2026-10-05 加 ✓）
     *
     * 视图侧原来有 22 行 `colorOf` ✗ —— 而它【前两段【就是 [rgb] 本身 ✗；
     * 只有【最后一段（★ 256/257 问主题默认色 ✓）是【它自己的事 ✓。
     * ★ 把它收成这一行之后 ✗】**：
     *   · 视图侧【少一段 ✗；★ 而【这段【现在【可以在 `commonTest` 里【被测 ✓。
     *
     * ★【**默认色【故意【不当参数传进来】✗**】—— 因为"默认色"两端本来就不同 ✓
     *（iOS 是浅灰 ✓、Android 跟 Termux 主题 ✓），那是【调用方的知识 ✗，不是调色板的 ✓。
     *
     * @param index 调色板索引（★ 含真彩与 256/257 ✓）
     * @param defaultOf 查不出来时怎么办（★ 调用方决定 ✓）
     */
    fun resolve(index: Int, defaultOf: (Int) -> Int): Int = rgb(index) ?: defaultOf(index)

}
