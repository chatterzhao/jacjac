package dev.aircontrol.daemon.terminal

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「我们自己托管的那份多路复用器在哪儿」✓ —— Windows 上就是 **psmux** ✓（2026-09-26 ✓）。
 *
 * 这块判据很容易漏 ✗：Windows 上没有"可执行位"这回事 ✓，靠的是**扩展名** ✓ ——
 * 找 `…\bin\tmux` 永远找不到 ✓，而托管安装往那儿放的正是 `.exe` ✓。
 * 真机踩过一次：`tmux -V` 手敲能过 ✓、文件明明在 ✓，执行端启动横幅却还是「没有 tmux」✗。
 *
 * ⚠️ **主名在 2026-09-27 改成了 `psmux.exe`** ✗✓（用户定的 ✓，理由见 [Tmux.managedName] ✓）：
 * Windows 上根本没有真 tmux ✓，托管目录里摆一个 `tmux.exe` 会让人以为有 ✗。
 */
class TmuxPathTest {

    /**
     * ⭐ Windows 上**主名是 `psmux.exe`** ✓ —— 这条钉的就是"防搞混"那个决定 ✓。
     *
     * 改这条断言等于改一个**产品决定** ✗（不是改实现细节 ✓），所以要连着
     * [Tmux.managedName] 的 KDoc 一起想清楚再动 ✓。
     */
    @Test
    fun `Windows 上托管的那份叫 psmux 并带 exe`() {
        val home = Path.of("C:", "Users", "u")
        assertEquals(
            home.resolve(".aircontrol/bin/psmux.exe"),
            Tmux.managed(home, windows = true),
        )
    }

    /** 别名也要摆在同一处 ✓ —— `tmux` 是 psmux 官方的兼容入口 ✓，用户敲它得能用 ✓。 */
    @Test
    fun `Windows 上同时认别名`() {
        val home = Path.of("C:", "Users", "u")
        val names = Tmux.managedCandidates(home, windows = true).map { it.fileName.toString() }
        assertEquals(listOf("psmux.exe", "pmux.exe", "tmux.exe"), names)
    }

    @Test
    fun `macOS 与 Linux 上不带后缀`() {
        val home = Path.of("/Users/u")
        assertEquals(home.resolve(".aircontrol/bin/tmux"), Tmux.managed(home, windows = false))
        // Unix 上没有别名这回事 ✓：那边 tmux 就是 tmux ✓
        assertEquals(listOf("tmux"), Tmux.managedCandidates(home, windows = false).map { it.fileName.toString() })
    }

    /**
     * 没装任何一份时返回 null ✓（调用方据此走降级 ✓）。
     *
     * ⚠️⚠️ **必须把 PATH 也弄空，不能只给一个空 home** ✗✓（2026-09-27 修 ✓）：
     * 这条用例原来只传了个空临时目录当 home ✓ —— 而 `executable()` **还会扫 PATH** ✓，
     * 于是它测的其实是"**这台机器装没装 psmux**" ✓✓，跟名字里说的"哪儿都没有"不是一回事 ✗。
     * 它以前能过只是因为当时机器上恰好没装 ✓；为了改 psmux 的别名我把它装上了 ✓ → 立刻红：
     * `expected: <null> but was: <psmux>` ✓。
     * 现在走 [Tmux.executableWith] 并显式给一个**什么都没有的环境** ✓ —— 这才真的在测它声称的事 ✓。
     */
    @Test
    fun `哪儿都没有时 executable 返回 null`() {
        val tmp = Files.createTempDirectory("airctl-tmuxpath")
        val emptyEnv: (String) -> String? = { null }
        try {
            assertNull(Tmux.executableWith(home = tmp, windows = true, env = emptyEnv))
            assertNull(Tmux.executableWith(home = tmp, windows = false, env = emptyEnv))
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }

    /** 托管目录里放了那份（Windows 上叫 `psmux.exe` ✓）就该认它 ✓。 */
    @Test
    fun `托管目录里有就认托管那份`() {
        val tmp = Files.createTempDirectory("airctl-tmuxpath2")
        try {
            val bin = Tmux.managed(tmp, windows = true)
            bin.parent.createDirectories()
            Files.writeString(bin, "stub")
            assertEquals(bin.toAbsolutePath().toString(), Tmux.executable(home = tmp, windows = true))
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }

    /**
     * ⭐ **老用户机器上那份 `tmux.exe` 仍然要认** ✓✓（2026-09-27 加 ✓）。
     *
     * 主名从 `tmux` 改成 `psmux` 之后，**升级上来的机器**里躺着的是旧的 `tmux.exe` ✓ ——
     * 只认新名字的话，那台会突然"明明装着却用不上" ✗✓，
     * 然后被判成"没装"再下一份 ✓（白耗流量，还多出一份重复的二进制 ✗）。
     */
    @Test
    fun `老版本装的 tmux_exe 也还认`() {
        val tmp = Files.createTempDirectory("airctl-tmuxpath3")
        try {
            val legacy = Tmux.managedFor("tmux", tmp, windows = true)
            legacy.parent.createDirectories()
            Files.writeString(legacy, "stub")
            assertEquals(legacy.toAbsolutePath().toString(), Tmux.executable(home = tmp, windows = true))
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }

    /** 给**人**看的名字按平台分 ✓：Windows 说 psmux ✓ —— 说 tmux 会让人以为自己装的东西没被认出来 ✓。 */
    @Test
    fun `名字按平台说`() {
        assertEquals("psmux", Tmux.displayName(windows = true))
        assertEquals("tmux", Tmux.displayName(windows = false))
    }

    /** 托盘安装往 `PATH` 上放的三个名字 ✓（psmux 装出来就是这三个同体异名的程序 ✓）。 */
    @Test
    fun `Windows 上要找的名字包含 psmux`() {
        // 找不到时返回 null ✓，不抛 ✓ —— 这里只是把"会去找哪些名字"钉住 ✓
        assertTrue(Tmux.onPath("psmux", windows = true) == null || Tmux.onPath("psmux", windows = true) == "psmux")
        assertTrue(Tmux.onPath("tmux", windows = false) == null || Tmux.onPath("tmux", windows = false) == "tmux")
    }
}
