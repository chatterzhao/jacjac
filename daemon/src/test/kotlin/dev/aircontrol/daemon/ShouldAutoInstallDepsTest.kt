package dev.aircontrol.daemon

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「启动时该不该自动装缺的三方件」的判据 ✓（2026-10-03 加 ✓）。
 *
 * ⚠️ **它钉的是"判断"，不是"启动路径真的没去装"** ✗✓ —— 后者要另写端到端用例 ✓
 *（现有测试跑同进程的 `DaemonServer` ✓，不走那条 CLI 启动路径 ✓）。别把这条当成全覆盖 ✓。
 */
class ShouldAutoInstallDepsTest {

    @Test
    fun `默认不装 —— 没设环境变量就是 false`() {
        assertFalse(shouldAutoInstallDeps(null), "没设 ⇒ **只提示不装** ✓（用户 2026-10-03 的要求 ✓）")
    }

    @Test
    fun `空串也不是开`() {
        assertFalse(shouldAutoInstallDeps(""), "空串 ⇒ 不装 ✓")
    }

    @Test
    fun `设成别的值不当成开`() {
        assertFalse(shouldAutoInstallDeps("0"))
        assertFalse(shouldAutoInstallDeps("true"), "**别拿「设了」当「开了」** ✗ —— 只认那一个字面量 ✓")
        assertFalse(shouldAutoInstallDeps("yes"))
        assertFalse(shouldAutoInstallDeps(" 1"), "带空格也不行 ✓（要显式、精确 ✓）")
    }

    @Test
    fun `只有显式的 1 才走旧行为`() {
        assertTrue(shouldAutoInstallDeps("1"), "显式要旧行为 ⇒ 装 ✓（调用点会打一行说明 ✓）")
    }
}
