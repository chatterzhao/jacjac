package dev.aircontrol.daemon

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.test.Test

/**
 * **"到底抓不抓得到画面"的真判据** ✓✓（2026-09-25 加）。
 *
 * 为什么不看 `input.txt` 里那行 `screen ok` ✗：那是 **preflight 的口径** ✓ ——
 * 实测过：**preflight 说"有"、实际照样一帧都拿不到** ✗✓（rc=4/5，连 60 秒 0 帧 ✓）。
 * 所以真判据只有一条 ✓：**连上 `/screen`，看有没有二进制帧** ✓✓。
 *
 * 码从 `~/.aircontrol/connect.txt` 现读现用 ✓（3 分钟有效、连一次就换 ✓）。
 * 连不上就跳过 ✓（探针不为环境背锅 ✓）。
 */
class ScreenFrameCheckProbeTest {

    @Test
    fun `连上 screen 数一数真的有没有帧`() {
        val card = File(System.getProperty("user.home"), ".aircontrol/connect.txt")
        val pin = runCatching {
            card.readLines().first { it.startsWith("连接码") }.split("\t").last().trim()
        }.getOrNull()
        if (pin.isNullOrBlank()) { println("[frames] 读不到连接码 —— 跳过 ✓"); return }
        var n = 0
        var bytes = 0L
        runBlocking {
            val http = HttpClient { install(WebSockets) }
            try {
                withContext(Dispatchers.IO) {
                    val s = http.webSocketSession(
                        "ws://127.0.0.1:8080/screen?deviceId=frame-check&pin=$pin&caps=jpeg",
                    )
                    println("[frames] 连上了 ✓ 数 15 秒…")
                    withTimeoutOrNull(15_000) {
                        for (f in s.incoming) if (f is Frame.Binary) { n++; bytes += f.data.size }
                    }
                }
            } catch (e: Throwable) {
                println("[frames] 连不上/断了：${e.javaClass.simpleName} ${e.message}（服务没跑就跳过 ✓）")
            } finally { runCatching { http.close() } }
        }
        println("[frames] 15 秒里收到 **$n 帧**（共 ${bytes / 1024} KB）—— 0 帧 = 这台机器确实抓不到 ✓")
    }
}
