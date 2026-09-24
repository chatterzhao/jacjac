package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.InputStateFile
import dev.aircontrol.daemon.desktop.InputStateFile.InputState
import dev.aircontrol.daemon.desktop.PermissionWatch
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 能力位落档 + 「权限给齐就重启」的判据 ✓。
 *
 * 这两件事以前都长在**窗口**里 ✗ —— 窗口不开就没发生 ✓（用户的原话："我明明授权了，它还是不干活" ✗）。
 */
class InputStateFileTest {

    private val both = InputState(true, "可以点击", true, "可以打字", "x-apple.systempreferences:abc")
    private val none = InputState(false, "缺屏幕录制", false, "缺辅助功能", null)

    @Test
    fun `能力位能往返，理由和设置页链接都在`() {
        val text = InputStateFile.render(both)
        assertEquals(both, InputStateFile.parse(text), "往返必须逐字段相同：$text")
        assertTrue(text.contains("x-apple.systempreferences:abc"), "「去开权限」要跳的那一页必须带上 ✓")
    }

    /** ★ 没有设置页链接时**不要编一个** ✗（编错的链接会把用户送到无关页面 ✓）。 */
    @Test
    fun `没有设置页链接就不写那一行`() {
        val text = InputStateFile.render(none)
        assertFalse(text.contains("settings"), "不该凭空出现 settings 行：$text")
        assertNull(InputStateFile.parse(text)?.settingsUrl, "读回来也该是 null ✓")
    }

    @Test
    fun `坏文件当作不知道（别猜能力位）`() {
        assertNull(InputStateFile.parse(""), "空")
        assertNull(InputStateFile.parse("click\tok\t能点"), "缺 text 行 → 不知道 ✓")
        assertNull(InputStateFile.parse("text\tno\t缺辅助功能"), "缺 click 行 → 不知道 ✓")
        assertNull(InputStateFile.parse("随便写的"), "完全不是这个格式 ✓")
    }

    @Test
    fun `写文件会建目录；读不存在的文件是 null`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "ac-input-state-${System.nanoTime()}")
        val f = File(dir, InputStateFile.FILE_NAME)
        assertNull(InputStateFile.read(f))
        InputStateFile.write(f, none)
        assertEquals(none, InputStateFile.read(f))
        dir.deleteRecursively()
    }

    /** ★ 三个条件缺一不可（每一条都对应一种真实误判 ✓）。 */
    @Test
    fun `权限给齐才重启，且只重启一次`() {
        assertFalse(
            PermissionWatch.shouldRestart(initialAllOk = true, alreadyRestarted = false, allOkNow = true),
            "启动时就全好 → 不该重启 ✗（无谓重启会断掉正在用的连接 ✓）",
        )
        assertTrue(
            PermissionWatch.shouldRestart(initialAllOk = false, alreadyRestarted = false, allOkNow = true),
            "启动时缺权限、现在齐了 → 重启 ✓（这正是用户要的那一次 ✓）",
        )
        assertFalse(
            PermissionWatch.shouldRestart(initialAllOk = false, alreadyRestarted = true, allOkNow = true),
            "已经重启过 → 不许再重启 ✗（否则死循环 ✓）",
        )
        assertFalse(
            PermissionWatch.shouldRestart(initialAllOk = false, alreadyRestarted = false, allOkNow = false),
            "还没齐 → 不重启 ✓（等用户去授权 ✓）",
        )
    }
}
