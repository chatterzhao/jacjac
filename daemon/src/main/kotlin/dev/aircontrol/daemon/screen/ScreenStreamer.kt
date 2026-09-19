package dev.aircontrol.daemon.screen

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * 像素通道的线上帧头。
 *
 * 线上布局：`[4 字节大端头长度][头 JSON][各块载荷依次拼接]`
 * 头是 JSON（好扩展、好排障），载荷是纯二进制（不做 base64，不做二次膨胀）。
 *
 * 语义：`full = true` 时客户端**先重建画布**再贴块（首帧 / 重连 / 关键帧）。
 * 无论 full 与否，画面都由 [tiles] 拼出来——统一一种路径，客户端少了分支。
 */
@Serializable
data class ScreenFrameHeader(
    val seq: Int,
    val full: Boolean,
    val width: Int,
    val height: Int,
    /** 编码 id，客户端据此选解码器（ADR-10 §4 的协商结果）。 */
    val encoding: String,
    val tiles: List<ScreenTile>,
)

/** 一块变化区域在载荷里的位置。 */
@Serializable
data class ScreenTile(val x: Int, val y: Int, val w: Int, val h: Int, val off: Int, val len: Int)

private val screenJson = Json { encodeDefaults = true }

/**
 * 像素流：采集 → 比对 → 只编变化的块。
 *
 * 一次 [next] 只做一帧，节奏由调用方控制（见 `DaemonServer.handleScreen`）。
 * 无变化返回 null——**这时候不发任何东西**，这是「无变化时链路流量不涨」的兑现点。
 *
 * 它不理解内容：只回答「哪块像素变了」。屏幕上是什么应用、弹窗上写了什么，
 * 一概不碰（docs/remote-desktop-design.md §1.2）。
 */
class ScreenStreamer(
    private val capturer: Capturer,
    private val encoder: FrameEncoder,
    tileSize: Int = TileDiffer.DEFAULT_TILE,
) : AutoCloseable {

    private val diff = TileDiffer(capturer.width, capturer.height, tileSize)
    private var seq = 0

    val width: Int get() = capturer.width
    val height: Int get() = capturer.height
    val backend: String get() = capturer.backend

    /** 客户端重连 / 请求关键帧：丢掉基线，下一帧整屏重发。 */
    fun requestFullFrame() = diff.reset()

    /**
     * @return 要发送的字节；**无变化时返回 null**。
     */
    fun next(): ByteArray? {
        val pixels = capturer.capture()
        val rects = diff.diff(pixels)
        if (rects.isEmpty()) return null

        val full = diff.lastWasFull
        val image = FrameImages.toImage(Frame(width, height, pixels))

        val payload = ByteArrayOutputStream(256 * 1024)
        val tiles = ArrayList<ScreenTile>(rects.size)
        for (r in rects) {
            if (r.isEmpty) continue
            val bytes = encoder.encode(image.getSubimage(r.x, r.y, r.w, r.h))
            tiles += ScreenTile(x = r.x, y = r.y, w = r.w, h = r.h, off = payload.size(), len = bytes.size)
            payload.write(bytes)
        }
        if (tiles.isEmpty()) return null

        val header = ScreenFrameHeader(
            seq = ++seq,
            full = full,
            width = width,
            height = height,
            encoding = encoder.id,
            tiles = tiles,
        )
        return pack(header, payload.toByteArray())
    }

    override fun close() {
        runCatching { encoder.close() }
        runCatching { capturer.close() }
    }

    companion object {
        /** 帧率上限。远程桌面用于「看清楚 + 必要时点一下」，不是看视频——低帧率 + 只发变化足够。 */
        const val DEFAULT_MAX_FPS = 5

        fun pack(header: ScreenFrameHeader, payload: ByteArray): ByteArray {
            val head = screenJson.encodeToString(ScreenFrameHeader.serializer(), header).toByteArray()
            return ByteBuffer.allocate(4 + head.size + payload.size)
                .putInt(head.size)
                .put(head)
                .put(payload)
                .array()
        }

        /** 拆帧：客户端与测试共用。返回 null 表示数据不完整。 */
        fun unpack(bytes: ByteArray): Pair<ScreenFrameHeader, ByteArray>? {
            if (bytes.size < 4) return null
            val headLen = ByteBuffer.wrap(bytes, 0, 4).int
            if (headLen <= 0 || 4 + headLen > bytes.size) return null
            val header = runCatching {
                screenJson.decodeFromString(ScreenFrameHeader.serializer(), String(bytes, 4, headLen))
            }.getOrNull() ?: return null
            return header to bytes.copyOfRange(4 + headLen, bytes.size)
        }
    }
}
