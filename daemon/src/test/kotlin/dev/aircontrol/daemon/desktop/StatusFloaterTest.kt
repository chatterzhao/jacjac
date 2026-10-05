package dev.aircontrol.daemon.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotEquals

/**
 * 浮窗那两个**纯函数** ✓（状态图标 / 状态文字）。
 *
 * ⚠️ **为什么值得单测** ✗✓：它们是**用户一眼看到的那两句话** ✓ ——
 * 而"服务在跑却显示已停止"这种错**编译期一句话都不会说** ✗（本仓在别处栽过同族 ✓）。
 * 这里钉两条：
 *  ① 两个状态**必须给出不同的东西** ✓（不然图标/文字就成了摆设 ✓）；
 *  ② 文字就是用户点名的那两句 ✓（改字要**故意**改这里 ✓，不能悄悄漂 ✓）。
 */
class StatusFloaterTest {

    @Test
    fun `在跑和停了这个两个状态必须一眼分得开`() {
        assertNotEquals(
            StatusFloater.statusIconText(true),
            StatusFloater.statusIconText(false),
            "两个状态的图标不能一样 —— 一样就等于没有状态",
        )
        assertNotEquals(
            StatusFloater.statusLabel(true),
            StatusFloater.statusLabel(false),
            "两个状态的文字不能一样",
        )
    }

    @Test
    fun `文字就是用户点名的那两句`() {
        // 用户原话：「服务已停止 / 服务运行中」（2026-10-05）
        assertEquals("服务运行中", StatusFloater.statusLabel(true))
        assertEquals("服务已停止", StatusFloater.statusLabel(false))
    }

    @Test
    fun `图标用几何形状而不是 emoji`() {
        // 本仓那条"零 emoji"是硬规矩（各平台字形差异大）。▶ 与 ⏸ 都是几何符号 ✓。
        assertEquals("\u25B6", StatusFloater.statusIconText(true))   // ▶
        assertEquals("\u23F8", StatusFloater.statusIconText(false))  // ⏸
    }

    @Test
    fun `角标：不知道要说"未知"，不是 0`() {
        // 用户要的是"0 代表没有"，那得是【真 0】；读不到就是"不知道"。
        assertEquals("● 客户端数未知", StatusFloater.badgeText(null))
        assertEquals("● 0 个客户端", StatusFloater.badgeText(0))
        assertEquals("● 3 个客户端", StatusFloater.badgeText(3))
    }

    @Test
    fun `角标要说清是什么的个数`() {
        // ⚠️ 这一条钉的是**我自己看图看出来的那个问题** ✓（2026-10-05 ✓）：
        //   原来只有「● 0」✗ ⇒ 盯着它读不出"这是几个什么" ✓ ——
        //   而浮窗上**只有这一个数字** ✓，它不说清就没有别的线索 ✓。
        listOf(null, 0, 1, 42).forEach { n ->
            val s = StatusFloater.badgeText(n)
            assertTrue(s.contains("客户端"), "「$s」没说清是什么的个数 ✗")
        }
    }

    // ── 拖动 / 自动靠边（2026-10-05 加，用户点名：「自动靠边」）──────────────

    @Test
    fun `贴边：按窗口中心在哪半边决定贴左还是贴右`() {
        // 屏幕 0..1000，窗口宽 100，边距 24 ⇒ 左边贴 24、右边贴 1000-100-24=876
        assertEquals(24, StatusFloater.dockX(left = true, winWidth = 100, scrX = 0, scrWidth = 1000))
        assertEquals(876, StatusFloater.dockX(left = false, winWidth = 100, scrX = 0, scrWidth = 1000))
        // 多显示器：屏幕起点不是 0 时也要对（偏 500）
        assertEquals(524, StatusFloater.dockX(left = true, winWidth = 100, scrX = 500, scrWidth = 1000))
    }

    @Test
    fun `y 会被夹在可用区里 —— 拖出屏幕就再也抓不回来了`() {
        // 可用区 y 0..800，窗高 52，边距 24 ⇒ 合法范围 24..724
        assertEquals(24, StatusFloater.clampY(-999, 52, 0, 800))
        assertEquals(724, StatusFloater.clampY(99999, 52, 0, 800))
        assertEquals(300, StatusFloater.clampY(300, 52, 0, 800))
        // 可用区比窗口还矮 ⇒ 退化成"贴在顶上"，而不是算出个负数
        assertEquals(24, StatusFloater.clampY(500, 900, 0, 800))
    }

    @Test
    fun `停靠位置存得下、读得回`() {
        val home = java.nio.file.Files.createTempDirectory("floater-pos")
        try {
            assertEquals(null, StatusFloater.readDock(home), "没存过就该是 null")
            StatusFloater.writeDock(home, left = true, y = 321)
            assertEquals(true to 321, StatusFloater.readDock(home))
            StatusFloater.writeDock(home, left = false, y = 7)
            assertEquals(false to 7, StatusFloater.readDock(home))
            // 坏文件 ⇒ 当没存过（绝不许因为它起不来）
            home.resolve(StatusFloater.POS_FILE_NAME).toFile().writeText("垃圾")
            assertEquals(null, StatusFloater.readDock(home))
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    @Test
    fun `它不再拿服务当自己的生死判据`() {
        // ⚠️ 这一条钉的是【行为反转】本身 ✓（2026-10-05 用户纠正 ✓）：
        //   旧行为是"服务连续 N 次不在 ⇒ 浮窗自己退出" ✗
        //   新行为是"服务没了只是状态变成已停止" ✓
        // ⇒ 所以 shouldGiveUp 的语义现在是"**服务与桌面都没有**连续 N 次" ✓。
        assertEquals(false, StatusFloater.shouldGiveUp(0))
        assertEquals(false, StatusFloater.shouldGiveUp(1))
        assertEquals(false, StatusFloater.shouldGiveUp(StatusFloater.GIVE_UP_AFTER_TICKS - 1))
        assertEquals(true, StatusFloater.shouldGiveUp(StatusFloater.GIVE_UP_AFTER_TICKS))
    }
}
