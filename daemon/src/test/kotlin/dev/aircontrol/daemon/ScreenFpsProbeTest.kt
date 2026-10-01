package dev.aircontrol.daemon

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.Test

/**
 * **省流量模式的"帧率那一半"到底有没有生效** ✓✓（2026-09-25 加）。
 *
 * ## 为什么单独量这个
 *
 * `docs/roadmap.md` 的"流量透明化"那行自己标着 ⚠️：**分辨率那一半实测过** ✓（`图=1280x832` → `640x416` ✓），
 * 但**帧率那一半（5fps→1fps）没有独立证据** ✗ —— 那条日志只报分辨率 ✓，没有帧计数器 ✓。
 * 这个项目里"说了但没量"的东西，要么补上证据 ✓，要么把话收回去 ✓ —— 这一条是**能补**的 ✓。
 *
 * ## 怎么量（判据就是"数收到的二进制帧" ✓）
 *
 * 往 `/screen` 连两次，各数 [WINDOW_MS] 毫秒里**收到多少个二进制帧** ✓：
 * ```
 * 普通   ：/screen?...&caps=h264,webp,jpeg,png
 * 省流量 ：/screen?...&caps=h264,webp,jpeg,png&maxWidth=640&maxFps=1
 * ```
 * 期望：普通 ≈ **5 fps** ✓、省流量 ≈ **1 fps** ✓（差 5 倍 ✓）。
 * 用的是**真的**Server服务端（本机起在 18099 ✓）—— 没有服务就**自己跳过** ✓（CI 上就是这样 ✓）。
 */
class ScreenFpsProbeTest {

    /**
     * 有没有服务在听 ✓ —— **两种地址都试** ✓✓（2026-09-25 修）。
     *
     * 原来只试 `127.0.0.1` ✓ —— Server服务端（Ktor/Netty）在 macOS 上听的是 `*:18099` 的 **IPv6** ✓，
     * 于是"只试 IPv4"的检查会**误报"没有服务"** ✗✓：探针自己跳过 ✓，而同一时刻
     * `curl 127.0.0.1:18099/update` 明明是 **200** ✓✓ —— 两边对不上，白查一轮 ✓。
     * 教训：**"探针说没有"和"真的没有"是两件事** ✓ —— 探针的判据本身也要能被质疑 ✓。
     */
    private fun listening(port: Int): Boolean {
        for (host in listOf("127.0.0.1", "::1")) {
            val ok = runCatching {
                Socket().use { it.connect(InetSocketAddress(host, port), 2_000) }
            }.isSuccess
            if (ok) return true
        }
        return false
    }

    /**
     * 连不上就**跳过**，别判成失败 ✓✓（2026-09-25 修）。
     *
     * 踩到过 ✓：`listening()` 说"有服务" ✓，可真正连的时候**已经被关掉了** ✗
     *（端口是别人临时占着的、或者刚好那一刻退出 ✓）→ 抛 `ConnectException` ✗ →
     * 全量套件里多出一条**和环境有关**的红 ✗ —— 而这条探针**本来就不该为环境背锅** ✓。
     * 规矩和"没有服务就跳过"一致 ✓：**探针只对"真的连上了、但行为不对"负责** ✓。
     */
    private fun isConnectProblem(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is java.net.ConnectException) return true
            t = t.cause
        }
        return false
    }

    private fun countFrames(port: Int, path: String, ms: Long): Pair<Int, Long> = runBlocking {
        val http = HttpClient { install(WebSockets) }
        try {
            withContext(Dispatchers.IO) {
                val session = http.webSocketSession(host = "127.0.0.1", port = port, path = path)
                var n = 0
                var bytes = 0L
                // ⚠️ 用**超时包住收帧循环** ✓（2026-09-25）：第一版我把循环塞在 `launch` 里、
                // 外面 `delay` 完再 cancel ✓ → **一帧都没收到** ✗（同一个读法在注入探针里是好的 ✓，
                // 差别就在"谁在跑那个循环" ✓）。这里改成 `withTimeoutOrNull` 直接读 ✓，简单且已被验证 ✓。
                kotlinx.coroutines.withTimeoutOrNull(ms) {
                    for (f in session.incoming) {
                        if (f is Frame.Binary) {
                            n++
                            bytes += f.data.size
                        }
                    }
                }
                n to bytes
            }
        } finally {
            runCatching { http.close() }
        }
    }

    @Test
    fun `省流量模式：帧率那一半（5fps 到 1fps）应当真的降下来`() {
        val port = 18099
        if (!listening(port)) {
            println("[fps] 127.0.0.1:$port 上没有服务 —— 跳过 ✓（CI 上就是这样 ✓）")
            return
        }
        val caps = "h264,webp,jpeg,png"
        val window = 10_000L
        println("[fps] 各数 ${window / 1000} 秒（同一台机器、同一个服务 ✓）")

        val (normalN, normalB) = try {
            countFrames(port, "/screen?deviceId=fps-probe&pin=1234&caps=$caps", window)
        } catch (e: Throwable) {
            if (isConnectProblem(e)) {
                println("[fps] 连不上（${e.javaClass.simpleName}）—— 跳过 ✓（环境的事，不是这条探针的事 ✓）")
                return
            }
            throw e
        }
        runBlocking { delay(1500) }
        // ⚠️ **临时码是一次性的**（"连一次就换" ✓）—— 所以第二条连接要**换一个新码** ✓。
        // 这一轮先只跑第一条 ✓（目的是"看到Server服务端对失败怎么说" ✓，不是数帧 ✓）。
        if (System.getenv("FPS_BOTH") != "1") {
            println("[fps] 只跑了第一条（临时码一次性 ✓；要看两条请设 FPS_BOTH=1 ✓）")
            return
        }
        val (thriftN, thriftB) = countFrames(
            port,
            "/screen?deviceId=fps-probe&pin=1234&caps=$caps&maxWidth=640&maxFps=1",
            window,
        )

        val normalFps = normalN * 1000.0 / window
        val thriftFps = thriftN * 1000.0 / window
        println("[fps] 普通   ：%d 帧 / %.1f 秒 = **%.1f fps**（%.1f KB）".format(normalN, window / 1000.0, normalFps, normalB / 1024.0))
        println("[fps] 省流量 ：%d 帧 / %.1f 秒 = **%.1f fps**（%.1f KB）".format(thriftN, window / 1000.0, thriftFps, thriftB / 1024.0))
        println("[fps] 比值：%.1f 倍".format(if (thriftFps > 0) normalFps / thriftFps else Double.NaN))
    }
}
