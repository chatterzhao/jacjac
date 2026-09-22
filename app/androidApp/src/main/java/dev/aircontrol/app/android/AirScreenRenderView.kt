package dev.aircontrol.app.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import com.tencent.kuikly.core.render.android.export.IKuiklyRenderViewExport
import com.tencent.kuikly.core.render.android.export.KuiklyRenderCallback
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.nio.ByteBuffer

/**
 * 屏幕画面控件（Kuikly 自定义 View 的 Android 实现，ADR-10）。
 *
 * 自持到 daemon `/screen` 的 WebSocket——**像素不走 Kuikly 的属性/方法通道**
 * （那条通道不支持二进制）。与 [AirTerminalRenderView] 同一个模型：控件自己管自己的 socket。
 *
 * 职责边界（docs/remote-desktop-design.md §1）：
 * **只把块贴到 (x, y)**。不识别窗口、不解析文字、不做 UI 元素识别——
 * 屏幕上是什么应用，不由管道关心。
 *
 * 线格式：`[4B 大端头长度][头 JSON][各块 JPEG 载荷依次拼接]`。
 */
class AirScreenRenderView(context: Context) : View(context), IKuiklyRenderViewExport {

    private var host = ""
    private var port = 8080
    private var pin = ""

    /**
     * 设备标识 + 设备令牌。
     *
     * **必须带**：连接码是一次性的，`/ws` 认证时已经把它用掉了；
     * 这条通道再用同一个码去连会被拒——表现成"已连接但终端一片空白"
     * （实测踩到，还是盯着渲染出来的界面才发现的：代码全对，屏幕是空的）。
     */
    private var deviceId = ""
    private var token = ""
    private var maxWidth = 1280
    private var maxFps = 5

    private var statusCallback: KuiklyRenderCallback? = null
    private var scope: CoroutineScope? = null
    private var client: HttpClient? = null
    private var socket: DefaultClientWebSocketSession? = null
    private var connected = false
    private var connectedEndpoint = ""

    /** 正在连的地址（连接异步，"连上之前"这段时间也得挡住重复发起）。 */
    private var connectingEndpoint: String? = null

    /** 画布：所有块贴在这上面，由它承当前画面。 */
    private var canvasBitmap: Bitmap? = null
    private var lastLogW = -1
    private var lastLogH = -1
    private var canvasValid = false
    private var keyframePending = false

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val srcRect = Rect()
    private val dstRect = RectF()

    init {
        setBackgroundColor(Color.BLACK)
    }

    // ---- Kuikly 属性 / 方法 ----

    override fun setProp(propKey: String, propValue: Any): Boolean = when (propKey) {
        "host" -> {
            host = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "port" -> {
            port = (propValue as? Number)?.toInt() ?: 8080
            maybeConnect()
            true
        }
        "pin" -> {
            pin = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "deviceId" -> {
            deviceId = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "token" -> {
            token = propValue as? String ?: ""
            maybeConnect()
            true
        }
        "maxWidth" -> {
            maxWidth = (propValue as? Number)?.toInt() ?: 1280
            true
        }
        "maxFps" -> {
            maxFps = (propValue as? Number)?.toInt() ?: 5
            true
        }
        "status" -> {
            statusCallback = propValue as KuiklyRenderCallback
            true
        }
        else -> super.setProp(propKey, propValue)
    }

    override fun call(method: String, params: String?, callback: KuiklyRenderCallback?): Any? =
        when (method) {
            "keyframe" -> {
                sendKeyframe()
                null
            }
            else -> super.call(method, params, callback)
        }

    // ---- 连接 ----

    /**
     * 尝试连接。
     *
     * ⚠️ **每个属性 setter 都要调它**（host/port/pin/deviceId/token），
     * 不能只在 `pin` 那一支调。
     *
     * 这里踩过坑：原来只有 `pin` 触发，于是当 Kuikly 把属性**按别的顺序**传下来
     * （比如 pin 先到、host 还没到），这一次调用会因 host 为空**早退**，
     * 而之后再也没人叫它 —— 表现成"已连接但终端一直空白"，
     * 且执行端那边**一条 /term 日志都没有**（实测）。
     *
     * 每个分支都调一遍，顺序就无所谓了；[maybeConnect] 自己是幂等的。
     */
    private fun maybeConnect() {
        if (host.isBlank()) return
        // 凭据：**连接码或设备令牌，有一个就行**。
        // 早先写的是 `pin.isBlank() → return`——那是只有连接码的年代。
        // 现在配对过的机器重连时 PIN 是空的、靠令牌认证，这条判断会让
        // 终端**永远连不上**（实测踩到：一直显示"终端已断开"）。
        if (pin.isBlank() && token.isBlank()) return
        val endpoint = "$host:$port"
        // 已经连上、或**正在连**同一个地址，都不该再发起——
        // Kuikly 的 attr{} 会随响应式字段变化反复重跑，每次都设一遍这几个 prop。
        // 少了"正在连"这一条，一次连接还没落地就会再开第二条，
        // 旧的那条没人关 → 服务端看到 attach/detach 反复抖（实测 12 条）。
        if (endpoint == connectedEndpoint && (connected || connectingEndpoint == endpoint)) return
        if (connected) reconnect(endpoint) else connect(endpoint)
    }

    /** 切设备：断开旧的，连新的。 */
    private fun reconnect(endpoint: String) {
        connectingEndpoint = null
        val old = socket
        val oldClient = client
        socket = null
        client = null
        connected = false
        canvasValid = false
        canvasBitmap = null
        scope?.launch {
            runCatching { old?.close() }
            runCatching { oldClient?.close() }
        }
        postInvalidate()
        connect(endpoint)
    }

    private fun connect(endpoint: String) {
        connectedEndpoint = endpoint
        connectingEndpoint = endpoint
        connected = true
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        s.launch {
            try {
                val http = HttpClient { install(WebSockets) { maxFrameSize = Long.MAX_VALUE } }
                client = http
                val ws = http.webSocketSession(
                    "ws://$host:$port/screen?pin=$pin&caps=jpeg&maxWidth=$maxWidth&maxFps=$maxFps" +
                        "&deviceId=${java.net.URLEncoder.encode(deviceId, "UTF-8")}" +
                        "&token=${java.net.URLEncoder.encode(token, "UTF-8")}",
                )
                socket = ws
                notifyStatus("屏幕已连接 $host:$port")
                for (frame in ws.incoming) {
                    if (frame is Frame.Binary) {
                        val bytes = frame.readBytes()
                        // Bitmap 与 View 都不是线程安全的；解码贴图与绘制都在主线程串行
                        withContext(Dispatchers.Main) {
                            compose(bytes)
                            invalidate()
                        }
                    }
                }
                notifyStatus("屏幕已断开")
            } catch (e: Exception) {
                notifyStatus("屏幕连接失败：${e.message}")
            }
        }
    }

    // ---- 贴块 ----

    private fun compose(bytes: ByteArray) {
        val parsed = parse(bytes) ?: return
        val header = parsed.first
        val payload = parsed.second

        // 没有基线却收到增量帧：往空画布上贴只会得到一张错图。
        // 正确做法是请求关键帧（协议里的 `full` 就是为这个存在的）。
        if (!header.optBoolean("full") && !canvasValid) {
            sendKeyframe()
            return
        }

        val w = header.optInt("width")
        val h = header.optInt("height")
        // ⚠️ **必须夹住上界**，不能只判正负。
        //
        // 宽高来自帧头（对端给的），而 Bitmap.createBitmap(w,h,ARGB_8888) 会按
        // w*h*4 **立刻分配**。以前只判 `w <= 0 || h <= 0`，于是一个 100000×100000
        // 的帧头就能让主线程抛 OutOfMemoryError —— 那是 Error，外层只 catch
        // Exception，进程直接挂。maxWidth=1280 只是**发给服务端的请求**，
        // 从来不是对**收到的**帧的约束。
        if (w <= 0 || h <= 0) return
        if (w > MAX_FRAME_DIM || h > MAX_FRAME_DIM || w.toLong() * h > MAX_FRAME_PIXELS) {
            // 超限丢帧并要求关键帧（按 protocol.md §1，坏帧降级跳过，不断流）
            keyframePending = true
            sendKeyframe()
            return
        }

        var target = canvasBitmap
        if (header.optBoolean("full") || target == null || target.width != w || target.height != h) {
            target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            canvasBitmap = target
            canvasValid = true
            keyframePending = false
        }

        val tiles = header.optJSONArray("tiles") ?: return
        val target0 = target ?: return
        val gc = Canvas(target0)
        for (i in 0 until tiles.length()) {
            val t = tiles.optJSONObject(i) ?: continue
            val off = t.optInt("off")
            val len = t.optInt("len")
            if (off < 0 || len <= 0 || off + len > payload.size) continue
            val decoded = runCatching { BitmapFactory.decodeByteArray(payload, off, len) }.getOrNull() ?: continue
            gc.drawBitmap(decoded, t.optInt("x").toFloat(), t.optInt("y").toFloat(), paint)
            decoded.recycle()
        }
    }

    /** 拆帧。坏数据返回 null——按 protocol.md §1，坏帧降级跳过，不断流。 */
    private fun parse(bytes: ByteArray): Pair<JSONObject, ByteArray>? {
        if (bytes.size < 4) return null
        val headLen = ByteBuffer.wrap(bytes, 0, 4).int
        if (headLen <= 0 || 4 + headLen > bytes.size) return null
        val header = runCatching { JSONObject(String(bytes, 4, headLen, Charsets.UTF_8)) }.getOrNull() ?: return null
        return header to bytes.copyOfRange(4 + headLen, bytes.size)
    }

    private fun sendKeyframe() {
        if (keyframePending) return
        val ws = socket ?: return
        keyframePending = true
        scope?.launch { runCatching { ws.send(Frame.Text("""{"type":"keyframe"}""")) } }
    }

    private fun notifyStatus(text: String) {
        // Kuikly 的事件通道按 JSON 解析参数，必须传 Map 而非裸字符串
        statusCallback?.invoke(mapOf("text" to text))
    }

    // ---- 绘制 ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bitmap = canvasBitmap ?: return
        if (bitmap.width <= 0 || bitmap.height <= 0) return
        // 等比铺满，留黑边——不拉伸变形，看清楚比填满重要
        //
        val scale = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
        val dw = bitmap.width * scale
        val dh = bitmap.height * scale
        val left = (width - dw) / 2f
        val top = (height - dh) / 2f
        srcRect.set(0, 0, bitmap.width, bitmap.height)
        dstRect.set(left, top, left + dw, top + dh)
        // ── 画面到底画了多大：只在尺寸/旋转变化时打一行 ──
        //
        // 为什么要有这行：想量"画面到底画了多大"时，**从截图里量不准** ——
        // 面板背景不是纯黑、壁纸颜色也干扰，试了几种阈值都分离不出来 ✗。
        // 而这里的数字是**画图用的真值**，一眼就能比。
        //
        // 只在变化时打（不是每帧），所以不会刷屏；排查现场问题时也直接可用。
        if (lastLogW != bitmap.width || lastLogH != bitmap.height) {
            lastLogW = bitmap.width; lastLogH = bitmap.height
            android.util.Log.d(
                "AirScreenSize",
                "pane=${width}x${height} 图=${bitmap.width}x${bitmap.height} " +
                    "画出=${dw.toInt()}x${dh.toInt()} " +
                    "占面板面积=${"%.0f".format(dw * dh * 100f / (width * height))}%",
            )
        }
        canvas.drawBitmap(bitmap, srcRect, dstRect, paint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        val old = socket
        val oldClient = client
        socket = null
        client = null
        connected = false
        canvasValid = false
        scope?.launch {
            runCatching { old?.close() }
            runCatching { oldClient?.close() }
        }
        scope?.cancel()
        scope = null
        canvasBitmap?.recycle()
        canvasBitmap = null
    }
}

/**
 * 屏幕帧的尺寸上限。
 *
 * 宽高来自帧头（对端给的），而 `Bitmap.createBitmap(w, h, ARGB_8888)` 会按
 * `w * h * 4` **立刻分配**。没有上界的话，一个 `100000 x 100000` 的帧头
 * 就能在主线程抛 OutOfMemoryError —— 那是 Error，外层只 catch Exception，
 * 进程直接挂。这两个上限就是给它兜底的。
 *
 * 4096 边长、约 1600 万像素（~64MB ARGB）远大于任何真实桌面分辨率。
 */
private const val MAX_FRAME_DIM = 4096
private const val MAX_FRAME_PIXELS = 16_000_000L
