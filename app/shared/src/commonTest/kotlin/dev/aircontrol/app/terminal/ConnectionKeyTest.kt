package dev.aircontrol.app.terminal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * **连接身份的判据** ✓✓ —— 把 2026-10-05 那次「搬连接态」的行为钉死 ✓。
 *
 * ★ 它证明的是：搬运前后，同一个输入给出同一个输出 ✓ —— ★ 而那就是「行为等价」✓。
 */
class ConnectionKeyTest {

    @Test
    fun same_input_gives_same_key() {
        val a = connectionKey("1.2.3.4:8080", "1234", "tok")
        val b = connectionKey("1.2.3.4:8080", "1234", "tok")
        assertEquals(a, b, "同一个连接身份必须稳定 ✓")
    }

    @Test
    fun different_endpoint_gives_different_key() {
        assertNotEquals(
            connectionKey("1.2.3.4:8080", "1234", "tok"),
            connectionKey("1.2.3.4:9090", "1234", "tok"),
        )
    }

    @Test
    fun different_pin_gives_different_key() {
        assertNotEquals(
            connectionKey("1.2.3.4:8080", "1234", "tok"),
            connectionKey("1.2.3.4:8080", "5678", "tok"),
            "换连接码就是换了一次连接 ✓",
        )
    }

    @Test
    fun different_token_gives_different_key() {
        assertNotEquals(
            connectionKey("1.2.3.4:8080", "1234", "old"),
            connectionKey("1.2.3.4:8080", "1234", "new"),
            "只比 host:port 不够：paired 之后 token 会变，那是一次新的连接 ✓",
        )
    }

    @Test
    fun key_format_is_unchanged() {
        assertEquals(
            "1.2.3.4:8080|pin=1234|token=tok",
            connectionKey("1.2.3.4:8080", "1234", "tok"),
            "这一条就是行为等价本身：格式一个字符都不能差 ✓",
        )
    }
}
