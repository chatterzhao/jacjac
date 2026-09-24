package dev.aircontrol.daemon

import com.sun.net.httpserver.HttpServer
import dev.aircontrol.daemon.dist.ReleaseFeed
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * **网络层的规矩**（用户明确要求的 ✓）：
 *
 * > 默认走系统的网络 —— 它是代理就代理 ✓，它不是就不是 ✓。
 * > 但是遇到网络问题，先去掉代理 ✓。还是不通就提示网络不通 ✓。
 *
 * 两条判据：
 * ① **顺序**对（纯函数 ✓，不用网络 ✓）；
 * ② **代理坏了也兜得回来** ✓ —— 拿一个「接受连接但永远不回话」的假代理 ✓，
 *    让 [ReleaseFeed.fetchVia] 先撞它 ✗，再直连本地真服务器 ✓，必须拿到版本 ✓。
 *    这条完全本地、不碰互联网 ✓（所以它是确定性的 ✓）。
 */
class ReleaseFeedNetworkTest {

    private val closers = mutableListOf<() -> Unit>()

    @AfterTest
    fun cleanup() {
        closers.forEach { runCatching { it() } }
    }

    // ── ① 顺序：纯函数 ────────────────────────────────────────────────────────

    @Test
    fun `系统配了代理就先走代理，失败才直连`() {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890))
        assertEquals(listOf(proxy, Proxy.NO_PROXY), ReleaseFeed.attemptsFor(proxy, known = null))
    }

    @Test
    fun `系统没配代理就直连，不会硬造一个代理出来`() {
        assertEquals(listOf(Proxy.NO_PROXY), ReleaseFeed.attemptsFor(Proxy.NO_PROXY, known = null))
    }

    @Test
    fun `已经知道哪条通了就只走那条 —— 不再白等坏的那条`() {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 7890))
        // 上次直连成功 → 这次只直连（注意：**不**再试代理 ✓）
        assertEquals(listOf(Proxy.NO_PROXY), ReleaseFeed.attemptsFor(proxy, known = Proxy.NO_PROXY))
        // 上次代理成功 → 这次只走代理（必须走代理才能上网的环境 ✓）
        assertEquals(listOf(proxy), ReleaseFeed.attemptsFor(Proxy.NO_PROXY, known = proxy))
    }

    // ── ② 坏代理也能兜回来（本地假代理 + 本地真服务器）──────────────────────

    /** 假代理：接受 TCP 连接然后**什么都不回** ✗ —— 模拟"端口在听但转发坏了"。 */
    private fun deadProxy(): Int {
        val server = ServerSocket(0)
        closers.add { server.close() }
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching {
                    val s: Socket = server.accept()
                    // 收下连接、挂着不回 —— 真机上那台坏代理就是这个表现 ✓
                    closers.add { runCatching { s.close() } }
                }
            }
        }
        return server.localPort
    }

    /** 本地"版本源"：形状照 Gitee 的数组来（数组顺序不可信那点另有测试 ✓）。 */
    private fun localSource(body: String): Pair<ReleaseFeed.Source, Int> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/releases") { ex ->
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        closers.add { server.stop(0) }
        return ReleaseFeed.Source("local", "http://127.0.0.1:${server.address.port}/releases", isArray = true) to
            server.address.port
    }

    @Test
    fun `先撞上坏代理，直连那一步要把它兜回来`() {
        val (source, _) = localSource("""[{"tag_name":"v9.9.9"}]""")
        val bad = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", deadProxy()))

        // 先按系统设置走（坏代理）→ 拿不到 ✓
        val viaBadProxy = runCatching { ReleaseFeed.fetchVia(source, bad) }.getOrNull()
        assertTrue(viaBadProxy.isNullOrBlank(), "坏代理不该拿到结果（实际 $viaBadProxy）")

        // 去掉代理重试 → 必须拿到 ✓✓（这就是"遇到网络问题先去代理"那一手）
        val direct = ReleaseFeed.fetchVia(source, Proxy.NO_PROXY)
        assertEquals("9.9.9", direct, "直连该拿到版本")
    }

    @Test
    fun `本地真服务器自己也得能读出版本（对照，免得上面那条是假通过）`() {
        val (source, _) = localSource("""[{"tag_name":"v1.2.3"}]""")
        assertEquals("1.2.3", ReleaseFeed.fetchVia(source, Proxy.NO_PROXY))
    }

    @Test
    fun `数组里挑最大的，不信顺序`() {
        val (source, _) = localSource("""[{"tag_name":"v0.1.1"},{"tag_name":"v0.1.10"},{"tag_name":"v0.1.9"}]""")
        assertEquals("0.1.10", ReleaseFeed.fetchVia(source, Proxy.NO_PROXY))
    }

    @Test
    fun `服务器不在也能干净地返回 null，不抛`() {
        // 关掉一个端口上的监听，制造"连不上"
        val port = ServerSocket(0).use { it.localPort }
        val source = ReleaseFeed.Source("dead", "http://127.0.0.1:$port/x", isArray = true)
        val got = runCatching { ReleaseFeed.fetchVia(source, Proxy.NO_PROXY) }.getOrNull()
        assertTrue(got.isNullOrBlank(), "连不上就该是 null（实际 $got）")
    }
}

/**
 * **整条阶梯**跑一遍（不是只测其中一级 ✓）：
 * 系统配的代理是坏的 ✗ → 先撞它 ✓ → 再去掉代理重试 ✓ → **必须拿到版本** ✓。
 *
 * 这条直接对应那句要求：「默认走系统的网络……遇到网络问题，先去掉代理」✓。
 */
class ReleaseFeedLadderTest {

    @Test
    fun `坏代理下整条阶梯也能拿到版本`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/r") { ex ->
            val b = """[{"tag_name":"v0.1.62"}]""".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        server.start()
        val proxyServer = ServerSocket(0)
        val accepted = java.util.concurrent.atomic.AtomicInteger(0)
        kotlin.concurrent.thread(isDaemon = true) {
            while (!proxyServer.isClosed) {
                runCatching {
                    val s = proxyServer.accept()
                    accepted.incrementAndGet()
                    runCatching { s.close() }   // 收下就断：模拟转发坏了 ✓
                }
            }
        }
        try {
            val src = ReleaseFeed.Source("local", "http://127.0.0.1:${server.address.port}/r", isArray = true)
            val bad = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyServer.localPort))

            val got = ReleaseFeed.fetch(src, systemProxy = bad)

            assertEquals("0.1.62", got, "坏代理下也该拿到版本（先撞代理、再去掉代理重试 ✓）")
            assertTrue(accepted.get() > 0, "应当**先**试过系统代理（这一条的次序就是要求本身 ✓）")
        } finally {
            runCatching { server.stop(0) }
            runCatching { proxyServer.close() }
        }
    }
}
