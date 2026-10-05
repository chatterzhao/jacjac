package dev.aircontrol.daemon.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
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
    fun `角标：不知道是问号，不是 0`() {
        // 用户要的是"0 代表没有"，那得是【真 0】；读不到就是"不知道"。
        assertEquals("● ?", StatusFloater.badgeText(null))
        assertEquals("● 0", StatusFloater.badgeText(0))
        assertEquals("● 3", StatusFloater.badgeText(3))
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
