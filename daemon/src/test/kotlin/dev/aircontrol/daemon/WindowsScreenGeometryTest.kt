package dev.aircontrol.daemon

import com.sun.jna.Memory
import dev.aircontrol.daemon.input.WindowsHostInput
import dev.aircontrol.daemon.screen.ALPHA_OPAQUE
import dev.aircontrol.daemon.screen.WindowsScreen
import dev.aircontrol.daemon.screen.dibToArgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import dev.aircontrol.daemon.input.MOUSEEVENTF_ABSOLUTE
import dev.aircontrol.daemon.input.MOUSE_ABSOLUTE_FLAGS

/**
 * Windows 桌面几何：**采集与注入必须用同一套坐标** ✓✓（2026-09-26 加）。
 *
 * ## 为什么这些判据值钱
 *
 * 采集侧与注入侧原来**各自**只问 `GetSystemMetrics(SM_CXSCREEN/SM_CYSCREEN)` ✗ ——
 * 而那两个数回答的是**主显示器**，不是"用户能看到并点到的整块桌面" ✓。
 * 它错起来的样子全是最难查的一类 ✗：**不报错、日志正常、帧照流** ✓。
 *
 * | 错法 | 用户看到 | 为什么查不出来 |
 * |---|---|---|
 * | 采集只抓主屏 | 第二块屏**永远不显示** | 帧照流、尺寸也对 ✓ |
 * | 注入不带 `VIRTUALDESK` | 第二块屏上**点哪都不对** | `SendInput` 返回**满额** ✓ |
 * | 两边各改一半 | 画面与点击**整体错位** | 两边各自"算出来了坐标" ✓ |
 *
 * 本机是**单屏 1366×768** ✓ —— 真造不出多屏 ✓，所以判据只能是**确定性的**：
 * 把"显示器拓扑"直接喂给纯函数 ✓。这比"在唯一那台机器上看着像对的"强 ✓
 *（也正是 `WindowsHostInputTest` 里那条"结构尺寸"判据的同一套思路 ✓）。
 */
class WindowsScreenGeometryTest {

    /** 单屏 1366×768、主屏在原点 —— 本机的真实读数 ✓。 */
    private fun singleScreen(index: Int): Int = when (index) {
        WindowsScreen.SM_CXSCREEN -> 1366
        WindowsScreen.SM_CYSCREEN -> 768
        WindowsScreen.SM_XVIRTUALSCREEN, WindowsScreen.SM_YVIRTUALSCREEN -> 0
        WindowsScreen.SM_CXVIRTUALSCREEN -> 1366
        WindowsScreen.SM_CYVIRTUALSCREEN -> 768
        else -> 0
    }

    /**
     * 双屏：主屏 1920×1080 在 `(0,0)` ✓、第二块 1280×1024 在它**左边** ✓
     * → 虚拟桌面 `x = -1280` ✓、宽 `3200` ✓。
     *
     * 取"在左边"是故意的 ✓：**负原点**是最容易写错的那种 ✗
     *（把 `x` 当成 0 会让整个坐标系偏掉一整块屏 ✓，而单屏上完全看不出来 ✗）。
     */
    private fun dualScreenSecondaryLeft(index: Int): Int = when (index) {
        WindowsScreen.SM_CXSCREEN -> 1920
        WindowsScreen.SM_CYSCREEN -> 1080
        WindowsScreen.SM_XVIRTUALSCREEN -> -1280
        WindowsScreen.SM_YVIRTUALSCREEN -> 0
        WindowsScreen.SM_CXVIRTUALSCREEN -> 3200
        WindowsScreen.SM_CYVIRTUALSCREEN -> 1080
        else -> 0
    }

    @Test
    fun `单屏时虚拟桌面就等于主显示器`() {
        assertEquals(WindowsScreen.Bounds(0, 0, 1366, 768), WindowsScreen.boundsOf(::singleScreen))
    }

    @Test
    fun `双屏时取并集，原点允许是负数`() {
        val b = WindowsScreen.boundsOf(::dualScreenSecondaryLeft)
        assertEquals(-1280, b.x, "主屏左边那块屏 → 原点是负的 ✓（写成 0 就整体偏一块屏 ✗）")
        assertEquals(0, b.y)
        assertEquals(3200, b.width, "1280 + 1920 ✓")
        assertEquals(1080, b.height)
    }

    /**
     * ⚠️ **虚拟桌面问不到时必须退回主显示器** —— 这条守的是"整块屏幕消失" ✗。
     *
     * 老系统 / 指标读取失败时 `SM_CXVIRTUALSCREEN` 给 0 ✓ —— 那时若直接采信，
     * 画面尺寸就是 `0x0` → `TileDiffer` 判"帧大小不符" → **整条流黑掉** ✗✓
     *（`ScaleRgbTest` 里那个 `640x416 vs 1280x832` 就是同一个形状 ✓）。
     */
    @Test
    fun `虚拟桌面读数为 0 时退回主显示器`() {
        val b = WindowsScreen.boundsOf { index ->
            when (index) {
                WindowsScreen.SM_CXSCREEN -> 1920
                WindowsScreen.SM_CYSCREEN -> 1080
                else -> 0            // 虚拟桌面那几项全问不到 ✓
            }
        }
        assertEquals(WindowsScreen.Bounds(0, 0, 1920, 1080), b)
        assertTrue(!b.isEmpty, "退回之后必须仍是一块可用矩形 ✓（否则屏幕会整块消失 ✗）")
    }

    /** 什么都问不到 → 空矩形 ✓，让上层去报"没有可用的桌面会话" ✓（而不是给一块黑还说好着呢 ✗）。 */
    @Test
    fun `完全问不到时是空矩形`() {
        assertTrue(WindowsScreen.boundsOf { 0 }.isEmpty)
    }

    // ── 归一化坐标：采集与注入的"共同语言" ──────────────────────────────────

    /**
     * ⭐ **画面与虚拟桌面是同一块矩形 → 归一化就是"原样乘 65535"** ✓✓。
     *
     * 这条同时也是**单屏行为不变的证据** ✓：改动前后算出来的数**逐位相同** ✓
     * —— 所以那次多屏修复对单屏机器（含本项目的真机验证环境）是零风险的 ✓。
     */
    @Test
    fun `画面与虚拟桌面同尺寸时归一化就是乘 65535`() {
        val values = listOf(0.0, 0.001, 0.25, 0.5, 0.6164, 0.75, 0.999, 1.0)
        for (n in values) {
            val old = (n.coerceIn(0.0, 1.0) * 65535.0).toInt().coerceIn(0, 65535)
            // 单屏：origin = 0、extent = 1366、virtual = 1366
            assertEquals(
                old,
                WindowsScreen.toVirtualNormalized(n, origin = 0, extent = 1366, virtualExtent = 1366),
                "n=$n：单屏上必须与旧算法逐位相同 ✓（否则本机行为会变 ✗）",
            )
            // 多屏（副屏在主屏左边 → 负原点 ✓）：比例不变 ✓，因为两块矩形是同一个 ✓
            assertEquals(
                old,
                WindowsScreen.toVirtualNormalized(n, origin = -1280, extent = 3200, virtualExtent = 3200),
                "n=$n：负原点**不该**改变结果 ✓ —— 画面就是整块虚拟桌面 ✓",
            )
        }
    }

    /**
     * ⚠️ **画面宽 ≠ 虚拟桌面宽 = 采集侧取错了源矩形** ✗ —— 那时坐标没有意义 ✓，
     * 所以只夹到端点 ✓（宁可不出数，也别"点一个地方、光标跑到另一块屏" ✓）。
     */
    @Test
    fun `画面宽与虚拟桌面宽不一致时夹到端点而不乱算`() {
        assertEquals(0, WindowsScreen.toVirtualNormalized(0.2, origin = 0, extent = 1920, virtualExtent = 3200))
        assertEquals(65535, WindowsScreen.toVirtualNormalized(0.8, origin = 0, extent = 1920, virtualExtent = 3200))
    }

    /**
     * ⭐⭐ **`MOUSEEVENTF_VIRTUALDESK` 必须在每一次绝对坐标注入里** ✓✓ ——
     * **这才是让多屏点得中的那一件事** ✓（上面的归一化本身不做任何原点换算 ✓）。
     *
     * 这条守的是一个**我自己记反了的 API 语义** ✗✓（所以格外值得钉住 ✓）：
     * 我原以为"不带该标志时 `0..65535` 本身就覆盖整个虚拟桌面" ✗ ——
     * 微软 `MOUSEINPUT` 文档写着的是**反的** ✓：
     *
     * > *"In a multimonitor system, the coordinates map to the primary monitor."*
     * > *"If MOUSEEVENTF_VIRTUALDESK is specified, the coordinates map to the entire virtual desktop."*
     *
     * 少了这个位，多屏机器上第二块屏的点击会被**挤回主屏** ✗，
     * 而 `SendInput` **照样返回满额** ✓、日志一切正常 ✓（最难查的那种 ✓）。
     * 这个错误**不可能靠跑一遍发现**（本机是单屏 ✓），所以只能在这里钉住 ✓。
     */
    @Test
    fun `绝对坐标注入必须带 VIRTUALDESK 与 ABSOLUTE 两个位`() {
        val flags = MOUSE_ABSOLUTE_FLAGS
        assertTrue(
            flags and WindowsScreen.MOUSEEVENTF_ABSOLUTE != 0,
            "少了 MOUSEEVENTF_ABSOLUTE：dx/dy 会被当成**相对位移** ✗（光标会一路飘走 ✓）",
        )
        assertTrue(
            flags and WindowsScreen.MOUSEEVENTF_VIRTUALDESK != 0,
            "少了 MOUSEEVENTF_VIRTUALDESK：多屏机器上坐标只覆盖**主显示器** ✗ —— " +
                "第二块屏点哪都不对，而 SendInput 不会报错 ✓",
        )
        // 这两个常量本身的取值也钉一下（写错一位就全错，而值本身在文档里是死的 ✓）
        assertEquals(0x8000, WindowsScreen.MOUSEEVENTF_ABSOLUTE)
        assertEquals(0x4000, WindowsScreen.MOUSEEVENTF_VIRTUALDESK)
    }

    /** 越界与坏输入夹住而不抛 ✓（Client客户端有点小偏差不该让整次操作出错 ✓）。 */
    @Test
    fun `越界与坏输入都被夹住`() {
        assertEquals(0, WindowsScreen.toVirtualNormalized(-5.0, 0, 100, 100))
        assertEquals(65535, WindowsScreen.toVirtualNormalized(9.9, 0, 100, 100))
        assertEquals(0, WindowsScreen.toVirtualNormalized(Double.NaN, 0, 100, 100), "NaN 不该变成天文数字 ✓")
        assertEquals(0, WindowsScreen.toVirtualNormalized(0.5, 0, 100, 0), "虚拟宽为 0 时不出数 ✓")
    }

    // ── GDI 的 BGRA → ARGB ─────────────────────────────────────────────────

    /**
     * ⭐ **批量转换必须与"逐字节"那条老路逐位相同** ✓✓，而且 **alpha 必须补成不透明** ✓。
     *
     * 新写法（整块读 `Int` + 一次 OR ✓）依赖**本机小端** ✓；而**漏掉那次
     * `or 0xFF000000` 会让画面整块发黑** ✗ —— 两件事都"看上去没问题" ✓，
     * 只有断言盯得住 ✓。
     *
     * 真机量到的收益（见 [dibToArgb] 的注释 ✓）：**17.4 ms/帧 → 2.8 ms/帧** ✓。
     */
    @Test
    fun `批量转 ARGB 与逐字节结果逐位相同，且 alpha 是不透明的`() {
        // GDI 给的 DIB 里 alpha 通常是 0 ✓（这正是"漏了 OR 就发黑"的原因 ✓）
        val pixels = intArrayOf(
            0x00112233, 0x00FFFFFF, 0x00000000, 0x00A1B2C3,
        )
        val mem = Memory(pixels.size.toLong() * 4)
        val buf = java.nio.ByteBuffer.allocate(pixels.size * 4).order(java.nio.ByteOrder.nativeOrder())
        for (px in pixels) buf.putInt(px)
        mem.write(0, buf.array(), 0, buf.array().size)

        val dst = IntArray(pixels.size)
        dibToArgb(mem, dst, pixels.size)

        for (i in pixels.indices) {
            val b = pixels[i] and 0xFF
            val g = (pixels[i] shr 8) and 0xFF
            val r = (pixels[i] shr 16) and 0xFF
            val oldStyle = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            assertEquals(oldStyle, dst[i], "像素 $i：批量转换必须与逐字节逐位相同 ✓")
            assertEquals(ALPHA_OPAQUE, dst[i] and ALPHA_OPAQUE, "alpha 必须补齐为不透明 ✓（漏了画面会整块发黑 ✗）")
        }
    }

    /** 只转换前 `count` 个 ✓（复用数组时不能越界写到别的帧上 ✓）。 */
    @Test
    fun `只写前 count 个像素`() {
        val mem = Memory(4L * 3)
        mem.write(0, byteArrayOf(1, 2, 3, 0, 4, 5, 6, 0, 7, 8, 9, 0), 0, 12)
        val dst = IntArray(3) { 0x7F7F7F7F }
        dibToArgb(mem, dst, count = 2)
        assertEquals(0x7F7F7F7F, dst[2], "第 3 个像素不该被碰 ✓")
    }

    /** 目标数组太小要**明确报错** ✓ —— 静默截断会让画面下半截留着上一帧的残影 ✗。 */
    @Test
    fun `目标数组太小时明确报错`() {
        val thrown = runCatching { dibToArgb(Memory(16), IntArray(2), count = 5) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException, "应当抛 IllegalArgumentException，实际：$thrown")
    }
}
