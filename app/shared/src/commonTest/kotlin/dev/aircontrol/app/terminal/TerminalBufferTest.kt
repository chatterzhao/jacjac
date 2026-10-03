package dev.aircontrol.app.terminal

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 终端显示缓冲：转义跨帧、三字节转义、UTF-8 跨帧、回车覆写。
 *
 * ## 为什么值得写
 *
 * 这**四条每一条都是踩出来的** ✓（不是设想出来的 ✓）：
 * · 屏幕上多出一个孤零零的 `B` ✓（`ESC [ 1 B` 与 `ESC ( B` 各贡献一半 ✓）；
 * · 把回车写成"清空这一行"⇒ **整个终端一片空白** ✓；
 * · 而 Android 那边靠 Termux、iOS 这边自己写 ✓ ⇒ **同一件事两个真相** ✓。
 *
 * ⇒ 收进 `commonMain` 之后 ✓，这个文件就是**唯一的那份判据** ✓：
 * 以后谁改这两边，这四条会一起红 ✓。
 */
class TerminalBufferTest {

    private fun feedBytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    /** ⚠️ 见类注释第 1 条：序列被**分帧劈开**时，前半不能吃掉、后半不能当文字 ✓。 */
    @Test
    fun 转义序列被分帧劈开时不能漏出字符() {
        val buf = TerminalBuffer()
        buf.feed(feedBytes(0x41, 0x1B, 0x5B, 0x31))   // "A" + ESC [ 1   （前半 ✓）
        assertEquals("A", buf.text, "前半帧只该看到那个 A ✓，ESC [ 1 要留着 ✓")
        buf.feed(feedBytes(0x42))                      // "B"  —— 补完 CSI ✓
        assertEquals("A", buf.text, "补完之后整条 ESC[1B 都该被吃掉 ✓，不该冒出一个 B ✓")
    }

    /** ⚠️ 见类注释第 2 条：`ESC ( B` 是**三字节**，按两字节吃就会只剩一个 `B` ✓。 */
    @Test
    fun 三字节的设计符转义要整个吃掉() {
        val buf = TerminalBuffer()
        buf.feed(feedBytes(0x1B, 0x28, 0x42))          // ESC ( B —— 选 ASCII 字符集 ✓
        assertEquals("", buf.text, "整条都该被吃掉 ✓（这正是那个多余的 B 的来源 ✓）")
        buf.feed("/opt/homebrew/bin/brew")
        assertEquals("/opt/homebrew/bin/brew", buf.text, "后面的正文要原样留下 ✓")
    }

    /** ⚠️ 见类注释第 3 条：一个中文字被劈成两帧时，不能各自解码 ✓。 */
    @Test
    fun 多字节汉字被分帧劈开时不能变成乱码() {
        val buf = TerminalBuffer()
        val ni = "你".encodeToByteArray()              // 3 字节 ✓
        buf.feed(ni.copyOfRange(0, 2))                 // 先给两个字节 ✓
        assertEquals("", buf.text, "没凑齐就还【不该显示】✓（各帧独立解码会出乱码 ✗）")
        buf.feed(ni.copyOfRange(2, 3))                 // 补最后一块 ✓
        assertEquals("你", buf.text, "凑齐之后要还原成原来的字 ✓")
    }

    /** ⚠️ 见类注释第 4 条：回车是"回到行首"，**不是清空** ✓。 */
    @Test
    fun 回车是回到行首而不是清空这一行() {
        val buf = TerminalBuffer()
        buf.feed("第一行\n")
        buf.feed("正在下载 10%\r正在下载 50%")
        assertEquals("第一行\n正在下载 50%", buf.text, "回车要【覆写】同一行 ✓（进度条就靠它 ✓）")
    }

    /** `\r\n` 是 tmux 最常用的换行 ✓ —— 当成"清空＋换行"会得到一整屏空白 ✗（实测撞到过 ✓）。 */
    @Test
    fun 回车换行连用只产生一个换行() {
        val buf = TerminalBuffer()
        buf.feed("一行\r\n二行\r\n")
        assertEquals("一行\n二行\n", buf.text, "\\r\\n 只该换一次行 ✓（不是两个 ✗，更不是空白 ✗）")
    }

    @Test
    fun 光标返回后写的字不会吃掉后面的原文() {
        val buf = TerminalBuffer()
        buf.feed("abcdef\rXY")
        assertEquals("XYcdef", buf.text, "回到行首后是【覆写】✓，没盖到的地方要留着 ✓")
    }

    /** OSC（`ESC ] … BEL` ✓）也是转义，同样要跨帧 ✓。 */
    @Test
    fun OSC序列跨帧也要能吃掉() {
        val buf = TerminalBuffer()
        buf.feed(feedBytes(0x1B, 0x5D, 0x30, 0x3B))    // ESC ] 0;
        assertEquals("", buf.text)
        buf.feed(feedBytes(0x74, 0x69, 0x74, 0x6C, 0x65, 0x07))   // "title" + BEL
        buf.feed("正文")
        assertEquals("正文", buf.text, "OSC 整条吃掉 ✓，正文留下 ✓")
    }

    @Test
    fun 常见的彩色序列要被吃掉而不留痕迹() {
        val buf = TerminalBuffer()
        buf.feed("\u001B[1;32m绿\u001B[0m \u001B[1;31m红\u001B[0m")
        assertEquals("绿 红", buf.text, "颜色不显示（这版不做 ANSI 渲染 ✓），但【不该留下记号】✓")
    }

    @Test
    fun 超长内容只留最后一截且不破坏当前行() {
        val buf = TerminalBuffer(maxChars = 10)
        buf.feed("0123456789ABCDEF")
        assertEquals(10, buf.text.length, "超长只留最后 maxChars 个字 ✓")
        buf.feed("XYZ")
        assertEquals("9ABCDEFXYZ", buf.text, "截断之后接着写要【接得上】✓（列不能错位 ✓）")
    }

    // ── 清屏：`ESC [ 2 J` / `ESC [ 3 J` / 切备用屏（2026-10-02 加 ✓）──────────
    //
    // ⚠️ **这一族不是"设想出来的"，是实测逮到的** ✗✓：
    // 每连一次终端，**整屏内容就多出一遍** ✓ —— 判据是抓的 `tmux attach` 原始字节 ✓，
    // 它开头就是 `ESC[?1049h` ＋ `ESC[H ESC[2J` ＋ 整屏重画 ✓。
    // 原来把清屏当噪音**剥掉**了 ✗ ⇒ 旧内容留着、新内容往后追加 ✓ ⇒ 屏幕翻倍 ✓。

    @Test
    fun 清屏转义要真的把屏清掉() {
        val buf = TerminalBuffer()
        buf.feed("上一屏的字\r\n")
        assertEquals("上一屏的字\n", buf.text)
        buf.feed("\u001B[H\u001B[2J新屏")
        assertEquals("新屏", buf.text, "`ESC[2J` 必须【真清】✗✓，不是剥掉就算 ✓")
    }

    /** ★ **这条钉的就是那个真 bug** ✓：tmux 的"重连重绘"整段走一遍 ⇒ 只该剩一份 ✓。 */
    @Test
    fun tmux重连重绘不能把整屏内容变成两份() {
        val buf = TerminalBuffer()
        // 第一次 attach：切备用屏 → 归位 → 清屏 → 画
        buf.feed("\u001B[?1049h\u001B[H\u001B[2JMARKER-A\r\n提示符 %")
        assertEquals("MARKER-A\n提示符 %", buf.text)
        // 第二次 attach（重绘）：同样的序列再来一遍
        buf.feed("\u001B[?1049h\u001B[H\u001B[2JMARKER-A\r\n提示符 %")
        assertEquals(
            "MARKER-A\n提示符 %",
            buf.text,
            "重绘一次就多一份的话，用户每连一次就看到翻倍的内容 ✗✓（这就是实测那个 bug ✓）",
        )
    }

    @Test
    fun 清屏转义被分帧劈开也要生效() {
        val buf = TerminalBuffer()
        buf.feed("旧字")
        buf.feed(feedBytes(0x1B, 0x5B))    // ESC [
        assertEquals("旧字", buf.text, "半截转义要留着，不能当文字 ✓")
        buf.feed(feedBytes(0x32))          // 2
        buf.feed(feedBytes(0x4A))          // J
        buf.feed("新")
        assertEquals("新", buf.text, "劈成三帧的 `ESC[2J` 同样要清 ✓")
    }

    /** ⚠️ **`0J` / `1J` 的语义依赖光标位置** ✗ —— 这个缓冲区没有行列模型 ⇒ **不许猜** ✓。 */
    @Test
    fun 依赖光标位置的清屏不许乱动内容() {
        val buf = TerminalBuffer()
        buf.feed("要留住的内容")
        buf.feed("\u001B[0J")
        assertEquals("要留住的内容", buf.text, "`ESC[0J` 语义要看光标在哪 ✗ ⇒ 宁可不动，也不猜 ✓")
    }

    /**
     * ⚠️ **正文清了，与它并行的那份样式下标也必须归零** ✗✓ —— 否则新写的字会**继承上一屏的颜色** ✓。
     *
     * ⚠️ **判据为什么要写成"先复位再清屏"** ✗✓（第一版我写错了一回 ✓）：
     * `ESC[2J` 在真终端里**不改当前 SGR** ✓（只有 `ESC[0m` 才改 ✓）——
     * 所以"清屏之后还是绿的"**是对的** ✗，拿它当判据只会冤枉代码 ✓。
     * 真正的错位长这样 ✓：正文空了、`committedStyleN` 还停在 1 ⇒
     * 新写的第一个字**去读第 0 个样式位**（一个属于上一屏的绿 ✓）。
     * ⇒ 那就**先把样式复位成默认、再清屏** ✓：这时"新字是绿是白"才只由下标决定 ✓。
     */
    @Test
    fun 清屏之后样式下标要跟着归零() {
        val buf = TerminalBuffer()
        buf.feed("\u001B[1;32m绿\u001B[0m\u001B[2J")   // 绿 → 复位成默认 → 清屏
        assertEquals("", buf.text, "清屏之后该是空的 ✓")

        buf.feed("白")
        assertEquals("白", buf.text)
        val runs = buf.styledRuns
        assertEquals(1, runs.size, "一个样式段 ✓")
        assertEquals(
            TerminalStyles.TerminalStyle.Plain,
            runs[0].style,
            "复位过、也清过屏 ⇒ 新字必须是默认样式 ✓ —— 拿到绿色就说明下标没归零 ✗",
        )
    }
}
