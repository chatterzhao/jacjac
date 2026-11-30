package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.TmuxSession
import dev.aircontrol.daemon.terminal.SessionRegistry
import java.io.File
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.server.engine.ApplicationEngine
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * `/term` 端点的验收：**终端字节流真的能从网络那头送出去**。
 *
 * 这是 docs/terminal-pipe-design.md 里「daemon 只搬运字节」那半边的自动化证明；
 * 渲染那半由 tools/term-client-check.mjs 人工核对（它同时是手机侧Client客户端的原型）。
 */
class TerminalStreamTest {

    private val testGate = TestGate()

    private companion object {
        /**
         * 宽限期必须**够长**。原来写的是 100/500 —— 太短了：
         * 还在 `delay` 里的推送协程会在 Netty 执行器**已经终止之后**才 resume，
         * 于是抛 `RejectedExecutionException`。那是未捕获异常，会算到
         * **下一条毫不相干的用例**头上（实测：受害者每次都不一样，全看执行顺序）
         * —— 这比它自己失败更难查。
         */
        const val STOP_GRACE_MS = 1_000L
        const val STOP_TIMEOUT_MS = 5_000L

        const val PIN = "424242"
        const val TIMEOUT_MS = 20_000L
    }

    private var engine: ApplicationEngine? = null
    private var sessionName: String = ""

    @AfterTest
    fun tearDown() {
        testGate.stop()
        engine?.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS)
        engine = null
        if (sessionName.isNotEmpty()) {
            runCatching { TestTmux.run("kill-session", "-t", sessionName) }
        }
    }

    private fun startDaemon(): Int {
        sessionName = "aircontrol-term-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val e = DaemonServer(gate = testGate.gate, port = 0, pin = PinCode(fixed = PIN), tmux = TmuxSession(sessionName), registry = freshRegistry()).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    /** 裸 WS Client客户端：只关心二进制帧里的字节。 */
    private class TermClient(private val ws: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession) {
        private val collected = ByteArrayOutputStream()

        suspend fun keys(text: String) = ws.send(Frame.Binary(true, text.toByteArray()))

        suspend fun resize(cols: Int, rows: Int) =
            ws.send(Frame.Text("""{"type":"resize","cols":$cols,"rows":$rows}"""))

        /** 抽干收到的二进制帧直到出现某段文本或超时。 */
        suspend fun awaitText(needle: String, timeoutMs: Long = TIMEOUT_MS): Boolean =
            withTimeout(timeoutMs) {
                while (true) {
                    when (val frame = ws.incoming.receive()) {
                        is Frame.Binary -> {
                            collected.write(frame.data)
                            if (text().contains(needle)) return@withTimeout true
                        }
                        is Frame.Text -> Unit
                        is Frame.Close -> return@withTimeout false
                        else -> Unit
                    }
                }
                @Suppress("UNREACHABLE_CODE") false
            }

        fun text(): String = collected.toString(Charsets.ISO_8859_1.name())
    }

    /** 建连并跑一段交互。 */
    private suspend fun withTerm(
        port: Int,
        pin: String = PIN,
        cols: Int = 80,
        rows: Int = 24,
        block: suspend (TermClient) -> Unit,
    ) {
        val http = HttpClient { install(WebSockets) }
        try {
            val ws = http.webSocketSession("ws://127.0.0.1:$port/term?pin=$pin&cols=$cols&rows=$rows")
            try {
                block(TermClient(ws))
            } finally {
                runCatching { ws.close() }
            }
        } finally {
            http.close()
        }
    }

    /** pin 不对必须直接拒绝——终端通道不能裸奔。 */

    /** 独立档案——绝不能写进用户真实的 `~/.aircontrol/sessions.tsv`（实测踩过）。 */
    private fun freshRegistry(): SessionRegistry =
        SessionRegistry(File.createTempFile("aircontrol-test-sessions", ".tsv").apply { deleteOnExit() })

    @Test
    fun `wrong pin is rejected`() = e2eTest(60.seconds) {
        val port = startDaemon()
        withRealTimeout {
            withTerm(port, pin = "000000") { client ->
                // 连接应被Server服务端关掉，读不到任何字节
                val got = runCatching { client.awaitText("", timeoutMs = 3_000) }.getOrDefault(false)
                assertTrue(!got || client.text().isEmpty(), "错 pin 不应收到任何终端字节")
            }
        }
    }

    /**
     * 核心：字节流可达，且**尺寸由Client客户端决定**。
     *
     * tmux 状态栏占一行，所以 pane 行数 = Client客户端行数 - 1；
     * 列数不受影响，直接反映Client客户端设置——用它做断言最干净。
     */
    @Test
    fun `streams raw bytes and follows the client's terminal size`() = e2eTest(90.seconds) {
        TestTools.assumeRealTmux("这条验的是真 tmux attach 的 pane 尺寸")
        TestTools.assume("stty", "尺寸是用 stty 读回来的 —— Windows 上没有它")
        val port = startDaemon()
        withRealTimeout {
            withTerm(port, cols = 80, rows = 24) { client ->
                client.keys("stty size\r")
                assertTrue(
                    client.awaitText("80"),
                    "attach 后应拿到 pane 尺寸（含列数 80）；实际：\n${client.text().takeLast(600)}",
                )

                // 手机把网格改成 46x22
                client.resize(46, 22)
                Thread.sleep(800)
                client.keys("stty size\r")

                assertTrue(
                    client.awaitText("46", timeoutMs = 15_000),
                    "resize 后应看到列数 46；实际：\n${client.text().takeLast(600)}",
                )
            }
        }
    }

    /** 备用屏：在真终端里起 vim，字节流里应出现 `ESC[?1049h`。 */
    @Test
    fun `a TUI program's alternate screen reaches the client`() = e2eTest(90.seconds) {
        TestTools.assumeRealTmux("这条走的是真 tmux attach 那条流")
        TestTools.assumePosixShell("vim 的备用屏要在 POSIX Shell 里验")
        TestTools.assume("vim", "要在真终端里起 vim 才能验备用屏 —— 机器上没装 vim 就没得验")
        val port = startDaemon()
        withRealTimeout {
            withTerm(port) { client ->
                client.keys("vim\r")
                assertTrue(
                    client.awaitText("[?1049h", timeoutMs = 20_000),
                    "vim 应进入备用屏并把序列发到Client客户端；实际：\n${client.text().takeLast(600)}",
                )
            }
        }
    }

    private suspend fun <T> withRealTimeout(block: suspend () -> T): T =
        withContext(Dispatchers.Default) { block() }
}

/**
 * 真机/真 socket 的 E2E 用这个：**真实时间 + 有超时**。
 *
 * ⚠️ **不要用 `runTest`**（两个理由，都是实测踩过的）：
 * ① 虚拟时钟会让 `withTimeout` 立刻到期 —— 这些用例本来就要真实调度器与真实时间 ✗；
 * ② `runTest` 会把「测试之外冒出来的未捕获异常」**算到下一条用例头上** ✗ ——
 *    长命协程（Ktor 的 WS 处理器、tmux 子进程）在用例之外抛异常时，
 *    被点名的那条**完全无辜**（单独跑必过）✗。
 */
private fun e2eTest(
    timeout: kotlin.time.Duration = kotlin.time.Duration.parse("60s"),
    body: suspend kotlinx.coroutines.CoroutineScope.() -> Unit,
): Unit = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(timeout) { body() } }
