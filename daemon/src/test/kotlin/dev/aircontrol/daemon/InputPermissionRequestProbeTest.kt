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
 * **请系统弹"辅助功能"授权框** ✓✓（2026-09-25 加，和屏幕录制那条对称 ✓）。
 *
 * 发一帧 `input-permission` ✓ → Server服务端会调 `AXIsProcessTrustedWithOptions({prompt: true})` ✓ →
 * **系统自己弹框** ✓✓。判据在系统日志里 ✓：
 * `AUTHREQ_SUBJECT: subject=dev.aircontrol.daemon … kTCCServiceAccessibility` ✓（对的是**当前二进制** ✓）。
 * 码现读现用 ✓（`~/.aircontrol/connect.txt` ✓，3 分钟有效、连一次就换 ✓）。
 */
class InputPermissionRequestProbeTest {

    @Test
    fun `发一帧 input-permission，请系统弹辅助功能授权框`() {
        val card = File(System.getProperty("user.home"), ".aircontrol/connect.txt")
        val pin = runCatching {
            card.readLines().first { it.startsWith("连接码") }.split("\t").last().trim()
        }.getOrNull()
        if (pin.isNullOrBlank()) { println("[req2] 读不到连接码 —— 跳过 ✓"); return }
        println("[req2] 用连接码 ${pin.take(2)}** 连 ws://127.0.0.1:8080/screen ✓")
        runBlocking {
            val http = HttpClient { install(WebSockets) }
            try {
                withContext(Dispatchers.IO) {
                    val s = http.webSocketSession(
                        "ws://127.0.0.1:8080/screen?deviceId=req2-probe&pin=$pin&caps=jpeg",
                    )
                    s.send(Frame.Text("""{"type":"input-permission"}"""))
                    println("[req2] 发出去了 ✓ —— 判据在Server服务端日志和系统 tccd 日志里 ✓")
                    delay(6_000)
                }
            } catch (e: Throwable) {
                println("[req2] 连不上/发失败：${e.message}（服务没跑就跳过 ✓）")
            } finally { runCatching { http.close() } }
        }
    }
}
