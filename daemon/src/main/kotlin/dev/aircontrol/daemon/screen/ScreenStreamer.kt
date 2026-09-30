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
 * 语义：`full = true` 时Client客户端**先重建画布**再贴块（首帧 / 重连 / 关键帧）。
 * 无论 full 与否，画面都由 [tiles] 拼出来——统一一种路径，Client客户端少了分支。
 */
@Serializable
data class ScreenFrameHeader(
    val seq: Int,
    val full: Boolean,
    val width: Int,
    val height: Int,
    /** 编码 id，Client客户端据此选解码器（ADR-10 §4 的协商结果）。 */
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
    private var capturer: Capturer,
    private val encoder: FrameEncoder,
    private val tileSize: Int = TileDiffer.DEFAULT_TILE,
) : AutoCloseable {

    private var diff = TileDiffer(capturer.width, capturer.height, tileSize)
    private var seq = 0

    val width: Int get() = capturer.width
    val height: Int get() = capturer.height
    val backend: String get() = capturer.backend

    /** Client客户端重连 / 请求关键帧：丢掉基线，下一帧整屏重发。 */
    fun requestFullFrame() = diff.reset()

    /**
     * **重建采集器** ✓✓（2026-09-25 加，有实测依据 ✓）。
     *
     * 为什么需要它 ✓：实测过 —— 采集流一旦卡住（`rc=5 等画面超时` ✓），**在同一个采集器上重试
     * 54 次也不会自愈** ✗（一帧都没来 ✓）。也就是说"继续等"只是**拖时间** ✓，不会好 ✓。
     * 而 macOS 上**重建一次采集流**（重新 init / 重新拿 filter）通常就能缓过来 ✓ ——
     * 所以软超时攒到一定次数之后，该做的是**换一个采集器**，而不是接着等 ✗。
     *
     * ⚠️ **`diff` 必须跟着一起重建** ✓：它是按 [capturer] 的尺寸建的 ✓（`TileDiffer(width, height)` ✓）——
     * 换了采集器（尤其是换了 maxWidth）尺寸就可能变 ✓，旧 differ 会判"帧大小不符"而把整条流拒掉 ✗
     *（这个坑 2026-09-24 真踩过：省流量模式整条黑掉 ✓）。
     *
     * @return 新后端的名字 ✓（调用方拿去打日志 ✓）；重建失败则**保留旧的** ✓ 并把原因抛出去 ✓。
     */
    fun recreateCapturer(select: () -> Capturers.Selection): String {
        val fresh = select()
        val old = capturer
        capturer = fresh.capturer
        diff = TileDiffer(capturer.width, capturer.height, tileSize)
        runCatching { old.close() }
        return fresh.reason
    }

    /**
     * @return 要发送的字节；**无变化时返回 null**。
     */
    fun next(): ByteArray? {
        // ⚠️⚠️ **分阶段计时** ✓✓（2026-09-26 加 —— 用来定位"挂过 20 秒"到底卡在哪一步 ✗）。
        //
        // 为什么**这一层**才测得准 ✓：上一次我把计时打在了 `capture()` **内部** ✓，
        // 结果 `慢帧: 0` ✓ —— 但那只覆盖了"抓屏/取位/转ARGB" ✓，
        // **没算上"等那条单线程采集线空出来"的时间** ✗（`withContext(captureDispatcher)` 的排队 ✓）。
        // 现在从**调用一开始**计时 ✓，四段分开：抓（含排队）/ 差分 / 转图 / 编码（逐块 JPEG ✓）。
        // 只在总耗时超过 1 秒时打印 ✓（正常一帧远小于它 ✓，打多了会把日志刷爆 ✗）。
        val n = nextSeq.incrementAndGet()
        println("[daemon] next #$n 进 ✓")
        val t0 = System.nanoTime()
        val pixels = capturer.capture()
        val t1 = System.nanoTime()
        val rects = diff.diff(pixels)
        val t2 = System.nanoTime()
        if (rects.isEmpty()) return null

        val full = diff.lastWasFull
        val image = FrameImages.toImage(Frame(width, height, pixels))
        val t3 = System.nanoTime()

        val payload = ByteArrayOutputStream(256 * 1024)
        val tiles = ArrayList<ScreenTile>(rects.size)
        for (r in rects) {
            if (r.isEmpty) continue
            val bytes = encoder.encode(image.getSubimage(r.x, r.y, r.w, r.h))
            tiles += ScreenTile(x = r.x, y = r.y, w = r.w, h = r.h, off = payload.size(), len = bytes.size)
            payload.write(bytes)
        }
        val t4 = System.nanoTime()
        val totalMs = (t4 - t0) / 1_000_000
        if (totalMs > 1000) {
            println(
                "[daemon] 慢帧 $totalMs ms：抓=${(t1 - t0) / 1_000_000}（含等采集线）" +
                    " 差分=${(t2 - t1) / 1_000_000} 转图=${(t3 - t2) / 1_000_000}" +
                    " 编码=${(t4 - t3) / 1_000_000} ms，分块=${rects.size} ✓",
            )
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

    /**
     * 一个**不含任何块**的帧 —— 只说一句"我还活着，只是画面没变" ✓✓（2026-09-30 加 ✓）。
     *
     * ## 为什么非有它不可（这是真机上"屏幕看一会儿就断"的根因 ✓✓）
     *
     * [next] 在画面没变化时返回 `null` ✓，调用方"什么都不发" ✓ —— 那**本来是对的** ✓
     *（只发变化块正是这套东西省流量的全部依据 ✓）。
     *
     * ⚠️ 但Client客户端**分不出**这两件事 ✗✓：
     *   · "没有变化、所以没有帧" ✓（健康 ✓）
     *   · "采集挂了、所以没有帧" ✗（病 ✓）
     * 它只有一根绳：**新帧迟到超过 6 秒就当掉线**（`AirScreenRenderView.STALL_MS` ✓）⇒
     * 屏幕一静止（看文档、看视频、发呆 ✓）就**误判** ⇒ 自动重连 ⇒ 又能看一会儿 ⇒ 再静止 ⇒ 再断 ✓✓✓
     * —— 用户看到的就是「**过一会又断开**」✓。
     *
     * ⇒ 修法：**静止时也定期发一个空帧** ✓。它对Client客户端是**安全的空操作** ✓✓
     *（那边是 `for (i in 0 until tiles.length())` ✓，0 个块就是什么都不画 ✓），
     * 而且**会刷新"最后收到帧的时刻"** ✓（任何二进制帧都刷新 ✓）⇒ 看门狗不再误判 ✓。
     * 顺带还有个好处 ✓：Client客户端那段 `stalledNotified`（"画面卡住了"）**会被自动撤掉** ✓。
     *
     * ⚠️ **代价很小但要说清** ✓：每个空帧是一个 JSON 头（百来字节 ✓），
     * 按 [KEEPALIVE_MS] 的间隔发 ⇒ 每秒几十字节 ✓，相对"每秒几 KB 的画面流"可忽略 ✓。
     */
    fun keepAlive(): ByteArray {
        val header = ScreenFrameHeader(
            seq = ++seq,
            // **不是关键帧** ✓：没有任何块要画 ✓，Client客户端那边 `full` 只影响"要不要重建位图" ✓。
            full = false,
            width = width,
            height = height,
            encoding = encoder.id,
            tiles = emptyList(),
        )
        return pack(header, ByteArray(0))
    }

    /** next 的序号 ✓（同样为了把"进/出"配上对 ✓）。 */
    private val nextSeq = java.util.concurrent.atomic.AtomicLong()

    override fun close() {
        runCatching { encoder.close() }
        runCatching { capturer.close() }
    }

    companion object {
        /** 帧率上限。远程桌面用于「看清楚 + 必要时点一下」，不是看视频——低帧率 + 只发变化足够。 */
        const val DEFAULT_MAX_FPS = 5

        /**
         * 画面**没变化**时，多久发一个空帧报活 ✓（见 [keepAlive] ✓）。
         *
         * ⚠️ **必须明显小于Client客户端的 `STALL_MS`** ✗✓（那边是 **6 秒** ✓，
         * 见 `AirScreenRenderView.STALL_MS` ✓）—— 这里取 **3 秒** ✓，留一倍余量 ✓：
         * Client客户端那个判断是"距上一帧超过 6 秒" ✓，只要我们在 3 秒内必有一帧 ✓，
         * 再算上网络抖动也够 ✓。
         * ⚠️ **改这一边的时候必须同时看那边** ✓：两个数分居两个模块 ✓，
         * 没有任何东西会把它们锁在一起 ✗（写在这儿就是给下一个改的人看的 ✓）。
         */
        const val KEEPALIVE_MS = 3_000L

        fun pack(header: ScreenFrameHeader, payload: ByteArray): ByteArray {
            val head = screenJson.encodeToString(ScreenFrameHeader.serializer(), header).toByteArray()
            return ByteBuffer.allocate(4 + head.size + payload.size)
                .putInt(head.size)
                .put(head)
                .put(payload)
                .array()
        }

        /** 拆帧：Client客户端与测试共用。返回 null 表示数据不完整。 */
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
