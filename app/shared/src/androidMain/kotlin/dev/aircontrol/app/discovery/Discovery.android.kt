package dev.aircontrol.app.discovery

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Android 侧：监听 Server服务端广播的 UDP 包。
 *
 * 只收不主动发 —— 手机不需要广播自己，服务端也不需要知道谁在找它。
 * 回调在后台线程，页面负责 `postToKuikly`。
 */
actual class DiscoveryScanner {
    @Volatile
    private var running = false
    private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    actual fun start(onFound: (DiscoveredServer) -> Unit) {
        if (running) return
        running = true
        thread = Thread({
            val s = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(DISCOVERY_PORT))
                    soTimeout = 1000
                }
            }.getOrNull() ?: run {
                running = false
                return@Thread
            }
            socket = s
            val buf = ByteArray(4096)
            try {
                while (running) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: Throwable) {
                        break
                    }
                    val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val source = packet.address?.hostAddress.orEmpty()
                    DiscoveryProtocol.parse(text, source)?.let(onFound)
                }
            } finally {
                runCatching { s.close() }
                socket = null
            }
        }, "aircontrol-discovery").apply {
            isDaemon = true
            start()
        }
    }

    actual fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
        thread?.interrupt()
        thread = null
    }
}

actual val discoverySupported: Boolean = true
