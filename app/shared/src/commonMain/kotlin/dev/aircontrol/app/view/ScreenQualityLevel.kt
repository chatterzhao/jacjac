package dev.aircontrol.app.view

/**
 * ⭐ **屏幕画质三档** ✓✓（2026-10-01 加 ✓ —— 用户提的，参考实现里正好也是三档 ✓）。
 *
 * ## 为什么是这三档 ✗✓
 *
 * 原来只有两档（正常 / 省流量 ✓），**缺的正是"流畅"** ✗ ——
 * 而用户的原话把三档的分工说得很准 ✓：
 * · **原画**：**不人为限制** ✓；
 * · **省流**：**压缩一些** ✓（省的是**总量** ✓）；
 * · **流畅**：**尽量让操作发过去，画质可以差，不卡** ✓（省的是**每一帧** ✓）。
 *
 * ## 参考实现里正好有这三档 ✓（`references/rustdesk`，逐字抄的 ✓）
 *
 * ```rust
 * // libs/scrap/src/common/codec.rs:894-923
 * pub const BR_BEST:     f32 = 1.5;    // Quality::Best      ← 原画
 * pub const BR_BALANCED: f32 = 0.67;   // Quality::Balanced  ← 均衡（我们暂时不做 ✓）
 * pub const BR_SPEED:    f32 = 0.5;    // Quality::Low       ← ★ 流畅，他们的用词就是 Speed
 * ```
 *
 * ⚠️ **他们的"画质"是【码率倍数】，不是"JPEG 质量数"** ✗✓ ——
 * `ratio()` 返回的就是倍数 ✓，而**基数是"分辨率 → 基准码率"那张表** ✓
 *（VGA 400kbps ✓ … 1080p 2073kbps ✓ … 4K 5000kbps ✓）。
 *
 * ⚠️ **而三档配的帧率是"档次越低、帧率越高"** ✗✓（`video_qos.rs:468-476` ✓）：
 * ```
 * >= BR_BEST      ⇒ min 8  / normal 16
 * >= BR_BALANCED  ⇒ min 10 / normal 20
 * 否则            ⇒ min 12 / normal 24      ← 最省的那一档帧率最高
 * ```
 * **⇒ 他们省钱的方式是"每帧更小"，不是"帧更少"** ✓✓ ——
 * **这正是"画质可以差，但不卡"** ✓。
 *
 * ## ⚠️ 但【我们的机制】必须和它不一样 ✗✓
 *
 * **我们的画面与输入是两条独立通道** ✓（`/screen` 走帧 ✓、`/ws` 走输入 ✓）——
 * ⇒ **弱网下，大帧会把输入报文堵住** ✓ ⇒ **"操作发不过去"的根因是【单帧太大】** ✓，
 * 不是帧数太多 ✓。而我们是 **JPEG**（**没有码率目标** ✗）⇒ **降"每帧字节"只能靠
 * 分辨率 ＋ 画质** ✓。
 * ⇒ **所以"流畅"这一档 = 面积与画质一起降、帧数【不降甚至更高】** ✓✓ ——
 * **与 `BR_SPEED` 同一个道理** ✓（**降的是每帧的字节，不是帧数** ✓）。
 *
 * ⚠️ **三个杠杆的取值必须落在服务端认的范围内** ✗✓
 *（`Main.kt`：`maxWidth ∈ [160, 4096]` ✓、`maxFps ∈ [1, 30]` ✓、
 * `q ∈ {low, normal, high}` ✓）—— 见 [ScreenQualityLevel.levers] ✓。
 */
enum class ScreenQualityLevel {
    /** **原画**：不人为限制 ✓（原生分辨率、画质拉满、帧率够顺）。 */
    ORIGINAL,

    /** **省流**：省**总量** ✓（帧少、面积小、画质低 ⇒ 一小时用掉的流量最小）。 */
    THRIFTY,

    /** ⭐ **流畅**：省**每一帧** ✓（帧小 ⇒ 输入报文不被堵 ✓；帧还多 ⇒ 不卡 ✓）。 */
    SMOOTH,
    ;

    /**
     * **这一档给服务端的三个杠杆** ✓✓（纯数据 ✓，不含任何平台类型 ✓ ⇒ 它该待在这儿 ✓）。
     *
     * ⚠️ **取值有讲究** ✗✓：
     * · [ORIGINAL]：`maxWidth` 给 **1920** 而不是"原生" ✓ —— 服务端上限是 4096 ✓，
     *   但**一条手机流不该默认推 4K** ✗（那是"不人为限制"里最贵的那种理解 ✓）；
     * · [THRIFTY]：**帧率压到 1** ✓ —— 它就是"瞄一眼对面在干什么" ✓，
     *   而**每帧还会走一次完整的采集/编码/传输** ✓ ⇒ 帧数才是总量的大头 ✓；
     * · [SMOOTH]：**面积降到 800 宽、帧率【提到 10】** ✓✓ ——
     *   这是三档里唯一"帧率比默认更高"的 ✓，**因为要的正是"跟手"** ✓。
     */
    fun levers(): Levers = when (this) {
        ORIGINAL -> Levers(maxWidth = 1920, maxFps = 8, quality = "high")
        THRIFTY -> Levers(maxWidth = 640, maxFps = 1, quality = "low")
        SMOOTH -> Levers(maxWidth = 800, maxFps = 10, quality = "low")
    }

    /**
     * **传给原生/服务端的那个字符串** ✓✓（一处定义、三处引用 ✓，同 [ScreenFit.wire] 那条规矩 ✓）。
     *
     * ⚠️ **不许各处自己写字面量** ✗ —— 写歪一个字母的表现是**"某一档静默失效"** ✓（没有报错 ✓）。
     */
    fun wire(): String = when (this) {
        ORIGINAL -> "original"
        THRIFTY -> "thrifty"
        SMOOTH -> "smooth"
    }

    /** 给用户看的那两个字 ✓（**界面上的字只许从这儿来** ✗）。 */
    fun label(): String = when (this) {
        ORIGINAL -> "原画"
        THRIFTY -> "省流"
        SMOOTH -> "流畅"
    }

    companion object {
        /**
         * 从持久化的字符串还原 ✓。
         *
         * ⚠️ **认不出就当 [THRIFTY]** ✓（**保守方向** ✓）：老版本的 `screenThrift` 只存了一个
         * 布尔 ✓，**迁移过来正是"省流"** ✓；而"认不出就上原画"会让**老用户的流量悄悄涨** ✗。
         */
        fun fromWire(s: String): ScreenQualityLevel = when (s.trim().lowercase()) {
            "original" -> ORIGINAL
            "smooth" -> SMOOTH
            else -> THRIFTY
        }

        /** 老布尔偏好（`screenThrift` ✓）怎么迁移 ✓：`true` ⇒ 省流 ✓，`false` ⇒ **原画** ✓。 */
        fun fromLegacyThrift(thrift: Boolean): ScreenQualityLevel =
            if (thrift) THRIFTY else ORIGINAL
    }
}

/**
 * **一档画质的三个杠杆** ✓✓ ——
 * **名字与服务端 `params` 里的键逐字一致** ✓（`maxWidth` ✓ / `maxFps` ✓ / `q` 走 `quality(…)` ✓）。
 */
data class Levers(
    val maxWidth: Int,
    val maxFps: Int,
    /** `low` / `normal` / `high` ✓（服务端 `ScreenQuality.of` 认这三个 ✓，认不出按 normal ✓）。 */
    val quality: String,
)
