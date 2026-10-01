package dev.aircontrol.daemon

import java.io.File
import java.nio.file.Files
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「命令能不能起来」这件事的确定性测试 ✓✓。
 *
 * 为什么值得单独立一份：这一处**曾经让 Windows 上整个"智能体列表"变空** ✗✓
 *（原来 shell out 到 `which` ✓ —— 而 Windows 没有那个命令 ✓），
 * 而它的失败是**静默**的 ✓（异常被吞 ✓、日志一个字不说 ✓）。
 *
 * 所有平台参数都是**注入**的 ✓ → 下面每一条在任何机器上都跑得了 ✓，
 * 包括"Windows 要试 `PATHEXT`"和"带扩展名不能再拼一次"这两条 ✓。
 */
class CommandLookupTest {

    private fun tmp(): File = Files.createTempDirectory("cmd-lookup").toFile().apply { deleteOnExit() }

    /**
     * ⭐⭐ **接线守卫**：`AgentProvider.available(::查找)` 这条链**必须**把本机能起来的 CLI 认出来 ✓✓。
     *
     * 为什么单独立一条 ✗✓：真机上"智能体列表永远是空的"那个 bug 就死在这条链上 ✓ ——
     * 查找那一环错了（`which` 在 Windows 上不存在 ✓），于是**列表空** ✓、
     * 而**没有任何一处报错** ✓。这条用**本机真实存在**的 java 当样本 ✓，
     * 所以它在任何平台上都该通过 ✓（java 一定在 ✓）。
     */
    @Test
    fun `目录里能起来的命令会被列出来（智能体列表那条链）`() {
        val spec = dev.aircontrol.daemon.integration.AgentSpec(
            command = JavaExecutable.path(),
            label = "本机的 java（当样本用 ✓）",
        )
        val available = dev.aircontrol.daemon.integration.AgentProvider(listOf(spec))
            .available { CommandLookup.exists(it) }
        assertEquals(
            listOf(spec.command),
            available.map { it.command },
            "本机 java 必须被认成「能起来」✓ —— 认不出来就说明查找那一环又回到"+"`which`"+"那条死路了 ✗",
        )
    }

    /** 绝对路径：**就地看** ✓，不扫 PATH ✓（测试夹具与 `--cwd` 那条路就是这么给的 ✓）。 */
    @Test
    fun `绝对路径就地找`() {
        val java = JavaExecutable.path()
        assertTrue(CommandLookup.exists(java, path = null, pathext = null, windows = false), "本机 java 应当找得到：$java")
        assertFalse(
            CommandLookup.exists(File(tmp(), "no-such-thing").absolutePath, path = null, pathext = null, windows = false),
            "不存在的绝对路径不该找得到 ✗",
        )
    }

    /** 裸名字：扫 `PATH` ✓。 */
    @Test
    fun `裸名字扫 PATH`() {
        val dir = tmp()
        val exe = File(dir, "mycmd").apply { writeText("#!/bin/sh\n") }
        assertTrue(CommandLookup.exists("mycmd", path = dir.absolutePath, pathext = null, windows = false), "PATH 里那个应当找到")
        assertFalse(CommandLookup.exists("mycmd", path = tmp().absolutePath, pathext = null, windows = false), "别的目录里没有就不该找到 ✗")
        assertTrue(exe.exists(), "前置条件：夹具文件真的建出来了")
    }

    /**
     * Windows：**没带扩展名要逐个 `PATHEXT` 试** ✓ ——
     * `claude` 在磁盘上叫 `claude.cmd` / `claude.exe` ✓，只按原名找永远找不到 ✓。
     */
    @Test
    fun `Windows 上裸名字要试 PATHEXT`() {
        val dir = tmp()
        File(dir, "claude.cmd").writeText("@echo off\n")
        assertTrue(
            CommandLookup.exists("claude", path = dir.absolutePath, pathext = ".COM;.EXE;.BAT;.CMD", windows = true),
            "claude → claude.cmd 必须找得到 ✓",
        )
        // 大小写不该有影响 ✓（PATHEXT 大写、磁盘上小写是很常见的组合 ✓）
        assertTrue(
            CommandLookup.exists("claude", path = dir.absolutePath, pathext = ".CMD", windows = true),
            "扩展名大小写不该有影响 ✓",
        )
        // 反过来：POSIX 语义下**不该**去拼后缀 ✓（否则会在 Linux 上误判 ✓）
        assertFalse(
            CommandLookup.exists("claude", path = dir.absolutePath, pathext = ".CMD", windows = false),
            "非 Windows 不该拼 PATHEXT ✗",
        )
    }

    /**
     * ⚠️ **名字已经带扩展名时，不能再拼一次** ✗✓ —— 这是本项目另一次实测的账 ✓：
     * 无条件拼后缀会把 `powershell.exe` 拼成 `powershell.exe.EXE` ✓ → 永远找不到 ✓ →
     * Windows 上**静默掉到 `cmd.exe`** ✓（而 cmd 不读 PowerShell profile ✓，别名机制全废 ✓）。
     */
    @Test
    fun `Windows 上带扩展名不再拼 PATHEXT`() {
        val dir = tmp()
        File(dir, "powershell.exe").writeText("(fake)\n")
        assertTrue(
            CommandLookup.exists("powershell.exe", path = dir.absolutePath, pathext = ".EXE", windows = true),
            "带扩展名就该按原名找 ✓（拼成 .exe.EXE 就永远找不到 ✗）",
        )
    }

    /** 空名字 / 空 PATH 都不该崩 ✓，也不该说"找到了" ✗。 */
    @Test
    fun `空输入不崩也不算找到`() {
        assertFalse(CommandLookup.exists("", path = "/usr/bin", pathext = null, windows = false))
        assertNull(CommandLookup.find("claude", path = null, pathext = null, windows = false), "PATH 都没有就只能是 null ✓")
        assertNull(CommandLookup.find("claude", path = "   ", pathext = null, windows = false))
    }

    /**
     * ⭐ **回归守卫**：这条守的正是真机上那个 bug ✓✓ ——
     * 「绝对路径 + Windows + `PATHEXT`」三件事凑在一起时，**必须**找得到 ✓。
     * （原来那条路 `which <绝对路径>` 在 Windows 上恒为 false ✓ → 智能体列表全空 ✗。）
     */
    @Test
    fun `绝对路径在 Windows 语义下也要找得到（真机那个 bug 的回归）`() {
        assumeTrue(TestTools.isWindows, "这条守的是 **Windows 语义**（拿本机绝对路径套 Windows 的 PATHEXT 去找）—— 本机不是 Windows，验不了 ⇒ 跳过 ✓")
        val java = JavaExecutable.path()
        assertTrue(
            CommandLookup.exists(java, path = "C:\\Windows;C:\\Windows\\System32", pathext = ".COM;.EXE;.BAT;.CMD", windows = true),
            "绝对路径不能受 PATH / PATHEXT 影响 ✓：$java",
        )
        assertEquals(java, CommandLookup.find(java, path = null, pathext = null, windows = true))
    }

    /**
     * ⭐⭐ **真机回归**（2026-09-26 踩到 ✓）：`.exe` **必须**排在任何垫片前面 ✓✓。
     *
     * 现场 ✗：从 PowerShell 里起的Server服务端，`PATHEXT` 里**末尾带 `.PS1`** ✓
     *（PowerShell 会往里塞 ✓）。而磁盘上 `codex` 同时有 `codex.cmd` 与 `codex.ps1` ✓ ——
     * 不管命中哪个 ✓，`ProcessBuilder` **都起不来** ✗（抛"不是有效的 Win32 应用程序" ✓）→
     * 手机上点「Codex」时**一个进程都起不来** ✓，日志里只有一句"打开 -> codex" ✗✓。
     */
    @Test
    fun `Windows 上 exe 排在垫片前面`() {
        assumeTrue(TestTools.isWindows, "这条守的是 **Windows 语义**（`.exe` 要排在 `.cmd`/`.ps1` 垫片前面）—— 本机不是 Windows，验不了 ⇒ 跳过 ✓")
        val dir = tmp()
        File(dir, "codex.cmd").writeText("@echo off\n")
        File(dir, "codex.ps1").writeText("# fake\n")
        File(dir, "codex.exe").writeText("(fake)\n")
        assertEquals(
            File(dir, "codex.exe").absolutePath,
            CommandLookup.find("codex", path = dir.absolutePath, pathext = ".PS1;.CMD;.EXE", windows = true),
            "三种都在时，`.exe` 才是唯一能直接被 CreateProcess 起的 ✓",
        )
    }

    /**
     * ⭐⭐ **真机回归**：`.cmd` / `.bat` / `.ps1` 这三种**都要包进解释器** ✓✓。
     *
     * 这条守的是"找到了 ≠ 起得来" ✗✓：Scoop / npm 装的 CLI 全是这种垫片 ✓，
     * 不包解释器的话 `ProcessBuilder` 直接抛 ✓。
     */
    @Test
    fun `Windows 上垫片要被包进解释器`() {
        assumeTrue(TestTools.isWindows, "这条守的是 **Windows 语义**（`.cmd`/`.bat`/`.ps1` 垫片要包进解释器）—— 本机不是 Windows，验不了 ⇒ 跳过 ✓")
        assertEquals(
            listOf("cmd.exe", "/c", "C:\\x\\codex.cmd", "app-server"),
            CommandLookup.toSpawnCommand("C:\\x\\codex.cmd", listOf("app-server")),
        )
        assertEquals(
            listOf("cmd.exe", "/c", "C:\\x\\codex.bat"),
            CommandLookup.toSpawnCommand("C:\\x\\codex.bat"),
        )
        assertEquals(
            listOf("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "C:\\x\\opencode.ps1", "--version"),
            CommandLookup.toSpawnCommand("C:\\x\\opencode.ps1", listOf("--version")),
        )
        // `.exe` 原样 ✓（别再套一层 shell ✗：那会把参数里的引号/空格重新解释一遍 ✓）
        assertEquals(
            listOf("C:\\x\\claude.exe", "-p"),
            CommandLookup.toSpawnCommand("C:\\x\\claude.exe", listOf("-p")),
        )
    }
}
