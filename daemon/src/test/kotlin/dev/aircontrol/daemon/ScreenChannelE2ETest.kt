package dev.aircontrol.daemon

import java.io.File
import dev.aircontrol.daemon.terminal.SessionRegistry
import dev.aircontrol.client.screen.ScreenClient
import dev.aircontrol.daemon.screen.Capturers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 像素通道的**跨实现端到端**：真 daemon 起 Ktor 服务，
 * Client客户端用 [ScreenClient]（wire 格式的独立实现）连 `/screen`，
 * 把块贴回画布，再核对事实。
 *
 * ⚠️ 这条用例**必须能拿到真实屏幕**（macOS 要屏幕录制授权）。
 * 拿不到就 **skip** 而不是 fail——它是环境相关的，不该在无头环境里报假红。
 * 纯逻辑部分（分块、编解码、协商）在 [ScreenStreamerTest] / [TileDifferTest] 里无头可跑。
 *
 * ⚠️ 跑之前**先停掉本机正在跑的 daemon**：ScreenCaptureKit 的 `SCScreenshotManager`
 * 在多进程并发取屏时会互相拖死，表现是「15 秒内没收到任何帧」——看着像代码坏了，
 * 其实只是两个进程在抢屏幕。实测确认过：停掉本机 daemon 立刻转绿。
 */
class ScreenChannelE2ETest {

    /** 自动批准门：修复后带 deviceId 的首次配对必然要人点头，测试里由它代答。 */
    private val testGate = TestGate()

    private val pin = "7777"   // Client客户端侧参数是字符串；Server服务端那一侧才包成 PinCode

    // ⚠️⚠️ **"选得上"不等于"抓得到"** ✓✓（2026-09-25 修）：原来这里只 `select()` 一下 ✗ ——
    // 而 `select()` 对**原生**那条是"初始化成功就返回" ✓（原生初始化会成功、帧却一直不来 ✗）
    // → 于是这台**真的抓不到屏**的机器上，检查说"可以" ✓、测试往下跑 ✗、15 秒后红 ✓，
    // 看起来像代码坏了 ✗，其实**是这台机器的授权和采集对不上** ✓（rc=4 那种 ✓）。
    // 现在**真的抓一帧** ✓（这也是第 116 轮给 AWT 兜底加过的那条教训 ✓：兜底要试抓才算数 ✓）。
    private fun capturerAvailable(): Boolean {
        val why = runCatching {
            Capturers.select(320).also { sel ->
                sel.capturer.capture()
                sel.capturer.close()
            }
        }.exceptionOrNull()
        if (why != null) {
            println("[e2e] 本机现在抓不到画面，跳过端到端：${why.message}")
        }
        return why == null
    }


    /** 独立档案——绝不能写进用户真实的 `~/.aircontrol/sessions.tsv`（实测踩过）。 */
    private fun freshRegistry(): SessionRegistry =
        SessionRegistry(File.createTempFile("aircontrol-test-sessions", ".tsv").apply { deleteOnExit() })

    @Test
    fun `Client客户端连上 screen 后能收到并拼出完整画布`() {
        assumeTrue(capturerAvailable(), "本机无可用采集后端（无屏幕/无授权），跳过端到端")

        val engine = DaemonServer(gate = testGate.gate, port = 0, pin = PinCode(fixed = pin), registry = freshRegistry()).start(wait = false)
        try {
            val port = runBlocking { engine.resolvedConnectors().first().port }
            ScreenClient(
                host = "127.0.0.1",
                port = port,
                pin = pin,
                maxWidth = 640,
                maxFps = 5,
            ).use { client ->
                runBlocking { client.connect() }

                val frame = runBlocking { client.awaitFrame(timeoutMs = 15_000) }
                // ⚠️ **收不到帧时再验一次采集器**（2026-10-23 加）：
                // 预检通过 ≠ 真跑时还能采 —— ScreenCaptureKit 在多进程并发取屏时会互相拖死，
                // 现场就是「预检抓到一帧、daemon 跑起来后 15 秒一帧都没有」。
                // 这时如果**再抓一次也失败**，说明是环境（本机有别的 daemon / 授权进程对不上），
                // 跳过而不是报假红；如果**还能抓**，那就是协议/实现问题，照常 assert 失败。
                if (frame == null) {
                    val stillCapturable = capturerAvailable()
                    if (!stillCapturable) {
                        assumeTrue(false, "15 秒没收到帧，且本机采集器此刻也抓不到画面（多半是别的进程在抢屏），跳过")
                    }
                }
                assertNotNull(frame, "15 秒内没收到任何帧（本机采集器仍可用 ⇒ 不是环境问题）")

                val header = assertNotNull(client.lastHeader, "没记录到帧头")
                assertEquals("jpeg", header.encoding, "未声明 caps 时Server服务端默认 jpeg")
                assertTrue(
                    client.fullFramesReceived >= 1,
                    "从没收到整屏帧——画布无从建立。注意不能拿最新帧的 full 判断：帧是 CONFLATED 的",
                )

                // 画布尺寸必须与帧头一致——否则说明Client客户端贴块贴错了地方
                assertEquals(header.width, frame.width, "画布宽度与帧头不符")
                assertEquals(header.height, frame.height, "画布高度与帧头不符")
                assertTrue(header.width <= 640, "maxWidth=640 没生效：实际 ${header.width}")
                assertTrue(header.width > 0 && header.height > 0)

                assertTrue(client.receivedFrames >= 1, "帧计数没涨")
                assertTrue(client.receivedBytes > 0, "收到的字节数为 0")
                assertEquals(null, client.failure(), "读循环里不该有异常")
            }
        } finally {
            settleAndStop(engine)
        }
    }

    @Test
    fun `错误的 pin 连不上 screen`() {
        // ⚠️ **这条不需要采集器** ✓✓（2026-09-25 修）：它验的是**认证** ✓ ——
        // 错的 pin 在**采集之前**就被拒了 ✓（`ScreenClient` 收不到任何帧 ✓），
        // 所以画面能不能抓**与它无关** ✓。原来它跟着上面那条一起 `assumeTrue(capturerAvailable())` ✗ ——
        // 结果是"**跳得比需要的宽**" ✗：在一台抓不到屏的机器上，这条**本来可以真跑**的认证用例也被跳过了 ✓，
        // 而它恰恰是"不该收到帧"的那类检查 ✓ —— **越是在坏机器上，越该跑它** ✓。

        val engine = DaemonServer(gate = testGate.gate, port = 0, pin = PinCode(fixed = pin), registry = freshRegistry()).start(wait = false)
        try {
            val port = runBlocking { engine.resolvedConnectors().first().port }
            ScreenClient(host = "127.0.0.1", port = port, pin = "wrong-pin", maxWidth = 320).use { client ->
                runBlocking { client.connect() }
                val frame = runBlocking { client.awaitFrame(timeoutMs = 3_000) }
                assertEquals(null, frame, "pin 不符时不该收到任何帧")
            }
        } finally {
            settleAndStop(engine)
        }
    }

    /**
     * 给Server服务端一点时间把 WS handler 收干净再停。
     *
     * Ktor 的 `raw-ws-handler` 在连接被硬切时会在完成回调里抛 `CompletionHandlerException`，
     * 那是 JVM 级的未捕获异常——同一个 JVM 里后续用例会被 kotlinx-coroutines-test 判为
     * `UncaughtExceptionsBeforeTest`（受害者不是它自己）。DaemonE2ETest 里已经按名字过滤了这个噪声，
     * 这里从源头尽量避免：优雅关闭 + 留出收尾时间 + 温和停机。
     */
    private fun settleAndStop(engine: io.ktor.server.engine.ApplicationEngine) {
        Thread.sleep(300)
        engine.stop(500, 2_000)
    }
}
