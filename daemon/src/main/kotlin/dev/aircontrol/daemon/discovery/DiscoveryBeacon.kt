package dev.aircontrol.daemon.discovery

import dev.aircontrol.daemon.protocol.DAEMON_VERSION
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * 局域网自动发现：Server服务端每隔几秒往局域网广播一条**不含连接码**的小 JSON。
 *
 * 为什么不用 mDNS/Bonjour：
 * - 它要额外的库或平台 API（Android 的 NsdManager、iOS 的 NWBrowser、JVM 的 JmDNS），
 *   三端各一套，反而更容易漂；
 * - 我们只需要"这台机器 + 端口 + 证书指纹"这四样，UDP 广播足够；
 * - 广播包**不带 PIN** ⇒ 发现不等于能连 —— 手机仍要输入电脑上的连接码，
 *   而且第一次还要在电脑上点「同意」。这让"发现"本身不成为一条攻击面。
 *
 * 包格式（**故意保持人可读**，出问题时抓包就能看懂）：
 * ```json
 * {"kind":"aircontrol","v":1,"name":"zhaoyu 的 Mac","ws":8080,"wss":8443,
 *  "fp":"AB:CD:…","ver":"0.2.7"}
 * ```
 * `host` **不在包里** —— 接收端用 UDP 包的源地址当 host，这样多网卡/多 IP
 * 时手机自动拿到"从它这个网络看过去"的那个地址。
 */
class DiscoveryBeacon(
    private val wsPort: Int,
    private val wssPort: Int? = null,
    private val fingerprintSha256: String = "",
    private val name: String = defaultName(),
    private val intervalMs: Long = 2000L,
) {
    @Volatile
    private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        val t = Thread({ loop() }, "aircontrol-discovery-beacon").apply {
            isDaemon = true
            start()
        }
        thread = t
    }

    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        DatagramSocket().use { socket ->
            runCatching { socket.broadcast = true }
            val payload = payloadJson().toByteArray(Charsets.UTF_8)
            while (running) {
                for (target in broadcastTargets()) {
                    runCatching {
                        socket.send(DatagramPacket(payload, payload.size, target, PORT))
                    }
                }
                runCatching { Thread.sleep(intervalMs) }
            }
        }
    }

    /** 包内容单独抽出来，好让测试钉住字段（它和 App 侧解析器是两份实现）。 */
    internal fun payloadJson(): String = buildJsonObject {
        put("kind", "aircontrol")
        put("v", 1)
        put("name", name)
        put("ws", wsPort)
        wssPort?.let { put("wss", it) }
        if (fingerprintSha256.isNotBlank()) put("fp", fingerprintSha256)
        put("ver", DAEMON_VERSION)
    }.toString()

    /** 有限广播 + 每个网卡的子网广播。只收 IPv4，避免把 v6 链路本地地址搅进来。 */
    private fun broadcastTargets(): Set<InetAddress> {
        val out = linkedSetOf<InetAddress>()
        runCatching { out += InetAddress.getByName("255.255.255.255") }
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .forEach { nic ->
                    nic.interfaceAddresses.forEach { addr ->
                        addr.broadcast?.let { out += it }
                    }
                }
        }
        return out
    }

    companion object {
        /** 与 App 侧 `DiscoveryProtocol.PORT` 保持一致（改一边就要改另一边 —— 有测试盯着 App 侧）。 */
        const val PORT: Int = 47823

        fun defaultName(): String {
            val host = runCatching { InetAddress.getLocalHost().hostName }.getOrNull()
                ?: System.getenv("HOSTNAME")
                ?: System.getenv("COMPUTERNAME")
                ?: "AirControl Server服务端"
            return host.take(64)
        }
    }
}
