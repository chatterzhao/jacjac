package dev.aircontrol.app.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * 连接串解析。
 *
 * ## 为什么值得写
 *
 * 这是**扫进来 / 粘进来的东西**变成一条连接的唯一入口。它解析错，用户就是
 * "连不上，且不知道为啥" —— 而这条路上什么形状都有（Server服务端打印的、截图 OCR 的、
 * 聊天里粘过来被加了引号的）。原来它**一个测试都没有** ✗（Server服务端生成二维码那边有）。
 *
 * 契约在 [parseConnectUri] 的注释里：**宽容**、认不出返回 null、**绝不抛**。
 */
class PairingTest {

    // ── 真实形状：Server服务端自己打印的那一串 ──
    //
    // 注意 pin 在 `#` 里（fragment），不是 query —— 这是最常见的形状。
    @Test
    fun `Server服务端打印的连接串（pin 在 fragment 里）`() {
        val p = parseConnectUri("aircontrol://connect?host=192.0.2.10&port=8080#pin=3435")
        assertNotNull(p)
        assertEquals("192.0.2.10", p.host)
        assertEquals(8080, p.port)
        assertEquals("3435", p.pin)
    }

    @Test
    fun `参数全放 query 里也认`() {
        val p = parseConnectUri("aircontrol://connect?host=192.0.2.10&port=8080&pin=abc123")
        assertNotNull(p)
        assertEquals("abc123", p.pin)
    }

    @Test
    fun `两边都放、重复出现时后来的覆盖先来的（宽容优先，不报错）`() {
        val p = parseConnectUri("aircontrol://connect?host=192.0.2.10&port=8080#port=9090&pin=x7k2mp")
        assertNotNull(p)
        assertEquals(9090, p.port)
    }

    @Test
    fun `ip 是 host 的别名`() {
        val p = parseConnectUri("aircontrol://connect?ip=192.0.2.10&port=8080&pin=x7k2mp")
        assertNotNull(p)
        assertEquals("192.0.2.10", p.host)
    }

    @Test
    fun `带证书指纹时保留（大写、去掉非法字符）`() {
        val p = parseConnectUri(
            "aircontrol://connect?host=192.0.2.10&port=8080&pin=x7k2mp" +
                "#fp=ab:cd:12:ef:34:56:78:90:ab:cd:12:ef:34:56:78:90",
        )
        assertNotNull(p)
        assertEquals("AB:CD:12:EF:34:56:78:90:AB:CD:12:EF:34:56:78:90", p.fp)
    }

    @Test
    fun `没有指纹也能用（老连接串）`() {
        val p = parseConnectUri("aircontrol://connect?host=192.0.2.10&port=8080&pin=x7k2mp")
        assertNotNull(p)
        assertEquals("", p.fp)
    }

    // ── 认不出来的：一律 null，不抛 ──
    @Test
    fun `不是这个协议 → null`() {
        assertNull(parseConnectUri("https://example.com/connect?host=1.2.3.4&port=1&pin=x"))
    }

    @Test
    fun `别的动作 → null（未来才开 invite）`() {
        assertNull(parseConnectUri("aircontrol://invite?host=192.0.2.10&port=8080&pin=x7k2mp"))
    }

    @Test
    fun `动作省略也认（只有 host 那种极简写法）`() {
        val p = parseConnectUri("aircontrol://?host=192.0.2.10&port=8080&pin=x7k2mp")
        assertNotNull(p)
    }

    @Test
    fun `缺 host 或缺 port 或缺 pin → null`() {
        assertNull(parseConnectUri("aircontrol://connect?port=8080&pin=x7k2mp"))
        assertNull(parseConnectUri("aircontrol://connect?host=192.0.2.10&pin=x7k2mp"))
        assertNull(parseConnectUri("aircontrol://connect?host=192.0.2.10&port=8080"))
    }

    @Test
    fun `端口越界或不是数字 → null`() {
        assertNull(parseConnectUri("aircontrol://connect?host=192.0.2.10&port=0&pin=x7k2mp"))
        assertNull(parseConnectUri("aircontrol://connect?host=192.0.2.10&port=70000&pin=x7k2mp"))
        assertNull(parseConnectUri("aircontrol://connect?host=192.0.2.10&port=abc&pin=x7k2mp"))
    }

    @Test
    fun `空 pin 不算（哪怕端口对）→ null`() {
        assertNull(parseConnectUri("aircontrol://connect?host=192.0.2.10&port=8080&pin="))
    }

    // ── 脏数据：**绝不抛** ──
    @Test
    fun `乱七八糟的东西不抛异常，只是返回 null`() {
        listOf(
            "",
            "   ",
            "aircontrol://",
            "aircontrol://connect",
            "aircontrol://connect?",
            "aircontrol://connect?#",
            "aircontrol://connect?" + "&".repeat(200),
            "aircontrol://connect?host=&port=&pin=",
            "aircontrol://connect?host=192.0.2.10&port=8080&pin=" + "x".repeat(5000),
            "aircontrol://" + "?&".repeat(500),
        ).forEach { bad ->
            // 只要不抛，返回 null 或一个对象都行 —— 这里只断言"不炸"
            parseConnectUri(bad)
        }
    }

    @Test
    fun `中文输入法的全角标点也能认（粘进来的串不该白粘）`() {
        // 真实粘出来的样子：全角标点 + 输入法塞的空格（`aircontrol: //connect? host=…`）
        val p = parseConnectUri("aircontrol： //connect？ host＝192。168。43。199 ＆port＝8088＃pin＝246835")
        assertNotNull(p, "全角标点折回半角后应当能解析")
        assertEquals("192.168.43.199", p.host)
        assertEquals(8088, p.port)
        assertEquals("246835", p.pin)
    }

}
