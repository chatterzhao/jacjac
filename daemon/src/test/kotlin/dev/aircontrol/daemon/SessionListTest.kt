package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.SessionRegistry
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 会话清单（快照帧）。
 *
 * ## 「会话」是 tmux 会话，不是窗口
 *
 * 这一条是对**旧模型的证伪**：早先 daemon 只列 `--session` 给的那一个里的**窗口**，
 * 于是用户自己 `tmux new -s work-1` 建的会话在 App 里**根本不存在**
 * （实测踩到：机器上有 4 个 tmux 会话，App 只看得到 1 个）。
 * 现在 App 的「会话」= tmux 会话，窗口降级为会话内部的东西。
 *
 * ## ⚠️ 为什么用 runBlocking 而不是 runTest
 *
 * 这些用例驱动的是**真实的 daemon + 真实 socket**。`runTest` 的虚拟时钟
 * 与真实 I/O 混在一起会制造假故障——实测：daemon 里 `watchLoop` 的
 * `delay(2000)` 永远不推进，用例干等到超时，看起来像产品坏了，其实是测试环境。
 * **集成测试就该用真实时间。**
 */
class SessionListTest {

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

    /**
     * 每个用例一份**独立**档案。
     *
     * 绝不能落到 `~/.aircontrol/sessions.tsv`——那是**用户真实的档案**。
     * 实测踩过：测试跑一轮就往里塞二十几个 `aircontrol-approval-32316-…`
     * 这样的垃圾会话，用户打开抽屉会看到满屏这玩意。
     */
    private fun freshRegistry(): SessionRegistry =
        SessionRegistry(File.createTempFile("aircontrol-test-sessions", ".tsv").apply { deleteOnExit() })

    private fun startDaemon(): Int {
        sessionName = "aircontrol-sessions-${ProcessHandle.current().pid()}-${System.nanoTime()}"
        val e = DaemonServer(gate = testGate.gate, 
            port = 0,
            pin = PinCode(fixed = PIN),
            tmux = TmuxSession(sessionName),
            registry = freshRegistry(),
        ).start(wait = false)
        engine = e
        return runBlocking { e.resolvedConnectors().first().port }
    }

    private fun tmux(vararg args: String) {
        runCatching { ProcessBuilder(TestTmux.args(*args)).redirectErrorStream(true).start().waitFor() }
    }

    /** 裸 WS Client客户端：只关心文本帧里的 JSON。 */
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

    /**
     * 能列出**本机所有** tmux 会话——包括不是本 daemon 建的那些。
     *
     * 用户自己 `tmux new -s work-1` 起的会话必须看得见，否则「切会话」无从谈起。
     */
    @Test
    fun `lists tmux sessions including ones it did not create`() = runBlocking {
        TestTools.assumeRealTmux("这条验的是真 tmux 的会话枚举")
        withTimeout(60_000) {
            val port = startDaemon()
            val other = "$sessionName-other"
            tmux("new-session", "-d", "-s", other) // 模拟"用户自己起的会话"
            try {
                withContext(Dispatchers.Default) {
                    val http = HttpClient { install(WebSockets) }
                    try {
                        val ws = http.webSocketSession("ws://127.0.0.1:$port/ws")
                        try {
                            val client = RawClient(ws)
                            client.send("""{"type":"hello","pin":"$PIN","clientName":"session-test","protocol":1,"deviceId":"test-device-session"}""")

                            val listed = client.awaitJson(other)
                            assertTrue(
                                listed.contains(sessionName),
                                "daemon 自己那个会话也该在：$listed",
                            )

                            // 按**名字**切（旧协议只有 index，新协议认名字）
                            client.send("""{"type":"switch_session","name":"$other"}""")
                            val switched = client.awaitJson("\"name\":\"$other\"", timeoutMs = 15_000)
                            assertTrue(
                                Regex("\"name\":\"$other\"[^}]*\"active\":true").containsMatchIn(switched),
                                "切换后 $other 应变成当前：$switched",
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
            } finally {
                tmux("kill-session", "-t", other)
            }
        }
    }

    // 「已消失的会话仍列出来、并标成可重开」这条**不在这里测**。
    //
    // 它原先是这里的一个集成用例，靠「杀掉 tmux 会话后等同一连接再推一帧」来验。
    // 实测发现那条路会被测试框架的长连接生命周期搅进来（杀掉会话之后，
    // Server服务端再往这条连接发帧会撞上 Ktor 取消 WS handler 的 job），
    // 测得又慢又不稳，而且**看不出到底是合并逻辑坏了还是环境问题**。
    //
    // 合并逻辑已经抽成纯函数 mergeSessionList，由 SessionRegistryTest 直接喂数据验证。
    // 逻辑就该用逻辑测；这里只保留「能不能列出本机所有会话」这条真正的端到端。
}
