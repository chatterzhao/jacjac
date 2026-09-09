package dev.aircontrol.client.protocol

import dev.aircontrol.client.session.decodeMessageOrNull
import dev.aircontrol.client.protocol.Error as ProtocolError
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 协议 codec：每种消息 encode→decode round-trip；未知 type 走容错路径。 */
class AirMessageCodecTest {

    private val json = Json {
        classDiscriminator = "type"
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun roundTrip(message: AirMessage, assertion: (AirMessage) -> Unit) {
        val encoded = json.encodeToString(AirMessage.serializer(), message)
        val decoded = json.decodeFromString(AirMessage.serializer(), encoded)
        assertEquals(message, decoded)
        assertion(decoded)
    }

    @Test
    fun `hello round-trip`() = roundTrip(Hello("123456", "aircontrol-client")) {
        assertIs<Hello>(it)
        assertEquals("123456", it.pin)
    }

    @Test
    fun `prompt round-trip`() = roundTrip(Prompt("ls -la")) {
        assertIs<Prompt>(it)
        assertEquals("ls -la", it.text)
    }

    @Test
    fun `output round-trip`() = roundTrip(Output("total 0")) {
        assertIs<Output>(it)
        assertEquals("total 0", it.data)
    }

    @Test
    fun `screenshot_req round-trip`() = roundTrip(ScreenshotReq) {
        assertIs<ScreenshotReq>(it)
    }

    @Test
    fun `screenshot round-trip`() = roundTrip(Screenshot("aGVsbG8=")) {
        assertIs<Screenshot>(it)
        assertEquals("aGVsbG8=", it.dataBase64)
    }

    @Test
    fun `error round-trip`() = roundTrip(ProtocolError("E_AUTH", "pin mismatch")) {
        assertIs<ProtocolError>(it)
        assertEquals("E_AUTH", it.code)
    }

    @Test
    fun `ping round-trip`() = roundTrip(Ping(1_700_000_000L)) {
        assertIs<Ping>(it)
        assertEquals(1_700_000_000L, it.ts)
    }

    @Test
    fun `pong round-trip`() = roundTrip(Pong(1_700_000_001L)) {
        assertIs<Pong>(it)
        assertEquals(1_700_000_001L, it.ts)
    }

    @Test
    fun `wire format carries type discriminator`() {
        val wire = json.encodeToString(AirMessage.serializer(), Hello("1", "c"))
        assertTrue(wire.contains("\"type\":\"hello\""))
    }

    @Test
    fun `unknown type degrades to null instead of throwing`() {
        // sealed 根类型解未知判别符会抛 SerializationException；
        // 会话层必须经 decodeMessageOrNull 降级，不得中断
        val raw = """{"type":"future_frame","payload":"x"}"""
        assertFailsWith<SerializationException> {
            json.decodeFromString(AirMessage.serializer(), raw)
        }
        assertNull(decodeMessageOrNull(raw, json))
    }

    @Test
    fun `malformed json degrades to null instead of throwing`() {
        assertNull(decodeMessageOrNull("not-json", json))
        assertNull(decodeMessageOrNull("""{"type":"hello"}""", json)) // 缺字段
    }
}
