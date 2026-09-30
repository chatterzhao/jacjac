package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.Rect
import dev.aircontrol.daemon.screen.TileDiffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * 变化检测是像素通道省带宽的核心（ADR-10 §5），
 * 逻辑全在内存里，不碰屏幕也不碰 AWT——**无头环境下必须能跑**。
 */
class TileDifferTest {

    private val w = 32
    private val h = 16
    private val tile = 8 // → 4 列 × 2 行

    private fun blank() = IntArray(w * h) { 0xFF000000.toInt() }

    /** 把一个矩形区域涂成 [color]。 */
    private fun IntArray.paint(r: Rect, color: Int) = apply {
        for (y in r.y until r.y + r.h) {
            for (x in r.x until r.x + r.w) this[y * w + x] = color
        }
    }

    @Test
    fun `首帧返回整屏一个矩形`() {
        val differ = TileDiffer(w, h, tile)
        assertEquals(listOf(Rect(0, 0, w, h)), differ.diff(blank()))
        assertTrue(differ.lastWasFull, "首帧必须标记为整屏，Client客户端据此重建画布")
    }

    @Test
    fun `整帧相同返回空——无变化就不发帧`() {
        val differ = TileDiffer(w, h, tile)
        differ.diff(blank())
        assertEquals(emptyList(), differ.diff(blank()))
        assertEquals(emptyList(), differ.diff(blank()))
    }

    @Test
    fun `只改一个块就只报一个块`() {
        val differ = TileDiffer(w, h, tile)
        differ.diff(blank())
        val next = blank().paint(Rect(9, 2, 3, 3), 0xFFFFFFFF.toInt()) // 落在 (8,0) 这一块内
        assertEquals(listOf(Rect(8, 0, 8, 8)), differ.diff(next))
    }

    @Test
    fun `横向相邻的块合并成一个矩形`() {
        val differ = TileDiffer(w, h, tile)
        differ.diff(blank())
        val next = blank()
            .paint(Rect(9, 1, 2, 2), 0xFFFFFFFF.toInt()) // 块 (1,0)
            .paint(Rect(17, 1, 2, 2), 0xFFFFFFFF.toInt()) // 块 (2,0)
        assertEquals(listOf(Rect(8, 0, 16, 8)), differ.diff(next))
    }

    @Test
    fun `纵向相邻的块也向下扩展`() {
        val differ = TileDiffer(w, h, tile)
        differ.diff(blank())
        val next = blank()
            .paint(Rect(8, 1, 8, 1), 0xFFFFFFFF.toInt()) // 整条块 (1,0)
            .paint(Rect(8, 9, 8, 1), 0xFFFFFFFF.toInt()) // 整条块 (1,1)
        assertEquals(listOf(Rect(8, 0, 8, h)), differ.diff(next))
    }

    @Test
    fun `非整块尺寸会被裁到帧边界`() {
        val odd = TileDiffer(20, 10, 8) // → 3 列 × 2 行，最后一行/列是残块
        odd.diff(IntArray(20 * 10))
        val next = IntArray(20 * 10).also { it[9 * 20 + 19] = 1 } // 右下角残块
        val rects = odd.diff(next)
        assertEquals(1, rects.size)
        val r = rects.single()
        assertEquals(16, r.x)
        assertEquals(8, r.y)
        assertEquals(4, r.w, "残块宽度必须裁到 20-16")
        assertEquals(2, r.h, "残块高度必须裁到 10-8")
    }

    @Test
    fun `reset 之后下一帧重新整屏`() {
        val differ = TileDiffer(w, h, tile)
        differ.diff(blank())
        differ.diff(blank().paint(Rect(0, 0, 2, 2), 1))
        differ.reset()
        val again = differ.diff(blank())
        assertEquals(listOf(Rect(0, 0, w, h)), again)
        assertTrue(differ.lastWasFull)
    }

    @Test
    fun `尺寸不符直接拒绝，不静默出错`() {
        val differ = TileDiffer(w, h, tile)
        assertFailsWith<IllegalArgumentException> { differ.diff(IntArray(w * h + 1)) }
    }
}
