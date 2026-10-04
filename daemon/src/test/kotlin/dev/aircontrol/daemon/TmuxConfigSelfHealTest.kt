package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.TmuxConfig
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * **tmux 配置的自愈** ✓✓（2026-10-03 加 ✓ —— 由一次真实故障驱动 ✓）。
 *
 * 实测：用户 `~/.config/tmux/tmux.conf` 里有产品插的块 ✓，而
 * `~/.aircontrol/tmux.conf` **不在** ✗ ⇒ tmux 每次启动报 `No such file or directory` ✓。
 * ⇒ [TmuxConfig.ensureApplied] 负责"缺了就补" ✓，这里钉住它的三条性质 ✓。
 *
 * ⚠️ 全程用**临时目录**当 home ✓ —— 碰不到真实家目录 ✓✓（本仓那条：测试不许写用户的 `~` ✓）。
 */
class TmuxConfigSelfHealTest {

    @Test
    fun `都好好的——什么都不做（幂等）`() {
        val home = Files.createTempDirectory("ac-heal-ok")
        TmuxConfig.apply(home)                                  // 先配好 ✓
        val before = Files.readString(TmuxConfig.settingsPath(home))
        assertNull(TmuxConfig.ensureApplied(home), "都好 ⇒ 该返回 null（什么都不做）✓")
        assertEquals(before, Files.readString(TmuxConfig.settingsPath(home)), "内容不该被改 ✓")
    }

    @Test
    fun `★ 设置文件被删了——自己补回来（真实故障的形状）`() {
        val home = Files.createTempDirectory("ac-heal-gone")
        TmuxConfig.apply(home)
        val settings = TmuxConfig.settingsPath(home)
        val body = Files.readString(settings)

        Files.delete(settings)                                   // ★ 模拟那次真实故障 ✓
        assertTrue(!Files.exists(settings), "前提：文件确实没了 ✓")

        val r = TmuxConfig.ensureApplied(home)
        assertNotNull(r, "缺了就该补 ⇒ 返回非 null ✓")
        assertTrue(Files.isRegularFile(settings), "★ 文件该被补回来 ✓")
        assertEquals(body, Files.readString(settings), "补回来的内容该和原来一样 ✓")
    }

    @Test
    fun `块被删了——也补回来，且不重复插`() {
        val home = Files.createTempDirectory("ac-heal-block")
        TmuxConfig.apply(home)
        val config = TmuxConfig.targetConfig(home)
        Files.writeString(config, "set -g mouse on\n")            // 把块抹掉 ✓

        assertNotNull(TmuxConfig.ensureApplied(home), "块没了也该补 ✓")
        val text = Files.readString(config)
        assertEquals(
            1,
            Regex("source-file ~/\\.aircontrol/tmux\\.conf").findAll(text).count(),
            "★ 只该有一处引用（不许重复插）✓；实际：\n$text",
        )
        assertNull(TmuxConfig.ensureApplied(home), "补完就稳定了 ⇒ 再问一次该是 null ✓")
    }
}
