package dev.aircontrol.app.screen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `/screen` 协议：帧解析、输入消息、修饰键状态机、归一化几何。
 *
 * ## 为什么值得写
 *
 * 这四样原来**两个客户端各写一遍** ✗（Android 一份 Kotlin ✓、iOS 一份 ObjC ✓），
 * 而它们要**同时**对上执行端那一份 ✓ —— 也就是说：**一个协议、三份实现** ✗✓。
 * 这种局面下"两端表现不一样"是迟早的事 ✓，而且**改一边忘另一边**没有任何提示 ✗。
 *
 * ⇒ 收进 `commonMain` 之后 ✓，这个文件就是**唯一的那份判据** ✓：
 * 执行端改了字段，这里会红 ✓；这边改了行为，两端**一起**跟着变 ✓。
 *
 * ⚠️ 特别钉住两处**最容易各写各的**的地方 ✓：
 * · **大端**（执行端 `ByteBuffer.putInt` ✓ —— 按小端读会让长度变成天文数字 ✓）；
 * · **归一化的基准是"画面实际显示的那块矩形"** ✗✓ ——
 *   拿整个控件归一化，点击会**整体偏移** ✓（黑边越宽偏得越多 ✓）。
 */
class ScreenProtocolTest {

    // ── 帧解析 ──

    /** 造一条与执行端 `pack()` 逐字相同的消息 ✓。 */
    private fun pack(headerJson: String, payload: ByteArray): ByteArray {
        val head = headerJson.encodeToByteArray()
        val out = ByteArray(4 + head.size + payload.size)
        // 大端写长度 ✓（执行端是 ByteBuffer.putInt ✓）
        out[0] = ((head.size ushr 24) and 0xFF).toByte()
        out[1] = ((head.size ushr 16) and 0xFF).toByte()
        out[2] = ((head.size ushr 8) and 0xFF).toByte()
        out[3] = (head.size and 0xFF).toByte()
        head.copyInto(out, 4)
        payload.copyInto(out, 4 + head.size)
        return out
    }

    @Test
    fun 解出一帧完整的头与载荷() {
        val msg = pack(
            """{"seq":7,"full":true,"width":1280,"height":832,"encoding":"jpeg",""" +
                """"tiles":[{"x":0,"y":0,"w":10,"h":20,"off":0,"len":3}]}""",
            byteArrayOf(1, 2, 3, 9, 9),
        )
        val f = ScreenProtocol.parse(msg)
        assertNotNull(f)
        assertEquals(7, f.header.seq)
        assertTrue(f.header.full)
        assertEquals(1280, f.header.width)
        assertEquals(832, f.header.height)
        assertEquals("jpeg", f.header.encoding)
        assertEquals(1, f.header.tiles.size)
        assertEquals(ScreenProtocol.Tile(0, 0, 10, 20, 0, 3), f.header.tiles[0])
        // 载荷是"头之后的全部" ✓ —— 块就用 off/len 在里面切 ✓
        assertEquals(5, f.payload.size)
        assertEquals(3, f.payload[2])
        assertEquals(9, f.payload[4])
    }

    /**
     * ★ **0 块帧是心跳，不是坏帧** ✓✓。
     *
     * 这是**踩过的坑** ✓：画面静止时执行端会定期发一个**没有块的帧**当心跳 ✓
     *（见 `ScreenStreamer.keepAlive` ✓），客户端要是把它当坏帧丢掉整条连接 ✓，
     * 表现就是"看一会儿就断" ✓ —— 正是用户报过的那一条 ✓。
     */
    @Test
    fun 零块帧要能正常解出来而不是当坏帧() {
        val f = ScreenProtocol.parse(
            pack("""{"seq":9,"full":false,"width":1280,"height":832,"encoding":"jpeg","tiles":[]}""", ByteArray(0)),
        )
        assertNotNull(f)
        assertTrue(f.header.tiles.isEmpty())
        assertEquals(9, f.header.seq)
    }

    @Test
    fun 坏数据一律返回null而不是抛异常() {
        assertNull(ScreenProtocol.parse(ByteArray(0)))
        assertNull(ScreenProtocol.parse(byteArrayOf(1, 2, 3)))
        // 头长度说 100 字节，可真货只有几个字节 ✓
        assertNull(ScreenProtocol.parse(byteArrayOf(0, 0, 0, 100, 1, 2, 3)))
        // 头不是合法 JSON ✓
        assertNull(ScreenProtocol.parse(pack("这不是 JSON", ByteArray(0))))
    }

    /** ⚠️ **大端** ✗✓ —— 同样四个字节按小端读会变成 16777216 ✓，与实测那种"永远解析失败"一致 ✓。 */
    @Test
    fun 头长度必须按大端读() {
        val head = """{"seq":1,"full":false,"width":2,"height":2,"encoding":"jpeg","tiles":[]}"""
        val msg = pack(head, ByteArray(0))
        assertEquals(head.encodeToByteArray().size, ((msg[0].toInt() and 0xFF) shl 24) or (msg[3].toInt() and 0xFF))
        assertNotNull(ScreenProtocol.parse(msg), "大端读法必须能解出来")
    }

    // ── 输入消息 ──

    @Test
    fun 输入消息的字段名与执行端解析的一致() {
        assertEquals("""{"type":"click","x":0.5,"y":0.25,"button":"left"}""",
            ScreenInputMessages.click(0.5, 0.25))
        assertEquals("""{"type":"click","x":0.5,"y":0.25,"button":"right"}""",
            ScreenInputMessages.click(0.5, 0.25, "right"))
        assertEquals("""{"type":"scroll","x":0.1,"y":0.2,"dy":-0.03}""",
            ScreenInputMessages.scroll(0.1, 0.2, -0.03))
        assertEquals("""{"type":"move","x":0.1,"y":0.2}""", ScreenInputMessages.move(0.1, 0.2))
        assertEquals("""{"type":"keyframe"}""", ScreenInputMessages.keyframe())
    }

    // ── 归一化几何 ──

    /**
     * ★ **基准是"画面实际显示的那块矩形"，不是整个控件** ✗✓。
     *
     * 控件 100x200、画面 100x100（正方形 ✓）⇒ 等比铺满后上下各有 50 的**黑边** ✓。
     * ⇒ 控件正中央 (50,100) 对应画面正中 (0.5, 0.5) ✓；
     *    而控件里 y=10 那一点**落在黑边上** ⇒ **不发** ✓（不是"归一化成负数"✗）。
     */
    @Test
    fun 黑边上的点不发_画面内的点按显示矩形归一化() {
        val center = ScreenGeometry.normalize(100.0, 200.0, 100, 100, 50.0, 100.0)
        assertNotNull(center)
        assertEquals(0.5, center.first, 1e-9)
        assertEquals(0.5, center.second, 1e-9)

        // 黑边上（y=10 < 50 ✓）⇒ 不发 ✓
        assertNull(ScreenGeometry.normalize(100.0, 200.0, 100, 100, 50.0, 10.0))
        // 画面顶边（y=50）正好是 0 ✓
        val top = ScreenGeometry.normalize(100.0, 200.0, 100, 100, 50.0, 50.0)
        assertNotNull(top)
        assertEquals(0.0, top.second, 1e-9)
    }

    @Test
    fun 尺寸为零时返回null而不是除零() {
        assertNull(ScreenGeometry.normalize(0.0, 100.0, 100, 100, 0.0, 0.0))
        assertNull(ScreenGeometry.normalize(100.0, 100.0, 0, 100, 50.0, 50.0))
        assertNull(ScreenGeometry.fittedRect(100.0, 100.0, 0, 0))
    }

    // ── 粘滞修饰键 ──

    @Test
    fun 轻点是一次性_用过即清() {
        val m = StickyModifiers()
        m.toggle("ctrl", "tap")
        assertTrue(m.ctrl, "点一下应当亮")
        m.consumeSticky()
        assertTrue(!m.ctrl, "一次性修饰键用过即清")
    }

    @Test
    fun 长按锁定后不会被一次按键吃掉() {
        val m = StickyModifiers()
        m.toggle("ctrl", "lock")
        assertTrue(m.ctrl)
        m.consumeSticky()
        assertTrue(m.ctrl, "锁定过的要保持 —— 这正是它和轻点的区别")
        // 再长按一次 = 解锁 ✓
        m.toggle("ctrl", "lock")
        assertTrue(!m.ctrl)
    }

    @Test
    fun 三个键互不干扰且大小写不敏感() {
        val m = StickyModifiers()
        m.toggle("CTRL", "tap")
        m.toggle("alt", "lock")
        assertTrue(m.ctrl && m.alt && !m.shift)
        m.consumeSticky()
        assertTrue(!m.ctrl, "ctrl 是一次性的 ⇒ 清")
        assertTrue(m.alt, "alt 是锁定的 ⇒ 留")
    }
}
