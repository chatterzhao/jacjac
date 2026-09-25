package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.HostInput
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **钉住那个假阳性** ✓✓（2026-09-25 加）。
 *
 * 注入自检的第一版把判定写成"**离目标多近**" ✓，位移只有 1 像素 ✓ → 没动也判成动了 ✗✓。
 * 这几个用例就是那一处的护栏 ✓：**判据必须是"离起点走了多远"** ✓。
 */
class InjectionMovedTest {

    @Test
    fun `没动就是没动 —— 哪怕离目标只有 1 像素`() {
        // 这正是当初那次假阳性 ✓：挪 1 像素、判定"离目标 < 2" → 错判成"动了" ✗
        assertFalse(
            HostInput.injectionMoved(473.0, 282.0, 473.0, 282.0, delta = 1.0),
            "一步都没走，delta=1 也必须是 false（当初就是这儿错的）",
        )
    }

    @Test
    fun `真的挪到了就算动（向右）`() {
        assertTrue(HostInput.injectionMoved(473.0, 282.0, 478.0, 282.0, delta = 5.0))
    }

    @Test
    fun `真的挪到了也算动（向左 —— 靠边时的兜底分支）`() {
        assertTrue(HostInput.injectionMoved(473.0, 282.0, 468.0, 282.0, delta = 5.0))
    }

    @Test
    fun `没挪够不算动`() {
        // 期望 5 像素，实际只走了 3 —— 那是"半动"，不能算成功 ✓
        assertFalse(HostInput.injectionMoved(473.0, 282.0, 476.0, 282.0, delta = 5.0))
    }

    @Test
    fun `纵向挪动也算（任一轴即可）`() {
        assertTrue(HostInput.injectionMoved(473.0, 282.0, 473.0, 288.0, delta = 5.0))
    }

    @Test
    fun `delta 不合法时一律不算动`() {
        assertFalse(HostInput.injectionMoved(473.0, 282.0, 999.0, 282.0, delta = 0.0))
        assertFalse(HostInput.injectionMoved(473.0, 282.0, 999.0, 282.0, delta = -5.0))
    }
}
