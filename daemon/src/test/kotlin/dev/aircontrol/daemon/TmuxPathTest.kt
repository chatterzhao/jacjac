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
 * 找 `…\bin\tmux` 永远找不到 ✓，而托管安装往那儿放的正是 `tmux.exe` ✓。
 * 真机踩过一次：`tmux -V` 手敲能过 ✓、文件明明在 ✓，执行端启动横幅却还是「没有 tmux」✗。
 */
class TmuxPathTest {

    @Test
    fun `Windows 上托管的那份要带 exe`() {
        val home = Path.of("C:", "Users", "u")
        assertEquals(
            home.resolve(".aircontrol/bin/tmux.exe"),
            Tmux.managed(home, windows = true),
        )
    }

    @Test
    fun `macOS 与 Linux 上不带后缀`() {
        val home = Path.of("/Users/u")
        assertEquals(home.resolve(".aircontrol/bin/tmux"), Tmux.managed(home, windows = false))
    }

    /** 没装任何一份时返回 null ✓（调用方据此走降级 ✓）。 */
    @Test
    fun `哪儿都没有时 executable 返回 null`() {
        val tmp = Files.createTempDirectory("airctl-tmuxpath")
        try {
            // ⚠️ `extraDirs = emptyList()` **不能省** ✗✓（2026-09-26 加，macOS 上实测 ✓）：
            // 默认会补查 `/opt/homebrew/bin` 等**这台机器上真实存在的**位置 ✓ ——
            // 于是"空环境"里也能翻出一个真 tmux ✗，这条断言就永远红 ✓。
            // 传空表才是真的"哪儿都没有"✓。
            // ⚠️ **`path = null` 也不能省** ✗✓（2026-09-26 加，macOS 上实测 ✓）：
            // 查的是**跑测试那个进程的 PATH** ✓ —— 而那**就是这台机器的 PATH** ✓，
            // 机器上装了 tmux 就一定找得到 ✗ ⇒ 这条断言会变成
            // "**只在一台没装 tmux 的机器上才绿**"✗（实测：Mac 上装了 ⇒ 必红 ✓）。
            assertNull(Tmux.executable(home = tmp, windows = true, extraDirs = emptyList(), path = null))
            assertNull(Tmux.executable(home = tmp, windows = false, extraDirs = emptyList(), path = null))
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }

    /** 托管目录里放了那份（Windows 上叫 `tmux.exe` ✓）就该认它 ✓。 */
    @Test
    fun `托管目录里有就认托管那份`() {
        val tmp = Files.createTempDirectory("airctl-tmuxpath2")
        try {
            val bin = Tmux.managed(tmp, windows = true)
            bin.parent.createDirectories()
            Files.writeString(bin, "stub")
            // ⚠️ **必须给可执行位** ✗✓（2026-09-26 加，macOS 上实测 ✓）：
            // `executable()` 会问 `Files.isExecutable` ✓ —— 而 `Files.writeString` **不给 +x** ✗，
            // 于是托管那份被跳过 ✓ → 走到 PATH/补查去 ✓。
            // Windows 上没有"可执行位"这回事 ✓，所以这条**只在 Unix 上才露** ✓。
            bin.toFile().setExecutable(true)
            val got = Tmux.executable(home = tmp, windows = true, extraDirs = emptyList(), path = null)
            assertEquals(bin.toAbsolutePath().toString(), got)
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
        //
        // ⚠️⚠️ **这里【不能【钉"返回值等于那个名字"** ✗✓（2026-09-26 改，模拟器上实测 ✓）：
        // 原来两个断言写的都是 `… == null || … == "psmux"` ✓ —— 而 `onPath` 返回的是
        // **解析出来的实际路径** ✓（`/opt/homebrew/bin/tmux` 这种 ✓），**不是裸名字** ✗。
        // 那个写法**恰好把"返回裸名字"这个 bug 钉成了"正确行为"** ✗✓ ——
        // 而裸名字正是"装了却说没有"的根因 ✓（见 `Tmux.onPath` 里的长注释 ✓）。
        // ⇒ 判据改成：**找不到就是 null ✓；找到了，路径的【文件名】必须是那个名字（含 .exe ✓）** ✓。
        fun looksLike(p: String?, name: String): Boolean =
            p != null &&
                (p.endsWith("/$name") || p.endsWith("\\$name") ||
                    p.endsWith("/$name.exe") || p.endsWith("\\$name.exe"))

        val psmux = Tmux.onPath("psmux", windows = true)
        assertTrue(psmux == null || looksLike(psmux, "psmux"), "找 psmux 却拿到：$psmux")
        val tmux = Tmux.onPath("tmux", windows = false)
        assertTrue(tmux == null || looksLike(tmux, "tmux"), "找 tmux 却拿到：$tmux")
    }
}
