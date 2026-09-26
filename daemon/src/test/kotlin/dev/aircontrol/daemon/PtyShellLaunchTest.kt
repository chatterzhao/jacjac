package dev.aircontrol.daemon

import dev.aircontrol.daemon.terminal.PtySession
import dev.aircontrol.daemon.terminal.TmuxSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 无 tmux 时的降级 shell 该**怎么起**。
 *
 * ## 这组测试守的是什么
 *
 * 原来是 `listOf(defaultShell(), "-l")`，而 `defaultShell()` 是
 * `System.getenv("SHELL") ?: "/bin/sh"`。两个问题叠在一起，
 * 结果是**降级路径在 Windows 上必然起不来**：
 *
 * 1. Windows 上没有 `SHELL`（那是 POSIX 的约定，Windows 用 `ComSpec`），
 *    于是退到 `/bin/sh` —— 一个 Windows 上不存在的路径。
 * 2. `-l` 是 POSIX 登录 shell 的参数，**PowerShell 和 cmd 都不认**。
 *
 * 而 Windows 又**必然**走这条降级路 —— 那边根本没有 tmux
 * （实测 `where tmux` → 找不到）。所以这条路上的 bug 等于「Windows 上终端完全不可用」。
 *
 * ## 为什么参数要能注入
 *
 * 跑测试的机器是 macOS，起不了真的 Windows 进程。把 `windows` / `env` / `onPath`
 * 三个开关暴露出来，才能在**任意平台**上把两条分支都断言到。
 */
class PtyShellLaunchTest {

    // ── Windows ──────────────────────────────────────────────────────────────

    /**
     * 装了 pwsh（PowerShell 7）就用它。
     *
     * ⚠️ 这条不只是"版本偏好"：**快速启动的别名是写进 PowerShell profile 的**，
     * 而 pwsh 7 和 Windows PowerShell 5.1 的 profile **是两个不同的文件**
     * （`Documents/PowerShell/` 对 `Documents/WindowsPowerShell/`）。
     * 探测顺序和写配置的顺序不一致，就会出现「配置写进了 7、启动的却是 5.1」——
     * 别名不在，用户点了快速启动**什么也不会发生，而且完全不报错**。
     *
     * 见 [dev.aircontrol.daemon.setup.ShellConfig] 的 profile 候选表。
     */
    @Test
    fun `Windows 上装了 pwsh 就优先用 pwsh`() {
        val cmd = PtySession.defaultShellCommand(
            windows = true,
            env = { null },
            onPath = { it == "pwsh" },
        )
        // ⚠️ 不再断言"整个列表相等" ✗ —— 那样一改参数就只会红一下 ✓，看不出**为什么**要这些参数 ✓。
        // 这里断言的是**判据本身**：必须带上"把控制台顶成 UTF-8"那几句 ✓（见 utf8ShellArgs 的注释 ✓）。
        assertEquals("pwsh", cmd.first(), "还是得先选对 shell ✓")
        assertTrue(cmd.any { it.contains("chcp.com 65001") }, "缺了 chcp.com 65001：中文 Windows 上终端是 cp936 ✗。实际：$cmd")
        assertTrue(cmd.any { it.contains("[Console]::OutputEncoding") && it.contains("[Console]::InputEncoding") },
            "缺了 [Console]::*Encoding：chcp 只管控制台，管不了 PowerShell 自己 ✓。实际：$cmd")
    }

    /** 没装 pwsh 就退到 Windows PowerShell 5.1——Win10+ 必带，在 PATH 上。 */
    @Test
    fun `Windows 上没有 pwsh 时退到 powershell`() {
        val cmd = PtySession.defaultShellCommand(
            windows = true,
            env = { null },
            onPath = { it == "powershell.exe" },
        )
        assertEquals("powershell.exe", cmd.first())
        assertTrue(cmd.any { it.contains("chcp.com 65001") }, "5.1 这条同样要设代码页 ✓。实际：$cmd")
    }

    /** 两个 PowerShell 都没有才用 cmd——保底，一定存在。优先用 `ComSpec` 指的那个。 */
    @Test
    fun `两个 PowerShell 都没有时退到 ComSpec`() {
        val cmd = PtySession.defaultShellCommand(
            windows = true,
            env = { if (it == "ComSpec") "C:\\Windows\\System32\\cmd.exe" else null },
            onPath = { false },
        )
        assertEquals("C:\\Windows\\System32\\cmd.exe", cmd.first())
        // cmd 走的是 `/K chcp 65001` ✓ —— 和 PowerShell 那条**不是**同一组参数 ✓（别串了 ✓）
        assertTrue(cmd.contains("/K"), "cmd 要用 /K（跑完命令别退出 ✓）。实际：$cmd")
        assertTrue(cmd.any { it.contains("chcp 65001") }, "cmd 这条同样要设代码页 ✓。实际：$cmd")
    }

    /** 连 `ComSpec` 都读不到（环境被清洗过）也不能返回空——硬编码 cmd.exe。 */
    @Test
    fun `ComSpec 也没有时兜底 cmd_exe`() {
        val cmd = PtySession.defaultShellCommand(
            windows = true,
            env = { null },
            onPath = { false },
        )
        assertEquals("cmd.exe", cmd.first())
        assertTrue(cmd.any { it.contains("chcp 65001") }, "兜底也要设代码页 ✓。实际：$cmd")
    }

    /**
     * **回归：Windows 上绝不能带 `-l`。**
     *
     * PowerShell 会把 `-l` 当成未知参数直接报错退出；cmd 更糟——
     * 它没有统一的参数约定，行为取决于具体版本。总之起了个不能用的东西。
     */
    @Test
    fun `Windows 上不能给 shell 传 POSIX 的 -l`() {
        for (onPath in listOf<((String) -> Boolean)>(
            { true },
            { it == "powershell.exe" },
            { false },
        )) {
            val cmd = PtySession.defaultShellCommand(windows = true, env = { null }, onPath = onPath)
            assertFalse(
                cmd.contains("-l"),
                "Windows 上不能带 -l（PowerShell/cmd 都不认）：$cmd",
            )
        }
    }

    /**
     * **回归：Windows 上不能读 `SHELL`。**
     *
     * 这条不是假想——**Git Bash / MSYS / Cygwin 会把 `SHELL` 设成 `/usr/bin/bash`**，
     * 那是 MSYS 自己虚拟出的路径，Windows 原生进程根本起不来。
     * 老代码 `SHELL ?: "/bin/sh"` 会原样用它，然后在 Windows 上必然失败。
     */
    @Test
    fun `Windows 上不能听 SHELL 的`() {
        val cmd = PtySession.defaultShellCommand(
            windows = true,
            // 模拟 Git Bash 设的 SHELL
            env = { if (it == "SHELL") "/usr/bin/bash" else null },
            onPath = { false },
        )
        assertFalse(
            cmd.any { it.contains("bash", ignoreCase = true) },
            "Windows 上不能把 MSYS 的 SHELL 当可执行文件：$cmd",
        )
        // ⚠️ 判据要写**本意**（"别把 POSIX 的路径当可执行文件" ✓），别写成"任何以 / 开头" ✗ ——
        // 2026-09-24 给 cmd 加上 `/K chcp 65001 >NUL` 之后，`/K` 就被这条误伤了 ✓：
        // 它是 cmd 的**开关**，不是路径 ✓。误伤的代价是"改对了却红" ✓，会让人去改对的代码 ✗。
        assertFalse(
            cmd.any { it.startsWith("/bin/") || it.startsWith("/usr/") || it.startsWith("/opt/") },
            "Windows 上不该出现 POSIX 的绝对路径：$cmd",
        )
        assertTrue(cmd.contains("/K"), "cmd 的 /K 要保留（刚才误判的正是它 ✓）：$cmd")
    }

    // ── POSIX ────────────────────────────────────────────────────────────────

    /** POSIX 上就该听 `SHELL` 的——那是用户的登录 shell，读他的 `.zshrc` / `.bash_profile`。 */
    @Test
    fun `POSIX 上用 SHELL 指定的登录 shell`() {
        val cmd = PtySession.defaultShellCommand(
            windows = false,
            env = { if (it == "SHELL") "/bin/zsh" else null },
            onPath = { false },
        )
        assertEquals(listOf("/bin/zsh", "-l"), cmd)
    }

    /** `SHELL` 没设或只有空白时退到 `/bin/sh`——POSIX 保证它在。 */
    @Test
    fun `POSIX 上没有 SHELL 时退到 bin sh`() {
        assertEquals(
            listOf("/bin/sh", "-l"),
            PtySession.defaultShellCommand(windows = false, env = { null }, onPath = { false }),
        )
        assertEquals(
            listOf("/bin/sh", "-l"),
            PtySession.defaultShellCommand(
                windows = false,
                env = { if (it == "SHELL") "   " else null },
                onPath = { false },
            ),
        )
    }

    /** POSIX 上 `-l` 必须在——不按登录 shell 起就读不到用户 PATH 里的东西。 */
    @Test
    fun `POSIX 上必须带 -l`() {
        val cmd = PtySession.defaultShellCommand(windows = false, env = { null }, onPath = { false })
        assertEquals("-l", cmd.last(), "POSIX 登录 shell 应带 -l：$cmd")
    }

    // ── PATH / PATHEXT 查找 ──────────────────────────────────────────────────
    //
    // 这一组守的是一个**静默失效**的 bug：找错了 shell 不报错，只是别名没了。

    private fun withTempBin(files: List<String>, block: (String) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("airctl-onpath").toFile()
        try {
            files.forEach { java.io.File(dir, it).createNewFile() }
            block(dir.absolutePath)
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * **回归：名字本身已经带扩展名时，不能再拼一次 `PATHEXT`。**
     *
     * 实测踩到：`powershell.exe` 会被拼成 `powershell.exe.EXE` → 永远找不到 →
     * Windows 上**静默掉到 `cmd.exe`**。而 cmd 不读 PowerShell profile，
     * 于是写进去的快速启动别名全部失效，且完全不报错。
     *
     * 发现方式是真的在 Windows 上连了一次 `/term`、看回显的横幅是 cmd 的 ——
     * 单元测试测不到，因为测试里的 `onPath` 是被注入替代的。所以这条必须
     * **直接测真实现**，不能再注入。
     */
    @Test
    fun `带扩展名的可执行文件不会再被拼一次 PATHEXT`() {
        withTempBin(listOf("powershell.exe")) { dir ->
            assertTrue(
                PtySession.findOnPath(
                    name = "powershell.exe",
                    path = dir,
                    pathext = ".COM;.EXE;.BAT;.CMD",
                    windows = true,
                ),
                "powershell.exe 就在 PATH 里，必须找得到（拼成 .exe.EXE 就找不到 → 会掉到 cmd）",
            )
        }
    }

    /**
     * 不带扩展名时**才**逐个试 `PATHEXT` —— `pwsh` 在磁盘上叫 `pwsh.exe`。
     *
     * ⚠️ **这里刻意用小写的 `.exe`，不是真实 Windows 上的 `.EXE`。**
     *
     * 原来用的是真实的大写 `PATHEXT`，于是这个用例**依赖了宿主文件系统的大小写敏感性**：
     * 拼出来的 `pwsh.EXE` 在 macOS（APFS 默认不敏感）能匹配上 `pwsh.exe`，
     * 在 Linux（敏感）就匹配不上 → **同一条用例在 CI 上必挂、在本机必过**。
     * 实测就是这样：本地全量 301 条 0 失败，CI 上 1 条失败。
     *
     * 真正在 Windows 上能用，靠的是**Windows 文件系统不区分大小写**那件事本身 ——
     * 那个前提没法在一个大小写敏感的临时目录里造出来。所以这里退一步：
     * **只测"会逐个拼 PATHEXT"这条逻辑**，把小写形式走通（大小写无关）；
     * 大写形式与真实 Windows 的匹配留给真机验证（`docs/device-debugging.md` 那套）。
     */
    @Test
    fun `不带扩展名时会按 PATHEXT 逐个试`() {
        withTempBin(listOf("pwsh.exe")) { dir ->
            assertTrue(
                PtySession.findOnPath("pwsh", dir, ".com;.exe;.bat;.cmd", windows = true),
                "pwsh 应按 PATHEXT 找到 pwsh.exe",
            )
        }
    }

    /** POSIX 上**不拼任何后缀** —— 那里可执行文件就是它本来的名字。 */
    @Test
    fun `POSIX 上不拼 PATHEXT`() {
        withTempBin(listOf("zsh")) { dir ->
            assertTrue(PtySession.findOnPath("zsh", dir, null, windows = false))
            // 只有 zsh.exe 而要找 zsh：POSIX 上应该找不到
            withTempBin(listOf("zsh.exe")) { d2 ->
                assertFalse(
                    PtySession.findOnPath("zsh", d2, null, windows = false),
                    "POSIX 上不该把 zsh 拼成 zsh.exe",
                )
            }
        }
    }

    /** 找不到就是找不到，别瞎猜。 */
    @Test
    fun `PATH 里没有就返回 false`() {
        withTempBin(listOf("somethingelse.exe")) { dir ->
            assertFalse(PtySession.findOnPath("pwsh", dir, ".EXE", windows = true))
        }
        assertFalse(PtySession.findOnPath("pwsh", null, ".EXE", windows = true), "PATH 为空应为 false")
    }

    // ── 本机真实行为 ─────────────────────────────────────────────────────────

    /**
     * [PtySession.bareShellCommand] 走的是**本机真实平台**，不是注入出来的分支。
     * 保证上面那些"注入版"断言和线上实际用的那个入口是同一份实现。
     */
    @Test
    fun `bareShellCommand 用的是本机真实平台`() {
        val cmd = PtySession.bareShellCommand()
        assertTrue(cmd.isNotEmpty(), "裸 shell 命令不能为空")
        assertTrue(cmd.first().isNotBlank(), "可执行文件名不能为空：$cmd")

        if (System.getProperty("os.name").orEmpty().startsWith("Windows")) {
            assertFalse(cmd.contains("-l"), "Windows 上不能带 -l：$cmd")
        } else {
            assertEquals("-l", cmd.last(), "POSIX 上应带 -l：$cmd")
        }
    }

    /**
     * [TmuxSession.available] 必须**如实**反映本机多路复用器的有无。
     *
     * 它是 `/term` 选「attach 会话」还是「降级裸 shell」的唯一依据 ——
     * 判错了要么用不了，要么白降级。
     *
     * ⚠️⚠️ **判据本身也得走 `Tmux.executable()`** ✗✓（2026-09-26 修 ✓，用户指正 ✓）：
     * 这条用例原来用 `ProcessBuilder("tmux", "-V")` 当"真值" ✗ —— 那是**裸 PATH** 查法 ✓，
     * 而产品查的是**托管目录 + 按平台的名字** ✓（我们自己装的那份在 `~/.aircontrol/bin/` ✓，
     * Windows 上还叫 psmux ✓）。两边判据不一致的后果 ✓：本机明明装好了 ✓（psmux ✓，
     * `TmuxSession.available` = true ✓），用例却因为 PATH 上没有 `tmux` 而断言 false ✗
     * —— **红的是用例，不是产品** ✓。现在两边用**同一个**访问器 ✓，测的才是同一件事 ✓。
     */
    @Test
    fun `available 与本机多路复用器是否真的存在一致`() {
        val bin = dev.aircontrol.daemon.terminal.Tmux.executable()
        val reallyThere = bin != null && runCatching {
            ProcessBuilder(bin, "-V")
                .redirectErrorStream(true)
                .start()
                .waitFor() == 0
        }.getOrDefault(false)

        assertEquals(
            reallyThere,
            TmuxSession().available,
            "available 应如实反映本机多路复用器的有无（真的在不在：$reallyThere，用的是 ${bin ?: "（哪儿都没有）"}）",
        )
    }

    /**
     * 反复问 [TmuxSession.available] 结果必须稳定，且**不会每次都起进程**。
     *
     * 这条判定在线上会被每 300ms 的推流循环问到。不缓存的话就是每 300ms
     * fork 一个进程 —— 那不是探测，是拿用户机器做拒绝服务。
     * 这里用「连续问很多次、答案一致」来锁住缓存语义。
     */
    @Test
    fun `available 判定是缓存的 结果稳定`() {
        val t = TmuxSession()
        val first = t.available
        repeat(50) {
            assertEquals(first, t.available, "缓存后每次结果都应一致")
        }
    }

    /**
     * `refreshAvailability()` 之后仍然**如实**、且可以反复调。
     *
     * 它存在的唯一理由是「刚装完 tmux」那一下：探测结果缓存过，不刷新的话
     * `available` 会一直说"没有" —— 用户看到「✓ tmux 装好了」，然后会话管理
     * 照样报 E004，等于白装。
     *
     * ⚠️ **这条测试测不到那个转变本身**（false → true）：`available` 的探测是
     * 子进程继承 JVM 的环境变量，测试里改不了 PATH，造不出"装完就有了"。
     * 那个转变是靠**真跑一遍**验的：用一个只会写标记文件的假 `brew`，
     * 在真 TTY 里答 y，确认命令确实被执行、并且打印了"装好了"。
     * 这里只锁住"刷新不改变事实、且能重复调"。
     */
    @Test
    fun `refreshAvailability 之后仍然如实且可重复调用`() {
        val t = TmuxSession()
        val first = t.available
        t.refreshAvailability()
        assertEquals(first, t.available, "刷新后结果应与本机实际一致")
        t.refreshAvailability()
        assertEquals(first, t.available, "刷新可以反复调")
    }

    /**
     * **两套参数不能混**（cmd 与 PowerShell 各一套 ✓）——
     * 把 `-NoExit` 发给 cmd、或把 `/K` 发给 PowerShell，shell 会直接起不来 ✓，
     * 而现象只是"终端一片空白" ✓，很难联想到是这里 ✓。
     */
    @Test
    fun `cmd 与 PowerShell 的 UTF-8 参数是两套，不混用`() {
        val forCmd = PtySession.utf8ShellArgs("C:\\Windows\\System32\\cmd.exe")
        val forPs = PtySession.utf8ShellArgs("powershell.exe")
        assertTrue(forCmd.contains("/K"), "cmd 该用 /K：$forCmd")
        assertTrue(forCmd.none { it == "-NoExit" }, "别把 PowerShell 的 -NoExit 发给 cmd ✗：$forCmd")
        assertTrue(forPs.contains("-NoExit"), "PowerShell 该带 -NoExit（否则跑完就退 ✓）：$forPs")
        assertTrue(forPs.none { it == "/K" }, "别把 cmd 的 /K 发给 PowerShell ✗：$forPs")
    }

    /** POSIX 侧**不许**带 Windows 那套 ✓（带上去 `sh` 会当成参数报错 ✓）。 */
    @Test
    fun `POSIX 分支不带 Windows 的代码页参数`() {
        val cmd = PtySession.defaultShellCommand(
            windows = false,
            env = { if (it == "SHELL") "/bin/zsh" else null },
            onPath = { false },
        )
        assertEquals(listOf("/bin/zsh", "-l"), cmd, "POSIX 侧只该有 -l ✓")
        assertTrue(cmd.none { it.contains("chcp") }, "POSIX 侧不该出现 chcp ✗：$cmd")
    }
}
