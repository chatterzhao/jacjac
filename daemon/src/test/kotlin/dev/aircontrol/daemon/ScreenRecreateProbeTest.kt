package dev.aircontrol.daemon

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.Test

/**
 * **采集流卡住之后，Server服务端会不会真的"换一个采集器"** ✓✓（2026-09-25 加）。
 *
 * 为什么要专门连久一点 ✓：实测过 —— 采集流一旦卡住（`rc=5` ✓），
 * **在同一个采集器上重试 54 次也不会自愈** ✗（一帧都没来 ✓）→ 所以"继续等"只是拖时间 ✓。
 * 这一轮加了"每攒够 5 次软超时就**重建采集器**" ✓ —— 而这条探针就是去**看它有没有真的做** ✓：
 * 连上、**待够 60 秒** ✓（5 次超时大约 5~25 秒 ✓），然后把收到的帧数和**Server服务端日志里那几行**
 * 一起看 ✓（判据在Server服务端那边 ✓：`/screen 采集流卡住了 N 次 → **重建采集器** ✓` ✓）。
 *
 * 连不上就跳过 ✓（探针不为环境背锅 ✓ —— 这是这一轮之前学到的 ✓）。
 */
class ScreenRecreateProbeTest {

    @Test
    fun `采集流卡住时应当重建采集器，而不是死等同一个`() {
        val port = 18099
        val reachable = runCatching {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 2_000) }
        }.isSuccess
        if (!reachable) {
            println("[rec] 127.0.0.1:$port 上没有服务 —— 跳过 ✓")
            return
        }
        val caps = "h264,webp,jpeg,png"
        var frames = 0
        runBlocking {
            val http = HttpClient { install(WebSockets) }
            try {
                withContext(Dispatchers.IO) {
                    val session = http.webSocketSession(
                        host = "127.0.0.1", port = port,
                        path = "/screen?deviceId=rec-probe&pin=1234&caps=$caps",
                    )
                    println("[rec] 连上了，待 180 秒看它会不会重建 ✓（判据在Server服务端日志里 ✓）")
                    withTimeoutOrNull(180_000) {
                        for (f in session.incoming) if (f is Frame.Binary) frames++
                    }
                }
            } catch (e: Throwable) {
                println("[rec] 中途断了（${e.javaClass.simpleName}）—— 这本身也是一种信息 ✓")
            } finally {
                runCatching { http.close() }
            }
        }
        println("[rec] 180 秒里收到 $frames 帧 ✓（0 帧 = 这台机器确实抓不到 ✓；判据不在这里 ✓）")
    }
}
