package dev.aircontrol.daemon

import dev.aircontrol.client.protocol.BrainState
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
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.daemon.terminal.TmuxSession
import java.io.File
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
import kotlin.time.Duration.Companion.seconds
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
        // ⚠️ 宽限期要给够。
        //
        // 原来是 `stop(100, 500)` —— 100ms 宽限 + 500ms 超时，**太短**：
        // 那个 daemon 的推送循环/监听循环还在跑就被硬停，
        // 它们的异常会**泄漏到下一个测试**，让下一个测试以
        // `UncaughtExceptionsBeforeTest` 失败 ✗
        // （实测：跑全量时随机挂一条，单独跑就过 —— 典型的测试隔离问题。）
        //
        // 现在给 2 秒宽限 / 5 秒超时，并等它真的停稳。
        engine?.stop(2_000, 5_000)
        engine = null
        // 让上一个 daemon 的收尾协程跑完，再进下一个测试
        Thread.sleep(200)
        if (tmuxSessionName.isNotEmpty()) {
            runCatching {
                ProcessBuilder("tmux", "kill-session", "-t", tmuxSessionName).start().waitFor()
            }
        }
    }

    /** 每个用例独立 tmux 会话，避免污染开发者本机已有的 aircontrol 会话。 */
    private fun startDaemon(pin: String): Int {
        tmuxSessionName = "aircontrol-e2e-${ProcessHandle.current().pid()}-${sessionCounter.incrementAndGet()}"
        val e = DaemonServer(port = 0, pin = PinCode(fixed = pin), tmux = TmuxSession(tmuxSessionName), registry = freshRegistry()).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    /**
     * 起会话 + 保底订阅协程，跑完（无论成败）都回收订阅，
     * 否则断言失败会被 runTest 的 UncompletedCoroutinesError 盖掉。
     */
    private suspend fun CoroutineScope.withSession(
        port: Int,
        pin: String = PIN,
        block: suspend (AirSession) -> Unit,
    ) {
        val session = AirSession("127.0.0.1", port, pin)
        val collector = launch { session.messages.collect {} }
        try {
            withRealTimeout { block(session) }
        } catch (e: Exception) {
            // Ktor 在连接被硬切断（daemon 进程被 kill）时的内部清理噪声，
            // 与被测语义无关；重连断言本身已在 block 内完成。
            // （CompletionHandlerException 是 kotlinx.coroutines 内部 API，只能按名字判）
            if (e::class.simpleName != "CompletionHandlerException") throw e
        } finally {
            collector.cancelAndJoin()
        }
    }


    /**
     * 每个用例一份**独立**档案。
     *
     * 绝不能让它落到 `~/.aircontrol/sessions.tsv`——那是**用户真实的档案**。
     * 实测踩过：测试跑一轮就往里塞二十几个 `aircontrol-approval-32316-...`
     * 这样的垃圾会话，用户打开抽屉会看到满屏这玩意。
     */
    private fun freshRegistry(): SessionRegistry =
        SessionRegistry(File.createTempFile("aircontrol-test-sessions", ".tsv").apply { deleteOnExit() })

    @Test
    fun `correct pin reaches Ready and prompt echoes through real tmux`() = runTest {
        val port = startDaemon(PIN)
        withSession(port) { session ->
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
    }

    /**
     * 截图必须在有界时间内给出结果——要么真 PNG，要么按约定降级 E_SCREENSHOT，
     * 绝不能挂住接收循环。
     *
     * Gradle 的测试 JVM 在 macOS 上拿不到 WindowServer，AWT Robot 会**永久阻塞**
     * （实测：daemon 的截图日志根本不打印）。所以正向路径由 PocSmoke 和模拟器实测覆盖
     * （见 docs/app-client.md 第 4 节），这里守的是「不挂死 + 降级正确」这条契约。
     */
    @Test
    fun `screenshot_req answers within bound or degrades to E_SCREENSHOT`() = runTest(timeout = 90.seconds) {
        val port = startDaemon(PIN)
        withSession(port) { session ->
            session.connect()
            val b64 = withTimeout(SCREENSHOT_TIMEOUT_MS) { session.requestScreenshot() }
            if (b64 == null) {
                println("[test] screenshot degraded to E_SCREENSHOT — expected when Robot has no WindowServer")
            } else {
                val bytes = Base64.getDecoder().decode(b64)
                assertContentEquals(
                    byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
                    bytes.copyOfRange(0, 4),
                    "not a PNG payload",
                )
                assertTrue(bytes.size > 1_000, "suspiciously small PNG: ${bytes.size} bytes")
            }
            session.close()
        }
    }

    @Test
    fun `ping yields matching pong`() = runTest {
        val port = startDaemon(PIN)
        withSession(port) { session ->
            session.connect()
            session.ping()
            val pong = withTimeout(CONNECT_TIMEOUT_MS) {
                session.messages.first { it is Pong } as Pong
            }
            assertTrue(pong.ts > 0)
            session.close()
        }
    }

    @Test
    fun `wrong pin falls to Closed and throws`() = runTest {
        val port = startDaemon(PIN)
        withSession(port, pin = "000000") { session ->
            val ex = assertFailsWith<AirSessionException> { session.connect() }
            assertTrue(ex.message.orEmpty().contains("auth failed"), "unexpected: ${ex.message}")
            assertTrue(session.state.value is SessionState.Closed)
        }
    }

    /**
     * protocol.md 第 4 节：断线后自动重连，且**不重发用户 Prompt**（挂接现有会话流）。
     *
     * 这里用**独立进程**跑 daemon 再真的 kill 掉——同 JVM 里 `engine.stop()` 会让
     * Ktor 服务端协程的 teardown 异常冒到测试作用域，掩盖真正的断言。
     */
    @Test
    fun `reconnects automatically after the daemon process is killed`() = runTest(timeout = 120.seconds) {
        val port = freePort()
        val sessionName = "aircontrol-reconnect-${ProcessHandle.current().pid()}"
        var proc = startDaemonProcess(port, sessionName)
        try {
            withSession(port) { session ->
                session.connect()
                val token1 = "ac-reconnect-1-${System.nanoTime()}"
                session.sendPrompt("echo $token1")
                withTimeout(CONNECT_TIMEOUT_MS) {
                    session.messages.first { it is Output && it.data.contains(token1) }
                }

                // 真断线：杀掉 daemon 进程
                proc.destroy()
                proc.waitFor()
                val reconnecting = withTimeout(CONNECT_TIMEOUT_MS) {
                    session.state.first { it is SessionState.Reconnecting }
                }
                assertTrue(reconnecting is SessionState.Reconnecting, "expected Reconnecting, was $reconnecting")

                // 同端口重新拉起
                proc = startDaemonProcess(port, sessionName)
                withTimeout(CONNECT_TIMEOUT_MS) { session.state.first { it is SessionState.Ready } }

                // 重连后链路仍可用
                val token2 = "ac-reconnect-2-${System.nanoTime()}"
                session.sendPrompt("echo $token2")
                val out = withTimeout(CONNECT_TIMEOUT_MS) {
                    session.messages.first { it is Output && it.data.contains(token2) } as Output
                }
                assertTrue(out.data.contains(token2), "post-reconnect echo missing: ${out.data}")
                session.close()
            }
        } finally {
            proc.destroy()
            runCatching { ProcessBuilder("tmux", "kill-session", "-t", sessionName).start().waitFor() }
        }
    }

    /** 拿一个空闲端口（绑 0 后立刻释放）。 */
    private fun freePort(): Int = java.net.ServerSocket(0).use { it.localPort }

    /** 以独立进程启动 daemon 发行版，并等它开始监听。 */
    private fun startDaemonProcess(port: Int, sessionName: String): Process {
        val bin = java.io.File("build/install/daemon/bin/daemon")
        check(bin.canExecute()) { "daemon dist missing: ${bin.absolutePath}（先跑 :daemon:installDist）" }
        // 子进程用的是**它自己的** HOME → 会写进用户真实的 ~/.aircontrol/sessions.tsv。
        // 给它一个临时 HOME，测试就不再污染用户档案（实测踩过：档案里塞满测试垃圾）。
        val fakeHome = java.nio.file.Files.createTempDirectory("aircontrol-test-home").toFile()
            .apply { deleteOnExit() }
        val proc = ProcessBuilder(
            bin.absolutePath, "--ws-port", "$port", "--pin", PIN, "--session", sessionName,
        ).redirectErrorStream(true)
            .redirectOutput(java.io.File("/tmp/aircontrol-reconnect-daemon.log"))
            // ⚠️ 光设 HOME **不够**：macOS 上 Java 的 `user.home` 取自系统账户信息，
            // 不读 HOME 环境变量（实测：设了 HOME 照样写进真实档案）。
            // 用 JAVA_OPTS 直接压 `-Duser.home` 才管用——生成的启动脚本认这个变量。
            .apply {
                environment()["HOME"] = fakeHome.absolutePath
                environment()["JAVA_OPTS"] = "-Duser.home=${fakeHome.absolutePath}"
            }
            .start()
        val deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            runCatching { java.net.Socket("127.0.0.1", port).close(); return proc }
            Thread.sleep(100)
        }
        proc.destroy()
        error("daemon did not start listening on $port")
    }

    /**
     * ADR-6 的进程观测：pane 里跑起非 shell 进程 → 大脑算「在跑」；
     * 它退出后 → 算「跑完/退出」。这是「完成」通知的信号源。
     *
     * 用 `sleep 5` 当替身大脑：它自己会退出，不用按键中断。
     */
    @Test
    fun `brain_state reports a non-shell process starting and exiting`() = runTest(timeout = 120.seconds) {
        val port = startDaemon(PIN)
        withSession(port) { session ->
            session.connect()
            val token = "ac-brain-${System.nanoTime()}"
            session.sendPrompt("echo $token && sleep 5")

            val started = withTimeout(CONNECT_TIMEOUT_MS) {
                session.messages.first { it is BrainState && it.running } as BrainState
            }
            assertTrue(
                started.command == "sleep" || started.command == "sh" || started.command == "zsh",
                "unexpected brain command: ${started.command}",
            )

            // 等它退出——重估周期 2s，给足窗口
            val exited = withTimeout(30_000) {
                session.messages.first { it is BrainState && !it.running } as BrainState
            }
            assertTrue(exited.atMs >= started.atMs, "退出事件应晚于启动事件")
            session.close()
        }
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
                    ws.send(Frame.Text(encodeMessage(Hello(PIN, "raw-e2e", protocol = 1))))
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
