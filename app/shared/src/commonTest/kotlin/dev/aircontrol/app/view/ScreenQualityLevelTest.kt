package dev.aircontrol.app.view

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **画质三档** ✓✓（2026-10-01 加 ✓ —— 用户提的，参考实现里正好也是三档 ✓）。
 *
 * ## 守的是什么 ✗✓
 *
 * 三档各自往服务端发**三个杠杆**（`maxWidth` ✓ / `maxFps` ✓ / `q` ✓）——
 * 而**服务端会夹** ✓（`Main.kt`：`maxWidth ∈ [160, 4096]` ✓、`maxFps ∈ [1, 30]` ✓、
 * `q ∈ {low, normal, high}` ✓）。
 * ⚠️ **夹掉的表现是"静默失效"** ✗✓：比如 `maxFps` 写 60 ⇒ 被夹成 30 ✓，
 * **而界面上还写着"流畅"** ✓ —— **用户以为开了、其实没生效** ✗。
 * ⇒ 这个文件把"三档都必须落在范围内"钉成可执行的 ✓。
 *
 * ⚠️ **而"流畅 ≠ 省流"这条也要钉住** ✗✓：两者 `maxWidth` 与 `q` 可以相同 ✓，
 * **但帧率必须【反过来】** ✓（省流最低 ✓、流畅最高 ✓）——
 * **这正是用户那句"画质可以差，但不卡"** ✓，也是参考实现 `BR_SPEED` 的道理 ✓
 *（**省的是每帧的字节，不是帧数** ✓）。
 */
class ScreenQualityLevelTest {

    /** 服务端的夹取范围 ✓（与 `Main.kt` 逐字一致 ✓ —— 改了那边这里要跟着改 ✓）。 */
    private val widthRange = 160..4096
    private val fpsRange = 1..30
    private val qualityWires = setOf("low", "normal", "high")

    @Test
    fun `三档的杠杆都落在服务端认的范围内`() {
        for (level in ScreenQualityLevel.entries) {
            val l = level.levers()
            assertTrue(
                l.maxWidth in widthRange,
                "${level.label()} 的 maxWidth=${l.maxWidth} 越界 ⇒ 服务端会夹掉 ⇒ 静默失效 ✗",
            )
            assertTrue(
                l.maxFps in fpsRange,
                "${level.label()} 的 maxFps=${l.maxFps} 越界 ⇒ 服务端会夹掉 ⇒ 静默失效 ✗",
            )
            assertTrue(
                l.quality in qualityWires,
                "${level.label()} 的 q=\"${l.quality}\" 服务端认不出 ⇒ 按 normal 走 ⇒ 与界面说的不符 ✗",
            )
        }
    }

    /** ⭐ **流畅的帧率必须【高于】省流** ✓✓ —— 这条就是"不卡"的可执行形式 ✓。 */
    @Test
    fun `流畅的帧率高于省流`() {
        val smooth = ScreenQualityLevel.SMOOTH.levers()
        val thrifty = ScreenQualityLevel.THRIFTY.levers()
        assertTrue(
            smooth.maxFps > thrifty.maxFps,
            "流畅 ${smooth.maxFps}fps 不比省流 ${thrifty.maxFps}fps 高 ⇒ " +
                "\"画质可以差但不卡\"就落不了地 ✗（参考实现里最省那档帧率也是最高的 ✓）",
        )
        assertTrue(
            smooth.maxWidth <= 1280,
            "流畅的 maxWidth=${smooth.maxWidth} 太大 ⇒ 每帧字节降不下来 ⇒ 弱网下堵住输入 ✗",
        )
    }

    /** **原画 = 不人为限制** ✓：三档里分辨率与画质都是最高的 ✓。 */
    @Test
    fun `原画是三档里最不限制的`() {
        val o = ScreenQualityLevel.ORIGINAL.levers()
        for (other in ScreenQualityLevel.entries.filter { it != ScreenQualityLevel.ORIGINAL }) {
            assertTrue(o.maxWidth >= other.levers().maxWidth, "原画的分辨率不该比 ${other.label()} 低 ✗")
        }
        assertEquals("high", o.quality, "原画就该是 high ✓（0.92，服务端 ScreenQuality 里最高那档 ✓）")
    }

    /** **省流 = 省总量** ✓：帧率最低 ✓（每帧都要走一次完整的采集/编码/传输 ✓）。 */
    @Test
    fun `省流是三档里帧率最低的`() {
        val t = ScreenQualityLevel.THRIFTY.levers()
        for (other in ScreenQualityLevel.entries) {
            assertTrue(
                t.maxFps <= other.levers().maxFps,
                "省流的帧率不该比 ${other.label()} 高 ✗（它省的就是总量 ✓）",
            )
        }
    }

    @Test
    fun `线格式往返一致`() {
        for (level in ScreenQualityLevel.entries) {
            assertEquals(level, ScreenQualityLevel.fromWire(level.wire()), "${level.label()} 往返之后变了 ✗")
        }
        assertEquals("original", ScreenQualityLevel.ORIGINAL.wire())
        assertEquals("thrifty", ScreenQualityLevel.THRIFTY.wire())
        assertEquals("smooth", ScreenQualityLevel.SMOOTH.wire())
    }

    /** **界面上的字只许从 `label()` 来** ✓（三档的字都在 ✓，而且是用户说的那三个词 ✓）。 */
    @Test
    fun `界面用词就是原画省流流畅`() {
        assertEquals("原画", ScreenQualityLevel.ORIGINAL.label())
        assertEquals("省流", ScreenQualityLevel.THRIFTY.label())
        assertEquals("流畅", ScreenQualityLevel.SMOOTH.label())
    }

    /**
     * ⚠️ **老偏好迁移** ✗✓：老版本只存了一个布尔（`screenThrift` ✓）。
     * `true` ⇒ **省流** ✓；`false` ⇒ **原画** ✓（**不是省流** ✗ ——
     * 那会让老用户"什么都没动、画质却掉了" ✓）。
     */
    @Test
    fun `老布尔偏好迁移`() {
        assertEquals(ScreenQualityLevel.THRIFTY, ScreenQualityLevel.fromLegacyThrift(true))
        assertEquals(ScreenQualityLevel.ORIGINAL, ScreenQualityLevel.fromLegacyThrift(false))
    }

    /** ⚠️ **认不出的值当省流** ✓（保守方向 ✓：老用户流量不会悄悄涨 ✗）。 */
    @Test
    fun `认不出当省流`() {
        assertEquals(ScreenQualityLevel.THRIFTY, ScreenQualityLevel.fromWire(""))
        assertEquals(ScreenQualityLevel.THRIFTY, ScreenQualityLevel.fromWire("nonsense"))
        assertEquals(ScreenQualityLevel.SMOOTH, ScreenQualityLevel.fromWire("  SMOOTH  "))
    }
}
