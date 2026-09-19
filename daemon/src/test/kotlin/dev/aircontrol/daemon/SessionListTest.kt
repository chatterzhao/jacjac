package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.server.engine.ApplicationEngine
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * 会话清单（快照帧）：一机多脑的发现与切换。
 *
 * 客户端的说法是「会话」——一个会话就是一个在跑的大脑，tmux 窗口是实现细节。
 */
class SessionListTest {

    private companion object {
        const val PIN = "424242"
        const val TIMEOUT_MS = 20_000L
    }

    private var engine: ApplicationEngine? = null
    private var sessionName: String = ""

    @AfterTest
    fun tearDown() {
        engine?.stop(100, 500)
        engine = null
        if (sessionName.isNotEmpty()) {
            runCatching { ProcessBuilder("tmux", "kill-session", "-t", sessionName).start().waitFor() }
        }
    }

    private fun startDaemon(): Int {
        sessionName = "aircontrol-sessions-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val e = DaemonServer(port = 0, pin = PIN, tmux = TmuxSession(sessionName)).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    /** 裸 WS 客户端：只关心文本帧里的 JSON。 */
    private class RawClient(private val ws: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession) {
        suspend fun send(text: String) = ws.send(Frame.Text(text))

        suspend fun awaitJson(needle: String, timeoutMs: Long = TIMEOUT_MS): String =
            withTimeout(timeoutMs) {
                while (true) {
                    when (val frame = ws.incoming.receive()) {
                        is Frame.Text -> {
                            val text = frame.readText()
                            if (text.contains(needle)) return@withTimeout text
                        }
                        is Frame.Close -> error("连接被关闭，未等到 $needle")
                        else -> Unit
                    }
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
    }

    /** 两种方式验同一个事实：**能发现多个会话，且能切换**。 */
    @Test
    fun `lists sessions and switches between them`() = runTest(timeout = 90.seconds) {
        val port = startDaemon()
        withContext(Dispatchers.Default) {
            val http = HttpClient { install(WebSockets) }
            try {
                val ws = http.webSocketSession("ws://127.0.0.1:$port/ws")
                try {
                    val client = RawClient(ws)
                    client.send("""{"type":"hello","pin":"$PIN","clientName":"session-test","protocol":1}""")
                    // 初始应只有一个会话
                    val first = client.awaitJson("\"type\":\"sessions\"")
                    assertTrue(first.contains("\"index\":0"), "应能看到会话 0：$first")

                    // 再开一个窗口 = 再起一个大脑
                    ProcessBuilder("tmux", "new-window", "-t", sessionName).start().waitFor()

                    // watchLoop 每 2s 重估一次，等它推新快照
                    val updated = client.awaitJson("\"index\":1", timeoutMs = 15_000)
                    assertTrue(updated.contains("\"index\":1"), "新会话应出现在清单里：$updated")

                    // 切回会话 0
                    client.send("""{"type":"switch_session","index":0}""")
                    val switched = client.awaitJson("\"active\":true", timeoutMs = 15_000)
                    assertTrue(
                        Regex("\"index\":0,\"name\":\"[^\"]*\",\"command\":\"[^\"]*\",\"active\":true")
                            .containsMatchIn(switched),
                        "切换后会话 0 应变成当前：$switched",
                    )
                } finally {
                    runCatching { ws.close() }
                }
            } catch (_: ClosedReceiveChannelException) {
                // 收尾时的正常断开
            } finally {
                http.close()
            }
        }
    }
}
