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
 * 换脑：**终止当前 CLI，在同一个会话里换上另一个**（overview.md 的核心差异化）。
 *
 * 测试用 `sleep` 当替身大脑，不依赖本机装了哪个 AI CLI——换的是「pane 里的前台进程」，
 * 与它具体是什么无关。
 */
class BrainSwitchTest {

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
        sessionName = "aircontrol-brain-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val e = DaemonServer(port = 0, pin = PIN, tmux = TmuxSession(sessionName)).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    /** 探测本机有哪些 AI CLI——以快照帧下发，换脑的前提是先看见有哪些。 */
    @Test
    fun `advertises the brains installed on this machine`() = runTest(timeout = 60.seconds) {
        val port = startDaemon()
        withContext(Dispatchers.Default) {
            val http = HttpClient { install(WebSockets) }
            try {
                val ws = http.webSocketSession("ws://127.0.0.1:$port/ws")
                try {
                    ws.send(Frame.Text("""{"type":"hello","pin":"$PIN","clientName":"brain-test"}"""))
                    val frame = withTimeout(TIMEOUT_MS) {
                        while (true) {
                            val f = ws.incoming.receive()
                            if (f is Frame.Text) {
                                val t = f.readText()
                                if (t.contains("\"type\":\"brains\"")) return@withTimeout t
                            }
                        }
                        @Suppress("UNREACHABLE_CODE") ""
                    }
                    assertTrue(frame.contains("\"available\""), "应带上可用大脑清单：$frame")
                    assertTrue(frame.contains("\"current\""), "应带上当前在跑什么：$frame")
                    println("[brain-switch] $frame")
                } finally {
                    runCatching { ws.close() }
                }
            } finally {
                http.close()
            }
        }
    }

    /**
     * 换脑的核心：发指令后，**pane 里的前台进程被换掉**。
     *
     * 用 `sleep 30` 当新大脑：换完后 `brain_state` 应报 running=true 且命令是 sleep。
     */
    @Test
    fun `switching replaces the foreground process in the same session`() = runTest(timeout = 120.seconds) {
        val port = startDaemon()
        withContext(Dispatchers.Default) {
            val http = HttpClient { install(WebSockets) }
            try {
                val ws = http.webSocketSession("ws://127.0.0.1:$port/ws")
                try {
                    ws.send(Frame.Text("""{"type":"hello","pin":"$PIN","clientName":"brain-test"}"""))
                    // 等握手完成（会话已建，pane 里是 shell，brain_state 报 running=false）
                    val started = awaitBrainState(ws) { it.contains("\"running\":false") }
                    assertTrue(started, "初始应是「没有大脑」")

                    // 换脑到 sleep——等价于「终止当前 CLI 并启动另一个」
                    ws.send(Frame.Text("""{"type":"switch_brain","command":"sleep 30"}"""))

                    // 观测循环每 2s 采样一次，等它报出新的前台进程
                    val switched = awaitBrainState(ws, timeoutMs = 30_000) {
                        it.contains("\"running\":true") && it.contains("\"command\":\"sleep\"")
                    }
                    assertTrue(switched, "换脑后面板里应跑着 sleep")
                } finally {
                    runCatching { ws.close() }
                }
            } finally {
                http.close()
            }
        }
    }

    private suspend fun awaitBrainState(
        ws: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession,
        timeoutMs: Long = TIMEOUT_MS,
        predicate: (String) -> Boolean,
    ): Boolean = withTimeout(timeoutMs) {
        while (true) {
            val f = ws.incoming.receive()
            if (f is Frame.Text) {
                val t = f.readText()
                if (t.contains("\"type\":\"brain_state\"") && predicate(t)) return@withTimeout true
            }
        }
        @Suppress("UNREACHABLE_CODE") false
    }
}
