package dev.aircontrol.daemon

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 配对审批的测试。
 *
 * 这里每条断言对应的都是**安全边界**：谁能进来、谁进不来、并发时会不会批错人。
 */
class PairingGateTest {

    @Test
    fun `同意则通过`() = runBlocking {
        val gate = PairingGate(timeoutMs = 5_000)
        val asked = async {
            gate.requestApproval("phone") { /* 提示会打到终端，这里不关心 */ }
        }
        // 等它登记
        withTimeout(2_000) { while (!gate.awaiting) delay(5) }
        assertTrue(gate.decide(true))
        assertEquals(true, asked.await())
    }

    @Test
    fun `拒绝则不通过`() = runBlocking {
        val gate = PairingGate(timeoutMs = 5_000)
        val asked = async { gate.requestApproval("phone") { } }
        withTimeout(2_000) { while (!gate.awaiting) delay(5) }
        assertTrue(gate.decide(false))
        assertEquals(false, asked.await())
    }

    @Test
    fun `没人回答则超时——返回 null 而不是 false`() = runBlocking {
        // null 和 false 语义不同：null = "没人管"，false = "明确拒绝"。
        // 上层要能区分（比如日志里说"没人确认"还是"被拒绝"）。
        val gate = PairingGate(timeoutMs = 200)
        val r = gate.requestApproval("phone") { }
        assertNull(r, "超时应当是 null，不是 false")
    }

    @Test
    fun `重复敲 y 不会重复生效——幂等`() = runBlocking {
        val gate = PairingGate(timeoutMs = 5_000)
        val asked = async { gate.requestApproval("phone") { } }
        withTimeout(2_000) { while (!gate.awaiting) delay(5) }
        assertTrue(gate.decide(true), "第一次应当命中")
        assertFalse(gate.decide(true), "第二次不该再命中（否则两个请求会共用一个答复）")
        asked.await()
    }

    @Test
    fun `同时只允许一个待批——后来的直接拒，不排队`() = runBlocking {
        // 这条是**安全属性**：两个请求同时在等，终端上先后打两行"允许吗"，
        // 用户根本分不清自己的 y 是回答谁的——分辨不清的确认比没有确认更危险。
        val gate = PairingGate(timeoutMs = 5_000)
        val first = async { gate.requestApproval("phone-A") { } }
        withTimeout(2_000) { while (!gate.awaiting) delay(5) }

        val second = gate.requestApproval("phone-B") { }
        assertEquals(false, second, "第二个必须被直接拒绝，不能排队")

        // 第一个仍然能被正常批准
        gate.decide(true)
        assertEquals(true, first.await())
    }

    @Test
    fun `作废不等于拒绝——连接断了不该被记成用户拒绝`() = runBlocking {
        val gate = PairingGate(timeoutMs = 5_000)
        val asked = async { gate.requestApproval("phone") { } }
        withTimeout(2_000) { while (!gate.awaiting) delay(5) }
        gate.cancelAll()
        assertNull(asked.await(), "作废应返回 null（同超时），不是 false")
        assertFalse(gate.awaiting)
    }

    @Test
    fun `无界面时可以用 approve 文件批准`() = runBlocking {
        // 这条对应真实的部署场景：服务器上没有 tmux、又是 nohup 起的，
        // stdin 是断开的，敲不了 y。所以额外认一个文件。
        val home = java.nio.file.Files.createTempDirectory("aircontrol-approve")
        try {
            val gate = PairingGate(timeoutMs = 5_000)
            gate.watchApprovalFile(home)
            val asked = async { gate.requestApproval("phone") { } }
            withTimeout(2_000) { while (!gate.awaiting) delay(5) }
            java.nio.file.Files.writeString(home.resolve("approve"), "y\n")
            assertEquals(true, asked.await())
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `approve 文件用完即删——否则下一个设备会被自动批准`() {
        val home = java.nio.file.Files.createTempDirectory("aircontrol-approve2")
        try {
            java.nio.file.Files.writeString(home.resolve("approve"), "y\n")
            val gate = PairingGate(timeoutMs = 300)
            gate.watchApprovalFile(home)
            Thread.sleep(900)          // 让轮询跑一轮
            assertFalse(
                java.nio.file.Files.exists(home.resolve("approve")),
                "文件必须被删掉：留着会变成\"永久自动批准\"",
            )
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `没人等的时候敲 y 不会被当成什么`() {
        val gate = PairingGate(timeoutMs = 1_000)
        assertFalse(gate.decide(true), "没有待批项时 decide 应当返回 false（幂等）")
        assertFalse(gate.awaiting)
    }
}
