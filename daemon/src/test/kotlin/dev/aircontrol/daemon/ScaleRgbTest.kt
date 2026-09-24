package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.scaleRgb
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * 采集帧按请求尺寸缩放 ✓✓（2026-09-25 加，为一个真 bug）。
 *
 * 那个 bug 的样子（真机日志 ✓）：省流量模式参数写着 `640x416` ✓，实际帧却是 **1280×832** ✗
 * （`SCScreenshotManager` 不理会 `SCStreamConfiguration` 的宽高 ✓）→
 * `TileDiffer` 判"帧大小 **1064960** 与 **640x416** 不符" ✗ → 连续失败 3 次 → **整条流黑掉** ✓。
 *
 * **AWT 那条后端早就会缩放** ✓，所以只有原生这条坏 ✗ —— "两个后端行为不一致"就是线索 ✓。
 * 这里把缩放本身钉住 ✓：尺寸对得上、取样位置对得上、退化输入不炸 ✓。
 */
class ScaleRgbTest {

    @Test
    fun `把屏幕原尺寸缩到省流量尺寸之后，长度必须等于承诺的尺寸`() {
        val src = IntArray(1280 * 832) { it or 0xFF000000.toInt() }
        val out = scaleRgb(src, 1280, 832, 640, 416)
        assertEquals(640 * 416, out.size, "长度必须正好是 640x416 ✓（bug 就是这里对不上 ✓）")
    }

    @Test
    fun `尺寸一样时原样返回，不白拷一份`() {
        val src = IntArray(16) { it }
        val out = scaleRgb(src, 4, 4, 4, 4)
        assertContentEquals(src, out, "同尺寸应原样返回 ✓")
    }

    @Test
    fun `最近邻取样点算得对`() {
        // 2x2 → 1x1：取左上 ✓（sx = 0*2/1 = 0 ✓）
        val src = intArrayOf(1, 2, 3, 4)
        assertContentEquals(intArrayOf(1), scaleRgb(src, 2, 2, 1, 1), "2x2→1x1 取左上 ✓")
        // 4x1 → 2x1：取 x=0 与 x=2 ✓
        val row = intArrayOf(10, 11, 12, 13)
        assertContentEquals(intArrayOf(10, 12), scaleRgb(row, 4, 1, 2, 1), "4x1→2x1 隔一个取 ✓")
        // 放大：1x2 → 1x4（每一行都取得到，且不越界 ✓）
        val col = intArrayOf(7, 8)
        assertContentEquals(intArrayOf(7, 7, 8, 8), scaleRgb(col, 1, 2, 1, 4), "1x2→1x4 会重复取样 ✓")
    }

    @Test
    fun `退化的尺寸不炸，也不乱改`() {
        val src = intArrayOf(1, 2, 3, 4)
        assertContentEquals(src, scaleRgb(src, 2, 2, 0, 2), "目标宽 0 = 不做 ✓")
        assertContentEquals(src, scaleRgb(src, 0, 0, 2, 2), "源为 0 = 不做 ✓")
    }
}
