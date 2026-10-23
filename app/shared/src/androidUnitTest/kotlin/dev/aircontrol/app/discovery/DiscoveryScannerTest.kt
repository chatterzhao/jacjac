package dev.aircontrol.app.discovery

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Android 侧扫描器的**真收包**判据：起真 socket → 往本机 47823 发一个包 → 回调拿到。
 *
 * 为什么值得一条测试：广播这条链最容易"编译过、真机上什么都没收到"，
 * 而模拟器 NAT 又收不到宿主机的广播。用 JVM 本机 UDP 至少把
 * 「绑定端口 → 收包 → 解析 → 回调」这段钉住；跨网络那一段由 daemon 侧的
 * Python 监听 + 真机手测补。
 */
class DiscoveryScannerTest {

    @Test
    fun `收得到广播并解析出机器`() {
        val latch = CountDownLatch(1)
        var got: DiscoveredServer? = null
        val scanner = DiscoveryScanner()
        // 只认我们自己发的包：测试机上可能真有 daemon 在广播（端口一样），
        // 不能把第一条收到的包当成自己的 —— 那会让这条测试变成"看环境脸色"。
        scanner.start { server ->
            if (server.name == "unit-test") {
                got = server
                latch.countDown()
            }
        }
        try {
            // 让扫描线程先 bind（bind 失败时它会自己退出，latch 不会到）
            Thread.sleep(300)
            val payload = """{"kind":"aircontrol","v":1,"name":"unit-test","ws":18083,"ver":"0.2.7"}"""
                .toByteArray(Charsets.UTF_8)
            DatagramSocket().use { s ->
                s.send(
                    DatagramPacket(
                        payload,
                        payload.size,
                        InetAddress.getByName("127.0.0.1"),
                        DISCOVERY_PORT,
                    ),
                )
            }
            assertTrue(latch.await(3, TimeUnit.SECONDS), "3 秒内没收到自己发的 UDP 包")
            assertEquals("unit-test", got?.name)
            assertEquals("127.0.0.1", got?.host)
            assertEquals(18083, got?.port)
        } finally {
            scanner.stop()
        }
    }
}
