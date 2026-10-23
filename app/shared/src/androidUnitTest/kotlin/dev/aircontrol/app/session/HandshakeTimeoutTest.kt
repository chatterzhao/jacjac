package dev.aircontrol.app.session

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 判据：握手超时**不能**以 `TimeoutCancellationException` 冒出去。
 *
 * 它是 `CancellationException` 的子类；`supervise()` 对取消是直接 rethrow 的，
 * 所以一旦漏出去，重连循环就静默退出 —— 现场表现是「界面永远停在重连中」。
 */
class HandshakeTimeoutTest {

    @Test
    fun `握手超时抛 IOException 而不是 Cancellation`() = runBlocking {
        val e = assertFailsWith<HandshakeTimeoutException> {
            withHandshakeTimeout(30) { awaitCancellation() }
        }
        assertTrue(e.message.orEmpty().contains("30"), "错误信息要带超时毫秒：${e.message}")
    }
}
