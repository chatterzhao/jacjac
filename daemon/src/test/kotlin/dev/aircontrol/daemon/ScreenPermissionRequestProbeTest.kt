package dev.aircontrol.daemon

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.send
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.test.Test

/**
 * **请系统弹"屏幕录制"授权框** ✓✓（2026-09-25 加，验的就是这一轮那个修复 ✓）。
 *
 * 连本机跑着的Server服务端（默认 8080 ✓），发一帧 `screen-permission` ✓ ——
 * Server服务端收到后会调 `CGRequestScreenCaptureAccess()` ✓ → **系统自己弹授权框** ✓✓。
 * 判据不在这个探针里 ✓，在**系统日志**和Server服务端日志里 ✓：
 * ```
 * Server服务端：/screen 已经**请系统弹了授权框** ✓（屏幕上会问一次「允许 AirControl 录制屏幕」✓）…
 * tccd  ：service=kTCCServiceScreenCapture … （一条**新的请求** ✓，对的是**当前这个二进制** ✓）
 * ```
 * 码从 `~/.aircontrol/connect.txt` 里读 ✓（3 分钟有效、连一次就换 ✓ —— 所以是**现读现用** ✓）。
 */
class ScreenPermissionRequestProbeTest {

    @Test
    fun `发一帧 screen-permission，请系统弹授权框`() {
        val card = File(System.getProperty("user.home"), ".aircontrol/connect.txt")
        val pin = runCatching {
            card.readLines().first { it.startsWith("连接码") }.split("\t").last().trim()
        }.getOrNull()
        if (pin.isNullOrBlank()) {
            println("[req] 读不到连接码（${card.path}）—— 跳过 ✓")
            return
        }
        println("[req] 用连接码 ${pin.take(2)}** 连 ws://127.0.0.1:8080/screen ✓")
        runBlocking {
            val http = HttpClient { install(WebSockets) }
            try {
                withContext(Dispatchers.IO) {
                    val s = http.webSocketSession(
                        "ws://127.0.0.1:8080/screen?deviceId=req-probe&pin=$pin&caps=jpeg",
                    )
                    s.send(Frame.Text("""{"type":"screen-permission"}"""))
                    println("[req] 发出去了 ✓ —— 判据在Server服务端日志和系统 tccd 日志里 ✓")
                    delay(6_000)
                }
            } catch (e: Throwable) {
                println("[req] 连不上/发失败：${e.message}（服务没跑就跳过 ✓）")
            } finally {
                runCatching { http.close() }
            }
        }
    }
}
