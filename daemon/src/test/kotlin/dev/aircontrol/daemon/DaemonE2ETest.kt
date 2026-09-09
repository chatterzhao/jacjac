package dev.aircontrol.daemon

import dev.aircontrol.client.protocol.Output
import dev.aircontrol.client.protocol.Pong
import dev.aircontrol.client.session.AirSession
import dev.aircontrol.client.session.AirSessionException
import dev.aircontrol.client.session.SessionState
import dev.aircontrol.daemon.protocol.Hello
import dev.aircontrol.daemon.protocol.Output as DaemonOutput
import dev.aircontrol.daemon.protocol.Prompt
import dev.aircontrol.daemon.protocol.decodeMessageOrNull
import dev.aircontrol.daemon.protocol.encodeMessage
import dev.aircontrol.daemon.screenshot.ScreenCapture
import dev.aircontrol.daemon.terminal.TmuxSession
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.server.engine.ApplicationEngine
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 真实链路 E2E：真 DaemonServer（真 tmux + 真 Robot 截图）+ 真 AirSession。
 *
 * 覆盖 Phase 0 验收口径「一条命令回显 + 一张截图」在本机单进程链路成立；
 * 手机端 Kuikly UI 与跨机链路不在此测试范围（见 roadmap.md Phase 0）。
 *
 * 注意：截图用例依赖 macOS 屏幕录制权限；无权限时 Robot 会失败并回落 E_SCREENSHOT。
 */
class DaemonE2ETest {

    private companion object {
        const val PIN = "424242"
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val SCREENSHOT_TIMEOUT_MS = 30_000L
    }

    private var engine: ApplicationEngine? = null
    private var tmuxSessionName: String = ""
    private val sessionCounter = AtomicInteger()

    @BeforeTest
    fun warmUp() {
        // macOS：AWT Toolkit 必须先在普通线程初始化，否则 Netty 协程线程首触会死锁
        ScreenCapture.warmUp()
    }

    @AfterTest
    fun tearDown() {
        engine?.stop(100, 500)
        engine = null
        if (tmuxSessionName.isNotEmpty()) {
            runCatching {
                ProcessBuilder("tmux", "kill-session", "-t", tmuxSessionName).start().waitFor()
            }
        }
    }

    /** 每个用例独立 tmux 会话，避免污染开发者本机已有的 aircontrol 会话。 */
    private fun startDaemon(pin: String): Int {
        tmuxSessionName = "aircontrol-e2e-${ProcessHandle.current().pid()}-${sessionCounter.incrementAndGet()}"
        val e = DaemonServer(port = 0, pin = pin, tmux = TmuxSession(tmuxSessionName)).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    /** SharedFlow 无 replay：先起收集协程保底，避免 tryEmit 无订阅者丢帧。 */
    private fun CoroutineScope.collectMessages(session: AirSession): Job =
        launch { session.messages.collect {} }

    @Test
    fun `correct pin reaches Ready and prompt echoes through real tmux`() = runTest {
        val port = startDaemon(PIN)
        val session = AirSession("127.0.0.1", port, PIN)
        val collector = collectMessages(session)
        withRealTimeout {
            session.connect()
            assertEquals(SessionState.Ready, session.state.value)

            val token = "ac-e2e-${System.nanoTime()}"
            session.sendPrompt("echo $token")
            val output = withTimeout(CONNECT_TIMEOUT_MS) {
                session.messages.first { it is Output && it.data.contains(token) } as Output
            }
            assertTrue(output.data.contains(token), "pane did not echo $token: ${output.data}")
            session.close()
        }
        collector.cancelAndJoin()
    }

    @Test
    fun `screenshot_req returns a real PNG base64`() = runTest {
        val port = startDaemon(PIN)
        val session = AirSession("127.0.0.1", port, PIN)
        val collector = collectMessages(session)
        withRealTimeout {
            session.connect()
            val b64 = withTimeout(SCREENSHOT_TIMEOUT_MS) { session.requestScreenshot() }
            assertNotNull(b64, "screenshot returned null — daemon replied E_SCREENSHOT?")
            val bytes = Base64.getDecoder().decode(b64)
            assertContentEquals(
                byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
                bytes.copyOfRange(0, 4),
                "not a PNG payload",
            )
            assertTrue(bytes.size > 1_000, "suspiciously small PNG: ${bytes.size} bytes")
            session.close()
        }
        collector.cancelAndJoin()
    }

    @Test
    fun `ping yields matching pong`() = runTest {
        val port = startDaemon(PIN)
        val session = AirSession("127.0.0.1", port, PIN)
        val collector = collectMessages(session)
        withRealTimeout {
            session.connect()
            session.ping()
            val pong = withTimeout(CONNECT_TIMEOUT_MS) {
                session.messages.first { it is Pong } as Pong
            }
            assertTrue(pong.ts > 0)
            session.close()
        }
        collector.cancelAndJoin()
    }

    @Test
    fun `wrong pin falls to Closed and throws`() = runTest {
        val port = startDaemon(PIN)
        val session = AirSession("127.0.0.1", port, "000000")
        withRealTimeout {
            val ex = assertFailsWith<AirSessionException> { session.connect() }
            assertTrue(ex.message.orEmpty().contains("auth failed"), "unexpected: ${ex.message}")
        }
        assertTrue(session.state.value is SessionState.Closed)
    }

    /**
     * protocol.md 第 1 节：坏帧/未知 type 必须降级跳过，不得中断整条事件流。
     * 用裸 WS 客户端发脏帧，再发合法 Prompt，验证仍能收到回显。
     */
    @Test
    fun `malformed frame does not kill the event stream`() = runTest {
        val port = startDaemon(PIN)
        withRealTimeout {
            val client = HttpClient { install(WebSockets) }
            try {
                val ws = client.webSocketSession(host = "127.0.0.1", port = port, path = "/ws")
                try {
                    ws.send(Frame.Text(encodeMessage(Hello(PIN, "raw-e2e"))))
                    ws.send(Frame.Text("not-json"))
                    ws.send(Frame.Text("""{"type":"future_frame","payload":"x"}"""))

                    val token = "ac-e2e-raw-${System.nanoTime()}"
                    ws.send(Frame.Text(encodeMessage(Prompt("echo $token"))))

                    val echoed = withTimeout(CONNECT_TIMEOUT_MS) {
                        for (frame in ws.incoming) {
                            val text = (frame as? Frame.Text)?.readText() ?: continue
                            val msg = decodeMessageOrNull(text)
                            if (msg is DaemonOutput && msg.data.contains(token)) {
                                return@withTimeout msg.data
                            }
                        }
                        null
                    }
                    assertNotNull(echoed, "event stream died after malformed frame")
                } finally {
                    runCatching { ws.close() }
                }
            } finally {
                client.close()
            }
        }
    }

    /** runTest 的虚拟时钟会吞掉 ktor CIO 的真实 I/O；网络交互包一层真实时间窗口。 */
    private suspend fun <T> withRealTimeout(block: suspend () -> T): T =
        withContext(Dispatchers.Default) { block() }
}
