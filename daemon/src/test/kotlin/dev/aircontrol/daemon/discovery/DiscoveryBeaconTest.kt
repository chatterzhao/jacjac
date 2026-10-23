package dev.aircontrol.daemon.discovery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 广播包的**字段契约**：App 侧的 `DiscoveryProtocol.parse` 按这几个键读。
 * 两份实现分属两个 Gradle 构建，没法共享代码 —— 所以至少把服务端这份钉住。
 */
class DiscoveryBeaconTest {

    @Test
    fun `包的键和值都是 App 认的那几个`() {
        val b = DiscoveryBeacon(
            wsPort = 18083,
            wssPort = 18443,
            fingerprintSha256 = "AB:CD",
            name = "书房的 Mac",
        )
        val o = Json.parseToJsonElement(b.payloadJson()).jsonObject
        assertEquals("aircontrol", o["kind"]?.jsonPrimitive?.content)
        assertEquals(1, o["v"]?.jsonPrimitive?.int)
        assertEquals("书房的 Mac", o["name"]?.jsonPrimitive?.content)
        assertEquals(18083, o["ws"]?.jsonPrimitive?.int)
        assertEquals(18443, o["wss"]?.jsonPrimitive?.int)
        assertEquals("AB:CD", o["fp"]?.jsonPrimitive?.content)
        assertTrue(o["ver"]?.jsonPrimitive?.content?.isNotBlank() == true)
        // **绝不能有 PIN** —— 发现不等于能连（有这个字段就是安全事件）
        assertTrue(o["pin"] == null && o["code"] == null, "广播包里不许出现连接码：$o")
    }

    @Test
    fun `没开 TLS 时 wss 和 fp 不出现`() {
        val o = Json.parseToJsonElement(DiscoveryBeacon(wsPort = 8080).payloadJson()).jsonObject
        assertTrue(o["wss"] == null)
        assertTrue(o["fp"] == null)
        assertEquals(8080, o["ws"]?.jsonPrimitive?.int)
    }
}
