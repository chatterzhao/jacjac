package dev.aircontrol.daemon

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlin.test.assertNotNull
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

/**
 * **同一台设备搭同一个答复** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么值得单独钉一条
 *
 * 一台手机同时连**三条**通道（`/ws` 会话 ✓、`/term` 终端 ✓、`/screen` 画面 ✓），
 * 而**三条各自都要批准** ✓（`ensureChannelApproved` ✓）。原来那句
 * `if (pending != null) return false` ✗ ⇒ **同一台设备的第 2、3 条会被当成攻击者拒掉** ✗✓ ——
 * 现象就是"终端连上了、会话被拒"或者反过来 ✓，用户完全看不懂 ✓。
 *
 * ⚠️ 而"**同一时刻只允许一个待批**"这条设计**必须保住** ✓（它防的是
 * "用户分不清哪个 y 是回答谁的" ✓ —— 分辨不清的确认比没有确认更危险 ✓）：
 * 所以这里**同时**钉两件事 ✓：
 * · **同键** ⇒ 搭车 ✓，而且**只问一次** ✓（不会出现两条提示 ✓）；
 * · **不同键** ⇒ 仍然直接拒 ✓（防攻击者的行为一字未改 ✓）。
 */
class PairingGateJoinTest {

    private fun gate() = PairingGate(timeoutMs = 5_000L)

    @Test
    fun `同一台设备的三条通道只问一次`() = runBlocking {
        val g = gate()
        var asked = 0
        val a = async { g.requestApproval("dev-1", "OPPO") { asked++ } }
        // 等第一条真的挂上 ✓
        while (g.pendingKeyForTest == null) delay(5)
        val b = async { g.requestApproval("dev-1", "OPPO") { asked++ } }
        val c = async { g.requestApproval("dev-1", "OPPO") { asked++ } }
        delay(80)
        assertEquals(1, asked, "同一台设备只该问一次 —— 问三次用户根本分不清哪个 y 是回答谁的")
        g.decide(true)
        assertEquals(true, a.await(), "发起者拿到批准")
        assertEquals(true, b.await(), "搭车者拿到同一个批准")
        assertEquals(true, c.await(), "搭车者拿到同一个批准")
    }

    @Test
    fun `不同设备仍然直接拒`() = runBlocking {
        val g = gate()
        val a = async { g.requestApproval("dev-1", "A") { } }
        while (g.pendingKeyForTest == null) delay(5)
        // ⚠️ 防攻击者的原意**不能丢** ✗：另一台设备来 ⇒ 直接 false（让它排队等时间窗口 ✓）
        assertEquals(false, g.requestApproval("dev-2", "B") { })
        g.decide(false)
        assertEquals(false, a.await())
    }

    @Test
    fun `搭车的不会把发起者的待批清掉`() = runBlocking {
        val g = gate()
        val a = async { g.requestApproval("dev-1", "A") { } }
        while (g.pendingKeyForTest == null) delay(5)
        val b = async { g.requestApproval("dev-1", "A") { } }
        delay(60)
        // 搭车的那条**不能**负责收摊 ✗ —— 否则发起者还挂着，pending 却没了
        assertNotNull(g.pendingKeyForTest, "搭车者不该把 pending 清掉")
        g.decide(true)
        assertEquals(true, a.await())
        assertEquals(true, b.await())
    }

    @Test
    fun `没窗口时——写待批标记，并把"怎么同意"写进 connect_txt`() {
        // ⚠️⚠️ **这条钉的是"旧 JDialog 退休之后，兜底路还在"** ✗✓（2026-10-01 ✓）。
        //
        // 背景：那个 Swing 框在**服务进程**里跑 ✓，而服务带 `-Dapple.awt.UIElement=true` ✓
        // ⇒ **它拿不到焦点** ✗（本仓做过对照实验 ✓，两种顺序都是 `focused=false` ✓）。
        // ⇒ 把框删了 ✓，改成「写标记 ＋ 叫窗口」✓。
        //
        // ⚠️ **而"窗口也叫不起来"的极端场合【必须还有一条路】** ✗✓ ——
        //   就是这一条要钉住的东西 ✓：**`connect.txt` 里得写着怎么手工同意** ✓。
        //   删框的时候最容易顺手把这条也删掉 ✓，然后**用户那边就只剩"连不上"** ✗。
        val home = java.nio.file.Files.createTempDirectory("aircontrol-askfile")
        try {
            PairingGate.askViaWindowOrFile(home, "phone", "局域网")
            val pend = home.resolve("pending-approval")
            assertTrue(
                java.nio.file.Files.exists(pend),
                "待批标记必须写出来 —— 桌面窗口靠它知道有人在等",
            )
            val txt = java.nio.file.Files.readString(home.resolve("connect.txt"))
            assertTrue(txt.contains("phone"), "connect.txt 里要有设备名：$txt")
            assertTrue(txt.contains("approve"), "connect.txt 里要写着怎么手工同意：$txt")
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `没人理它时——待批标记会过期，不会一直挂着`() {
        // 标记里带着过期时间 ✓。窗口那边按它判断"还用不用问" ✓ ——
        // **一个永不过期的待批标记 = 窗口永远在问一个早就没人等的请求** ✗。
        val home = java.nio.file.Files.createTempDirectory("aircontrol-askttl")
        try {
            PairingGate.askViaWindowOrFile(home, "phone", "局域网")
            val line = java.nio.file.Files.readString(home.resolve("pending-approval"))
            val parts = line.trim().split("\t")
            assertEquals(3, parts.size, "标记格式是 设备名\\t来源\\t过期时刻：$line")
            val deadline = parts[2].toLong()
            assertTrue(
                deadline > System.currentTimeMillis(),
                "过期时刻必须【在将来】—— 否则窗口一看到就当成过期的了",
            )
            assertTrue(
                deadline <= System.currentTimeMillis() + PairingGate.DEFAULT_TIMEOUT_MS + 1_000,
                "过期时刻不该超过【等待时限】—— 那会让标记比请求活得久",
            )
        } finally {
            home.toFile().deleteRecursively()
        }
    }
}
