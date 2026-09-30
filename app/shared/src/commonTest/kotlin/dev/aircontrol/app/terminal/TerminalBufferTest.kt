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
 * 以后谁改这两端，这四条会一起红 ✓。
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
}
