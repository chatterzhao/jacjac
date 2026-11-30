package dev.aircontrol.app.screen

import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `/screen` 通道「**补要能力状态**」的判据（2026-10-25 加）。
 *
 * ## 验的是哪一件事
 *
 * 服务端在 `/screen attach` **那一刻**推一帧能力（`{"type":"input",…}`），
 * 而 Client客户端 的读循环**可能还没起来** ⇒ 那一帧就丢了 ⇒ 界面以为"这机器点不了" ⇒
 * 整块屏幕只能看、触摸全被吞掉。
 *
 * 补法是：[ScreenChannel] 连上后按 300ms / 1.2s / 2.5s 三次补发 `{"type":"state?"}`，
 * 服务端见到就**再推一次**能力（见 `DaemonServer` 的 `/screen` 文本帧分支），
 * **收到第一帧能力就停**。
 *
 * ## 为什么必须造一个假 Server
 *
 * 这条逻辑的输入是"**attach 那一帧丢了**"——真服务端**不会按需丢掉**它，
 * 所以拿真 daemon 只能验到"正常时能收到"，**验不到补要**。这里的假 Server
 * 故意"**先不发，等它来问再发**"，那正是丢帧的样子。
 *
 * ## 边界（说清楚，别把这份判据读大）
 *
 * 这份测试跑在 **JVM（androidUnitTest）** 上，验的是 **commonMain 里同一份 [ScreenChannel]**；
 * iOS 上真正跑起来的那条（Ktor Darwin 引擎 + `SharedScreenChannel` 桥）**仍属待复核**——
 * 2026-10-25 想在本机模拟器上验，但**宿主屏幕处于锁屏**，系统"在 AirControl 中打开？"
 * 与页面内的确认框都点不到（没有 Simulator.app / 点击注入工具）⇒ 见 `docs/input-ux.md` §二十二。
 */
class ScreenChannelCapabilityRetryTest {

    @Test
    fun `丢了 attach 那一帧会在补要后恢复可点`() = runBlocking {
        val server = FakeScreenServer(sendOnAttach = false, answerStateAsk = true)
        server.start()
        val caps = CopyOnWriteArrayList<String>()
        val channel = newChannel(server) { caps += it }
        try {
            channel.connect()
            withTimeout(10_000) {
                while (caps.isEmpty()) delay(20)
            }
            assertTrue(server.asks >= 1, "attach 那一帧没发 ⇒ 必须补要，实际一次都没问")
            assertEquals(1, server.asks, "拿到能力之后不该再问（300ms 那次问完就该停）")
            // 跨过第二、三个补要窗口：停了才是"拿到就停"，不是"反正还会再问"
            delay(3_000)
            assertEquals(1, server.asks, "收到能力后仍在补要 ⇒ 会把服务端日志刷爆")
        } finally {
            channel.disconnect()
            server.stop()
        }
    }

    @Test
    fun `attach 那一帧没丢就一次都不补要`() = runBlocking {
        val server = FakeScreenServer(sendOnAttach = true, answerStateAsk = true)
        server.start()
        val caps = CopyOnWriteArrayList<String>()
        val channel = newChannel(server) { caps += it }
        try {
            channel.connect()
            withTimeout(10_000) {
                while (caps.isEmpty()) delay(20)
            }
            // 跨过全部三个补要窗口：能力已收到就一次都不该补要
            delay(3_000)
            assertEquals(0, server.asks, "能力已经收到还补要 ⇒ 每一轮 attach 都多一条无用报文")
        } finally {
            channel.disconnect()
            server.stop()
        }
    }

    @Test
    fun `没人回答时补要三次就停`() = runBlocking {
        val server = FakeScreenServer(sendOnAttach = false, answerStateAsk = false)
        server.start()
        val caps = CopyOnWriteArrayList<String>()
        val channel = newChannel(server) { caps += it }
        try {
            channel.connect()
            // 300 + 1200 + 2500 = 4000ms；慢机器上按条件等，不用固定墙钟卡死。
            withTimeout(10_000) {
                while (server.asks < 3) delay(20)
            }
            assertEquals(3, server.asks, "补要次数应恰为三次（300ms / 1.2s / 2.5s）")
            delay(1_200)
            assertEquals(3, server.asks, "三次之后必须收手；无限补要就是拿日志换焦虑")
        } finally {
            channel.disconnect()
            server.stop()
        }
    }

    private fun newChannel(server: FakeScreenServer, onCapability: (String) -> Unit): ScreenChannel =
        ScreenChannel(
            host = "127.0.0.1",
            port = server.port,
            pin = "1234",
            deviceId = "capability-probe",
            token = "",
            onFrame = {},
            onCapability = onCapability,
        )
}

/**
 * 只做 `/screen` 这件事的假 Server：可以"**attach 时不发能力**"、可以"**问才发**"。
 *
 * 用真的 Ktor Server（ctor 3.2.3，与 Client客户端 同版本）而不是手搓 WebSocket 帧：
 * 握手 / 掩码 / 分片这些**不是被测对象**，手搓只会把测试自己的错混进来。
 */
private class FakeScreenServer(
    private val sendOnAttach: Boolean,
    private val answerStateAsk: Boolean,
) {

    private val seenTexts = CopyOnWriteArrayList<String>()
    private var engine: EmbeddedServer<*, *>? = null

    var port: Int = 0
        private set

    /** 收到几条补要（`{"type":"state?"}`）。 */
    val asks: Int get() = seenTexts.count { it.contains("state?") }

    fun start() {
        // 先占一个空闲端口再放掉：Ktor 的 `port = 0` 拿不到"实际端口"，测试里又必须知道它
        port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        val server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            install(WebSockets)
            routing {
                webSocket("/screen") {
                    if (sendOnAttach) send(Frame.Text(CAPABILITY))
                    for (frame in incoming) {
                        if (frame !is Frame.Text) continue
                        val text = frame.readText()
                        seenTexts += text
                        if (answerStateAsk && text.contains("state?")) send(Frame.Text(CAPABILITY))
                    }
                }
            }
        }
        engine = server
        server.start(wait = false)
        waitUntilListening()
    }

    fun stop() {
        runCatching { engine?.stop(0, 1_000) }
        engine = null
    }

    private fun waitUntilListening() {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return
            Thread.sleep(20)
        }
        error("假 Server 没在 5 秒内监听起来（端口 $port）")
    }

    private companion object {
        /** 与 daemon 推的形状同源（Client客户端 只透传，不解析）——见 `DaemonServer.sendScreenState`。 */
        const val CAPABILITY =
            """{"type":"input","click":{"available":true,"reason":"","openSettings":false},"text":{"available":true}}"""
    }
}
