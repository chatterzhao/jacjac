package dev.aircontrol.app.discovery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DiscoveryProtocolTest {

    @Test
    fun `正常广播包解析出名称地址端口`() {
        val p = DiscoveryProtocol.parse(
            """{"kind":"aircontrol","v":1,"name":"书房的 Mac","ws":8080,"ver":"0.2.7"}""",
            "192.168.1.20",
        )
        assertEquals("书房的 Mac", p?.name)
        assertEquals("192.168.1.20", p?.host)
        assertEquals(8080, p?.port)
        assertEquals("0.2.7", p?.version)
    }

    @Test
    fun `带 TLS 的包把指纹和加密端口也带出来`() {
        val p = DiscoveryProtocol.parse(
            """{"kind":"aircontrol","v":1,"name":"Mac","ws":8080,"wss":8443,"fp":"AB:CD","ver":"0.2.7"}""",
            "10.0.0.5",
        )
        assertEquals(8443, p?.wssPort)
        assertEquals("AB:CD", p?.fingerprint)
    }

    @Test
    fun `host 用包的源地址，不信包里写的`() {
        val p = DiscoveryProtocol.parse(
            """{"kind":"aircontrol","v":1,"name":"Mac","ws":8080,"host":"evil.example"}""",
            "192.168.1.9",
        )
        assertEquals("192.168.1.9", p?.host)
    }

    @Test
    fun `不是我们的包一律 null`() {
        assertNull(DiscoveryProtocol.parse("""{"kind":"other","v":1,"ws":1}""", "1.2.3.4"))
        assertNull(DiscoveryProtocol.parse("""{"kind":"aircontrol","v":2,"ws":1}""", "1.2.3.4"))
        assertNull(DiscoveryProtocol.parse("""{"kind":"aircontrol","v":1}""", "1.2.3.4"))
        assertNull(DiscoveryProtocol.parse("""{"kind":"aircontrol","v":1,"ws":70000}""", "1.2.3.4"))
        assertNull(DiscoveryProtocol.parse("not json", "1.2.3.4"))
        assertNull(DiscoveryProtocol.parse("""{"kind":"aircontrol","v":1,"ws":8080}""", ""))
    }

    @Test
    fun `没写 name 时用源地址当名字`() {
        val p = DiscoveryProtocol.parse("""{"kind":"aircontrol","v":1,"ws":8080}""", "192.168.1.9")
        assertEquals("192.168.1.9", p?.name)
    }

    @Test
    fun `key 用 host+端口，同机重复广播能去重`() {
        val a = DiscoveredServer("A", "192.168.1.9", 8080)
        val b = DiscoveredServer("A 改名", "192.168.1.9", 8080)
        assertEquals(a.key, b.key)
    }
}
