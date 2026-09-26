package dev.aircontrol.daemon

import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * 测试里"这台机器上有没有某个工具"的**共用**判据 ✓✓（2026-09-26 加 ✓）。
 *
 * ## 为什么要有它 ✗✓
 *
 * Windows 上跑全量测试时暴露出一整类问题：**有些用例验的东西在 Windows 上根本不存在** ✗ ——
 * 依赖 `tmux` 的（会话/窗口语义 ✓）、依赖 `vim` 的（备用屏 ✓）、
 * 以及拿 **`#!/bin/sh` 脚本**当假 CLI 的 ✓（Windows 起不了它 ✓）。
 *
 * 原来这些用例**没有守卫** ✓：在 Windows 上要么**挂死**（超时被 `Thread.sleep` 架空 ✓，
 * 见 roadmap #423 ✓），要么报一个**指向错方向**的失败 ✗（"命令没被执行" ✓，
 * 而真相是"这台机器上压根没有那个命令" ✓）。
 *
 * 所以：**没这个工具就明确跳过，并说清为什么** ✓（同 `ScreenChannelE2ETest` 的 `assumeTrue` 做法 ✓）。
 * 跳过不是掩盖 ✗ —— 它在测试报告里是**可见**的 ✓，而"挂死 / 报假错"这两种才是真的掩盖 ✓。
 *
 * ## 查找用的是**产品那份**实现 ✓
 *
 * [CommandLookup] 本来就是"这个命令能不能起来"的答案 ✓（`PATH` + `PATHEXT` + 绝对路径 ✓）——
 * 测试再抄一份 `which` 只会漂 ✗。顺带它也被 [CommandLookupTest] 盯着 ✓。
 */
internal object TestTools {

    /** 这台机器上有没有这个命令 ✓。 */
    fun available(name: String): Boolean = CommandLookup.exists(name)

    /**
     * 没有 [name] 就**跳过**当前用例 ✓（消息要说清"为什么这条在别的平台上才有意义" ✓）。
     *
     * @param why 给下一次看到这条跳过的人看的一句人话 ✓
     */
    fun assume(name: String, why: String) {
        assumeTrue(available(name), "本机没有 `$name` —— $why")
    }

    /**
     * 这台机器能不能跑 **`#!/bin/sh` 假 CLI** ✓（测试夹具里大量用它 ✓）。
     *
     * 判据是"有没有 `sh`" ✓，而不是"是不是 Windows" ✓ —— 装了 Git Bash / Cygwin 的机器
     * 上那条路本来就能走 ✓，按平台名一刀切反而是错的 ✗。
     */
    val canRunShellScripts: Boolean get() = available("sh")

    /**
     * ⚠️⚠️ **能不能把 `#!/bin/sh` 脚本当作"可执行文件"直接起** ✓✓（2026-09-26 加 ✓）——
     * 与 [canRunShellScripts] **不是一回事** ✗✓，真机上就栽在这个区别上 ✓。
     *
     * * [canRunShellScripts] 问的是"PATH 上有没有 `sh`" ✓ —— 装了 Git for Windows 的机器上是 **true** ✓；
     * * 这里问的是"`CreateProcess` 认不认 shebang" ✓ —— **Windows 永远不认** ✗✓
     *（`ProcessBuilder("<某个 .sh>")` → `error=193, %1 不是有效的 Win32 应用程序` ✓）。
     *
     * 真机上的后果 ✗：`ClaudeOnceTest` 的夹具用前者判断 ✓ → 于是它在 Windows 上**仍然**写了个
     * `#!/bin/sh` 脚本 ✗ → 四条用例继续红 ✓（而我以为已经修好了 ✓ —— 这就是"判据选错"的代价 ✓）。
     */
    val canExecShebangScripts: Boolean
        get() = !System.getProperty("os.name").orEmpty().startsWith("Win", ignoreCase = true)

    /** 跑不了 `sh` 脚本就跳过 ✓ —— 现在（Windows 默认环境）这类夹具会以 **193 不是有效的 Win32 程序** 失败 ✗。 */
    fun assumeShellScripts(what: String) {
        assumeTrue(
            canRunShellScripts,
            "本机没有 `sh`，跑不了 `#!/bin/sh` 假 CLI（$what）—— " +
                "这类用例验的是**编排逻辑**（起进程/解析/超时），它本身与平台无关；" +
                "Windows 上的覆盖缺口已记在 docs/roadmap.md ✓",
        )
    }

    /**
     * **本机的登录 Shell 得是 POSIX 的** ✓（`sh`/`bash`/`zsh`…）——
     * 否则跳过当前用例 ✓✓（2026-09-26 加 ✓）。
     *
     * 为什么需要它 ✗✓：有一整类用例验的是**行规程与 shell 语义** ✓ ——
     * `echo` 的输出行是不是 `\r\n` ✓、`Ctrl-C`（字节 `0x03`）会不会被翻译成 SIGINT ✓、
     * `sleep` 是不是那个会阻塞前台的 `sleep` ✓。这些在 **PowerShell** 上**全都不成立** ✗：
     * 真机实测（那台机器上 PowerShell 还会加载用户的 profile ✓，先打一行横幅 ✓）——
     * 用例报的是"Ctrl-C 应中断 sleep 并让 shell 回来" ✗，而真相是"那台机器的登录 Shell
     * 根本不是 POSIX Shell" ✓。**这种失败指向的是错的方向** ✗，比跳过更糟 ✓。
     */
    fun assumePosixShell(why: String) {
        val first = dev.aircontrol.daemon.terminal.PtySession.bareShellCommand()
            .firstOrNull().orEmpty()
            .substringAfterLast('/').substringAfterLast('\\')
            .removeSuffix(".exe").lowercase()
        assumeTrue(
            first in setOf("sh", "bash", "zsh", "dash", "ksh"),
            "本机的登录 Shell 是 `$first`（不是 POSIX Shell）—— $why",
        )
    }
}
