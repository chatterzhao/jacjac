package dev.aircontrol.app.screen

import com.tencent.kuikly.core.nvi.serialization.json.JSONArray
import com.tencent.kuikly.core.nvi.serialization.json.JSONObject

/**
 * `/screen` 通道的**协议**——**平台无关的那一半**。
 *
 * ## 为什么它在 commonMain 而不是各平台各写一份 ✗✓
 *
 * 这是**本仓的一条架构规矩**：我们用 Kuikly 做跨平台 ✓，
 * **能共用的逻辑必须共用** ✓ —— 只有**绘制**和**输入采集**才分平台 ✓。
 *
 * 而在 2026-09-30 之前 ✓，这条通道是这样的 ✗：
 * · 帧格式**只定义在执行端**（`daemon/…/ScreenStreamer.kt` ✓）；
 * · **两个客户端各自重新实现解析** ✗ —— Android 一份 Kotlin ✓、iOS 一份 ObjC ✓；
 * · 输入消息（`click`/`scroll`/`move`）**也是两端各拼一遍** ✗；
 * · 连"归一化坐标怎么算"这种纯数学，都各写一遍 ✗✓。
 *
 * ⇒ 后果不是"多写点代码" ✗，而是**同一件事有两个真相** ✓：
 * 执行端改了字段，只有一边跟着改 ✓；一边修好的边界（比如"点在黑边上不发" ✓），
 * 另一边**照旧会发** ✗✓。**这正是本项目用户反馈里那类"两端表现不一样"的温床** ✓。
 *
 * ⇒ 现在把**协议、消息、状态机、几何**全部收在这里 ✓；
 * 原生视图只留：**把字节画出来** ＋ **把手指/键盘事件收上来** ✓✓。
 *
 * ## 与执行端的关系
 *
 * 这里的字段名与执行端 `ScreenStreamer.pack()` 的 **一字不差** ✓
 *（`seq` / `full` / `width` / `height` / `encoding` / `tiles[x,y,w,h,off,len]` ✓）。
 * 改了任何一边都必须同步改另一边 ✓ —— 单测就是钉这个的 ✓。
 */
object ScreenProtocol {

    /** 一帧的头。与执行端的 `ScreenFrameHeader` 逐字对应 ✓。 */
    data class Header(
        val seq: Int,
        val full: Boolean,
        val width: Int,
        val height: Int,
        /** 编码 id（现在是 `jpeg` ✓）。 */
        val encoding: String,
        val tiles: List<Tile>,
    )

    /** 一块变化区域在载荷里的位置。 */
    data class Tile(val x: Int, val y: Int, val w: Int, val h: Int, val off: Int, val len: Int)

    /** 解出来的一帧：头 ＋ 载荷（每块就在载荷的 `off..off+len` 里 ✓）。 */
    data class Frame(val header: Header, val payload: ByteArray) {
        // ByteArray 的 equals 是引用比较 ✗ ⇒ data class 得自己写 ✓（否则测试里比不出来 ✓）
        override fun equals(other: Any?): Boolean =
            other is Frame && header == other.header && payload.contentEquals(other.payload)

        override fun hashCode(): Int = 31 * header.hashCode() + payload.contentHashCode()
    }

    /**
     * 解析一条 `/screen` 消息 ✓。
     *
     * 线格式（执行端 `ScreenStreamer.pack` ✓）：
     * ```
     * [4 字节大端 header 长度][JSON header][载荷]
     * ```
     * ⚠️ **大端** ✗✓ —— 执行端用 `ByteBuffer.putInt` ✓，那是默认大端 ✓；
     * 客户端要是按小端读，长度会变成一个天文数字 ✓（然后"永远解析失败" ✓）。
     *
     * **不抛异常** ✓：认不出就返回 null ✓（这条通道上什么形状都可能来 ✓，
     * 一条坏帧不该把整条连接搞崩 ✓）。
     */
    fun parse(bytes: ByteArray): Frame? {
        if (bytes.size < 4) return null
        // 大端读长度 ✓
        val headLen = ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
        if (headLen <= 0 || bytes.size < 4 + headLen) return null
        val headText = bytes.decodeToString(4, 4 + headLen)
        val head = parseHeader(headText) ?: return null
        val payload = bytes.copyOfRange(4 + headLen, bytes.size)
        return Frame(head, payload)
    }

    /** 只解头（给测试与诊断用 ✓）。 */
    fun parseHeader(text: String): Header? {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val tiles = mutableListOf<Tile>()
        val arr: JSONArray? = o.optJSONArray("tiles")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                tiles.add(
                    Tile(
                        x = t.optInt("x"), y = t.optInt("y"),
                        w = t.optInt("w"), h = t.optInt("h"),
                        off = t.optInt("off"), len = t.optInt("len"),
                    ),
                )
            }
        }
        return Header(
            seq = o.optInt("seq"),
            full = o.optBoolean("full"),
            width = o.optInt("width"),
            height = o.optInt("height"),
            encoding = o.optString("encoding"),
            tiles = tiles,
        )
    }
}

/**
 * **粘滞修饰键的状态机**——纯逻辑，本来就该共有 ✓（原来两端各写一份 ✗）。
 *
 * 规矩（与 Android 那份逐字一致 ✓）：轻点 = 一次性 ✓、长按 = 锁定 ✓；
 * 一次性**用过即清** ✓、锁定的保持 ✓。
 */
class StickyModifiers {

    var ctrl = false; private set
    var alt = false; private set
    var shift = false; private set

    private var ctrlLocked = false
    private var altLocked = false
    private var shiftLocked = false

    /** `mode == "lock"` 是长按锁定 ✓，否则是一次性 ✓。 */
    fun toggle(name: String, mode: String) {
        val lock = mode == "lock"
        when (name.lowercase()) {
            "ctrl" -> {
                ctrlLocked = if (lock) !ctrlLocked else false
                ctrl = ctrlLocked || !ctrl
            }
            "alt" -> {
                altLocked = if (lock) !altLocked else false
                alt = altLocked || !alt
            }
            "shift" -> {
                shiftLocked = if (lock) !shiftLocked else false
                shift = shiftLocked || !shift
            }
        }
    }

    /** 一次性修饰键**用过即清** ✓；锁定的保持 ✓。 */
    fun consumeSticky() {
        if (!ctrlLocked) ctrl = false
        if (!altLocked) alt = false
        if (!shiftLocked) shift = false
    }
}

/**
 * **输入消息**——两端原来各拼一遍 ✗ ⇒ 收在这里 ✓。
 *
 * 坐标一律是 **0..1 归一化** ✓（与执行端 `Main.kt` 的 `when (type)` 一致 ✓）。
 * ⚠️ 归一化要相对**画面实际显示的那块矩形** ✗✓（图像是等比铺满的 ✓，边上可能有黑边 ✓）——
 * 拿整个控件去归一化会让**每一次点击都偏移** ✓。
 */
object ScreenInputMessages {

    fun click(nx: Double, ny: Double, button: String = "left"): String =
        """{"type":"click","x":$nx,"y":$ny,"button":"$button"}"""

    fun scroll(nx: Double, ny: Double, dy: Double): String =
        """{"type":"scroll","x":$nx,"y":$ny,"dy":$dy}"""

    /** 拖动过程用 ✓（一次拖动能来几十上百条 ✓，执行端刻意不为它打日志 ✓）。 */
    fun move(nx: Double, ny: Double): String = """{"type":"move","x":$nx,"y":$ny}"""

    /** 请求一帧完整画面 ✓。 */
    fun keyframe(): String = """{"type":"keyframe"}"""
}

/**
 * 屏幕坐标 → 归一化坐标的**纯数学** ✓（原来两端各写一遍 ✗）。
 *
 * 输入是"控件尺寸 ＋ 画面原始尺寸 ＋ 控件内的点" ✓ —— **没有一个平台类型** ✓，
 * 所以它属于共有层 ✓；原生那边只负责把 UIKit / Android 的坐标系喂进来 ✓。
 *
 * @return `null` 表示**这个点落在黑边上** ✓ —— 调用方**不要发** ✓
 *   （"宁可不发，也不要在人家桌面上乱点" ✓，与执行端"缺参数就丢掉、不猜坐标"同一条规矩 ✓）。
 */
object ScreenGeometry {

    /** 画面在控件里等比铺满后占的那块矩形 ✓（与 `ScaleAspectFit` / `FIT_CENTER` 一致 ✓）。 */
    fun fittedRect(viewW: Double, viewH: Double, screenW: Int, screenH: Int): Rect? {
        if (viewW <= 0 || viewH <= 0 || screenW <= 0 || screenH <= 0) return null
        val scale = minOf(viewW / screenW, viewH / screenH)
        val dw = screenW * scale
        val dh = screenH * scale
        return Rect((viewW - dw) / 2.0, (viewH - dh) / 2.0, dw, dh)
    }

    data class Rect(val x: Double, val y: Double, val w: Double, val h: Double)

    /** 控件内的点 → 0..1 归一化 ✓；落在黑边上返回 null ✓。 */
    fun normalize(viewW: Double, viewH: Double, screenW: Int, screenH: Int, px: Double, py: Double): Pair<Double, Double>? {
        val r = fittedRect(viewW, viewH, screenW, screenH) ?: return null
        val nx = (px - r.x) / r.w
        val ny = (py - r.y) / r.h
        if (nx < 0 || nx > 1 || ny < 0 || ny > 1) return null
        return nx to ny
    }
}
