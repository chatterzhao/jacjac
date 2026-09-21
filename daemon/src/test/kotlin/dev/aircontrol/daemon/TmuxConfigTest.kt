package dev.aircontrol.daemon

import dev.aircontrol.daemon.setup.ShellConfig
import dev.aircontrol.daemon.terminal.TmuxConfig
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 把推荐设置安排进用户的 tmux 配置。
 *
 * ## 这组测试守的是「别把用户的配置搞坏」
 *
 * 用户的 tmux 配置是他自己写的，里面可能有几十行自己的设置。
 * 我们只该**多两行标记 + 一行 source**，其余一个字节不动 ——
 * 而且重复执行必须**完全不动**（幂等），否则每次跑都冒一个备份出来。
 */
class TmuxConfigTest {

    private fun tempHome(): Path = Files.createTempDirectory("airctl-tmuxcfg")

    /**
     * **幂等**：跑第二次不该改动任何东西、也不该产生备份。
     *
     * ⚠️ 这条是实测踩出来的：块末尾多带一个换行时，第二次跑会给文件**加一个空行**，
     * 于是内容"变了"、又生成一个备份 —— 每跑一次多一行、多一个备份文件。
     * 根因是 [ShellConfig.replaceOrAppendBlock] 的约定（块尾不带换行，它自己补），
     * 当时没对齐。
     */
    @Test
    fun `重复安排不会改动文件也不会产生备份`() {
        val home = tempHome()
        try {
            TmuxConfig.apply(home)
            val config = home.resolve(".tmux.conf")
            val first = Files.readString(config)

            val second = TmuxConfig.apply(home)

            assertEquals(first, Files.readString(config), "第二次跑不该改动文件内容")
            assertFalse(second.configChanged, "第二次跑不该报告「改动了」")
            assertFalse(
                Files.exists(ShellConfig.backupPathOf(config)),
                "内容没变就不该产生备份 —— 那会在用户家里堆垃圾",
            )
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    /**
     * 用户自己的配置**只多标记块**，其余原样保留。
     *
     * 这是最要紧的一条：用户那几十行设置一个字节都不能动。
     */
    @Test
    fun `用户原有的配置内容原样保留`() {
        val home = tempHome()
        try {
            val config = home.resolve(".tmux.conf")
            val mine = "# 我自己的设置\nset -g mouse on\nbind | split-window -h\n"
            Files.writeString(config, mine)

            TmuxConfig.apply(home)

            val after = Files.readString(config)
            assertTrue(after.startsWith(mine), "用户原有内容必须原样在开头：\n$after")
            assertTrue(after.contains(ShellConfig.MARK_BEGIN), "应追加了标记块")
            assertEquals(2, Regex("airctl managed").findAll(after).count(), "只该有一个块（两行标记）")
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    /** 设置文件写出来了，而且内容里有那几项关键设置。 */
    @Test
    fun `设置文件包含关键项`() {
        val home = tempHome()
        try {
            TmuxConfig.apply(home)
            val settings = Files.readString(TmuxConfig.settingsPath(home))
            for (key in listOf("mouse on", "history-limit", "escape-time", "mode-keys vi")) {
                assertTrue(settings.contains(key), "推荐设置里应该有 $key")
            }
            // ⚠️ 状态栏是**只给 AirControl 会话**关的，绝不能进全局设置 ——
            //    那会把用户自己的状态栏也关掉。
            assertFalse(
                Regex("""(?m)^\s*set\s+-g\s+status\s+off""").containsMatchIn(settings),
                "全局设置里**不许**关状态栏（那会关掉用户自己的状态栏）",
            )
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    /** 已经存在 `~/.config/tmux/tmux.conf` 时，接着用那个，不另起一个让用户困惑。 */
    @Test
    fun `优先用已存在的 XDG 配置`() {
        val home = tempHome()
        try {
            val xdg = home.resolve(".config/tmux/tmux.conf")
            Files.createDirectories(xdg.parent)
            Files.writeString(xdg, "set -g base-index 1\n")

            TmuxConfig.apply(home)

            assertTrue(Files.readString(xdg).contains(ShellConfig.MARK_BEGIN), "应写进已存在的 XDG 配置")
            assertFalse(Files.exists(home.resolve(".tmux.conf")), "不该另起一个 ~/.tmux.conf")
        } finally {
            home.toFile().deleteRecursively()
        }
    }

    /** 摘掉时只删标记块，用户自己的配置留着。 */
    @Test
    fun `移除只删标记块`() {
        val home = tempHome()
        try {
            val config = home.resolve(".tmux.conf")
            val mine = "set -g mouse on\n"
            Files.writeString(config, mine)
            TmuxConfig.apply(home)

            assertTrue(TmuxConfig.remove(home), "应该报告删除成功")
            assertEquals(mine, Files.readString(config), "摘掉后应恢复成用户原来的内容")
        } finally {
            home.toFile().deleteRecursively()
        }
    }
}
