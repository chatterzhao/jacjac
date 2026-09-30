package dev.aircontrol.client.screen

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/**
 * 像素通道Client客户端：连 `/screen`，把变化块**贴回画布**。
 *
 * 这是 wire 格式的参考实现——Client客户端要做的只有三件事：
 * 收到帧 → 该重建画布就重建 → 把块贴到 (x, y)。
 *
 * **它不理解画面内容**：不识别窗口、不解析文字，只是把像素拼起来
 * （docs/remote-desktop-design.md §1）。Android 侧是同一套逻辑换个绘制目标。
 */
class ScreenClient(
    private val host: String,
    private val port: Int,
    private val pin: String,
    private val maxWidth: Int = 1280,
    private val maxFps: Int = 5,
    private val encodings: List<String> = listOf("jpeg"),
) : AutoCloseable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = HttpClient(CIO) { install(WebSockets) }
    private var ws: DefaultClientWebSocketSession? = null
    private var pump: Job? = null

    // 只保留最新一帧：Client客户端跟不上时应丢旧帧，而不是积压
    private val frames = Channel<BufferedImage>(Channel.CONFLATED)
    private var canvas: BufferedImage? = null
    private var canvasValid = false
    private var keyframePending = false
    private var failure: Throwable? = null

    /** 收到的最后一帧帧头，供用例核对尺寸/编码协商结果。 */
    @Volatile
    var lastHeader: ScreenFrameHeader? = null
        private set

    @Volatile
    var receivedFrames: Int = 0
        private set

    /**
     * 收到过多少个**整屏帧**。画布的有效性由它保证——
     * 不能拿「最新一帧的 full」当依据：帧是 CONFLATED 的，最新那帧多半是增量的。
     */
    @Volatile
    var fullFramesReceived: Int = 0
        private set

    @Volatile
    var receivedBytes: Long = 0
        private set

    suspend fun connect() {
        val query = buildString {
            append("/screen?pin=").append(pin)
            append("&caps=").append(encodings.joinToString(","))
            append("&maxWidth=").append(maxWidth)
            append("&maxFps=").append(maxFps)
        }
        ws = http.webSocketSession(host = host, port = port, path = query)
        pump = scope.launch { readLoop() }
    }

    /** 等一帧（已贴好的完整画布）。超时、流已结束或已失败返回 null。 */
    /**
     * 发一个**具名按键**（ESC / TAB / 方向键 / 回车…）到那台机器的**当前焦点**。
     *
     * 名字用大写（见 daemon 侧那张键码表）；认不出的名字Server服务端会**如实说**，
     * 不会静默成功 ✓。
     *
     * ⚠️ 这个方法是给"参考实现"补的：wire 里 `key` 帧一直有，
     * 而参考Client客户端**发不出来** —— 于是"手机上按 ESC 到底有没有送到"这件事，
     * 只能靠手机自己验，脚本和测试都插不上手 ✗。
     */
    suspend fun sendKey(name: String, mods: List<String> = emptyList()) {
        val s = ws ?: return
        val modJson = if (mods.isEmpty()) "" else mods.joinToString(",", prefix = ",\"mods\":[", postfix = "]") { "\"$it\"" }
        s.send(Frame.Text("""{"type":"key","name":"$name"$modJson}"""))
    }

    /**
     * 在归一化坐标 (0..1) 处滚一下：[dy] 正数向下、负数向上（与帧定义一致）。
     *
     * 与 [sendKey] 同理：wire 里早就有 `scroll`，而参考实现发不出来 ✗。
     */
    suspend fun scroll(x: Double, y: Double, dy: Double) {
        sendControl("""{"type":"scroll","x":$x,"y":$y,"dy":$dy}""")
    }

    /** 拖拽三段之一。[phase] 取 `down` / `move` / `up`；坐标是归一化的 (0..1)。 */
    suspend fun drag(phase: String, x: Double, y: Double) {
        sendControl("""{"type":"$phase","x":$x,"y":$y}""")
    }

    /**
     * 发一条**原始控制帧**。
     *
     * 只给"新帧类型还没长出语义化方法"时用；正式路径请用 [sendKey] 这类方法 ✓。
     */
    suspend fun sendControl(json: String) {
        val s = ws ?: return
        s.send(Frame.Text(json))
    }

    suspend fun awaitFrame(timeoutMs: Long = 5_000): BufferedImage? =
        withTimeoutOrNull(timeoutMs) { frames.receiveCatching().getOrNull() }

    fun failure(): Throwable? = failure

    private suspend fun readLoop() {
        val session = ws ?: return
        try {
            for (frame in session.incoming) {
                if (frame !is Frame.Binary) continue
                compose(frame.readBytes())
            }
        } catch (e: Throwable) {
            failure = e
        } finally {
            frames.close()
        }
    }

    private fun compose(bytes: ByteArray) {
        val (header, payload) = ScreenProtocol.unpack(bytes) ?: return
        receivedBytes += bytes.size

        // 没有基线却收到增量帧：画布是空的，贴上去只会得到一张错图。
        // 正确做法是**请求关键帧**（协议里 `full` 就是为这个存在的），而不是硬贴。
        if (!header.full && !canvasValid) {
            requestKeyframe()
            return
        }

        var image = canvas
        if (header.full || image == null || image.width != header.width || image.height != header.height) {
            image = BufferedImage(header.width, header.height, BufferedImage.TYPE_INT_RGB)
            canvas = image
            canvasValid = true
            keyframePending = false
            fullFramesReceived++
        }
        for (tile in header.tiles) {
            val jpeg = ScreenProtocol.tileBytes(tile, payload) ?: continue
            val decoded = runCatching { ImageIO.read(ByteArrayInputStream(jpeg)) }.getOrNull() ?: continue
            val g = image.createGraphics()
            try {
                g.drawImage(decoded, tile.x, tile.y, null)
            } finally {
                g.dispose()
            }
        }
        lastHeader = header
        receivedFrames++
        frames.trySend(image)
    }

    /** 当前画布（贴完所有已收到的块）。 */
    fun snapshot(): BufferedImage? = canvas

    /** 请求Server服务端重发整屏（画布缺失、窗口尺寸变化时用）。重复请求会被合并。 */
    fun requestKeyframe() {
        val session = ws ?: return
        if (keyframePending) return
        keyframePending = true
        scope.launch { runCatching { session.send(Frame.Text(KEYFRAME)) } }
    }

    override fun close() {
        // 优雅关闭：先发一个正常的 close 帧。
        // 直接 cancel() 是硬切，会让**Server服务端**的 Ktor WS handler 走异常清理路径
        // （CompletionHandlerException），在同一 JVM 里跑测试时会污染后续用例
        // ——DaemonE2ETest 的 withSession 里对此已有注释，这里从源头避免。
        val session = ws
        if (session != null) {
            runBlocking {
                withTimeoutOrNull(500) {
                    runCatching { session.close(CloseReason(CloseReason.Codes.NORMAL, "bye")) }
                }
            }
        }
        runCatching { ws?.cancel() }
        runCatching { http.close() }
        scope.cancel()
        frames.close()
    }

    companion object {
        /** `/screen` 的控制指令：请Server服务端重发整屏（daemon 侧 handleScreenControl）。 */
        private const val KEYFRAME = """{"type":"keyframe"}"""
    }
}
