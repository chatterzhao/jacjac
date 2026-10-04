package dev.aircontrol.daemon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * **静止降频**的判据 ✓（2026-10-03 加 ✓✓）。
 *
 * 为什么要它 ✗：这一条是**实测驱动**的 ✓ —— `ScreenSmoke` 量出
 * 「每帧 ~100ms 而载荷只有几 KB」⇒ ★代价在"抓那一帧"✗ ⇒
 * 屏幕一动不动时按 5fps 抓就是白烧 ✓（5 × 100ms ≈ 半个核 ✓）。
 *
 * ⚠️ 为什么抽成纯函数 ✗：原来的算法**长在推送循环里** ✗，
 * 而那个循环要么连真客户端、要么起模拟器才跑得到 ✓ ⇒ **验不动** ✗。
 * 抽出来之后这一条**秒级可跑** ✓✓（本仓那条：判据要落在你真改的那一处 ✓）。
 */
class IdleBackoffTest {

    private val base = 200L               // = 1000 / 5fps ✓
    private val after = 5_000L            // = IDLE_BACKOFF_AFTER_MS ✓
    private val factor = 4L               // = IDLE_BACKOFF_FACTOR ✓

    @Test
    fun `画面一直在变——间隔不许放大（不许变迟钝）`() {
        assertEquals(base, idleBackoffInterval(base, idleMs = 0), "刚变过 ⇒ 原速 ✓")
        assertEquals(base, idleBackoffInterval(base, idleMs = 1_000), "才 1 秒 ⇒ 原速 ✓")
    }

    @Test
    fun `刚好到阈值——还不放大（边界取"大于"）`() {
        assertEquals(base, idleBackoffInterval(base, idleMs = after), "等于阈值不算超过 ✓")
    }

    @Test
    fun `静止超过阈值——间隔放大到 1 - 4`() {
        assertEquals(base * factor, idleBackoffInterval(base, idleMs = after + 1), "刚过阈值 ✓")
        assertEquals(base * factor, idleBackoffInterval(base, idleMs = 60_000), "静止一分钟 ✓")
    }

    @Test
    fun `★ 放大之后，抓帧频率确实降到 1 - 4`() {
        val idle = idleBackoffInterval(base, idleMs = 30_000)
        val fpsBefore = 1000.0 / base
        val fpsAfter = 1000.0 / idle
        assertTrue(
            fpsAfter < fpsBefore / 3,
            "应该明显变慢：$fpsBefore fps ⇒ $fpsAfter fps（实测每帧 ~100ms，这里省的是大头 ✓）",
        )
    }

    @Test
    fun `一变就回原速——这正是"不迟钝"的根据`() {
        // 静止很久 ⇒ 降频了 ✓
        assertEquals(base * factor, idleBackoffInterval(base, idleMs = 60_000))
        // 下一刻画面变了 ⇒ idleMs 归零 ⇒ 立刻回原速 ✓
        assertEquals(base, idleBackoffInterval(base, idleMs = 0))
    }
}
