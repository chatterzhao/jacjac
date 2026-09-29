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
     * **本机那个多路复用器是真 tmux 吗** ✓✓（2026-09-27 加 ✓）—— 这一点比它看起来重要得多 ✓。
     *
     * ## 为什么"有没有 tmux"这个判据在 Windows 上会骗人 ✗✓
     *
     * Windows 上**没有真 tmux** ✓（POSIX 程序 ✓），那边能跑的是 **psmux** ✓ ——
     * 而 psmux 的产物里**有一个就叫 `tmux.exe`** ✓✓（官方 README：*"Use `psmux`, `pmux`, or
     * `tmux`. They're identical."* ✓，见 `Tmux.managedName` 的 KDoc ✓）。
     * 于是 `ProcessBuilder("tmux", "-V")` **在 Windows 上是成功的**（退出码 0 ✓）——
     * 也就是说 `assume("tmux", …)` / 各种 `hasTmux()` **全部会放行** ✗✓。
     *
     * 后果（实测 ✓）：一批**验 tmux 独有语义**的用例在 Windows 上照样跑 ✓，
     * 然后红在**它们根本没打算覆盖的地方** ✗ —— 而那些红**指向的是错的方向** ✗
     *（看起来像"会话/窗口坏了" ✓，真相是"这台机器上的多路复用器是另一个实现" ✓）。
     * 这正是 [assume] 的 KDoc 里点名要避免的那一类 ✗。
     *
     * ## 判据只能是**行为**，不能是名字 ✗✓
     *
     * 名字判不出来 ✓：`tmux` 这个名字在 Windows 上指向的恰恰是 psmux ✓。
     * 所以看 `-V` 的**输出**：psmux 会额外报一句自己 ✓ —— 实测两边各是什么：
     * ```
     * 真 tmux : tmux 3.7c
     * psmux   : tmux 3.3.8
     *           psmux 3.3.8 (66cf613 2026-08-18)      ← 这一行就是判据 ✓
     * ```
     * 也就是：**它自报 psmux 就不是真 tmux** ✓（有没有真 tmux 我们说了不算 ✓）。
     *
     * ⚠️ **不是"Windows 就跳过"** ✗：判据是"这个二进制说自己是谁" ✓ ——
     * MSYS2 / Cygwin / WSL 里那份真 tmux 在 Windows 上照样能过 ✓（那才是对的 ✓）。
     */
    val hasRealTmux: Boolean
        get() = runCatching {
            val exe = dev.aircontrol.daemon.terminal.Tmux.executable() ?: return@runCatching false
            val p = ProcessBuilder(exe, "-V").redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor() == 0 && !out.contains("psmux", ignoreCase = true)
        }.getOrDefault(false)

    /**
     * 本机那个多路复用器**不是真 tmux**（例如 Windows 上的 psmux）就跳过 ✓✓。
     *
     * 用在**验 tmux 独有语义**的用例上 ✓：`stty size` 跟随 pane、`send-keys` 进新窗口、
     * pane 探测、会话级 vs 全局选项的继承行为 ✓ —— 这些是 tmux 自己的实现细节 ✓，
     * psmux 是**另一个实现** ✓（兼容度是它自己的事 ✓），不该拿 tmux 的行为去要求它 ✗。
     */
    fun assumeRealTmux(why: String) {
        assumeTrue(
            hasRealTmux,
            "本机那个多路复用器不是真 tmux（Windows 上是 psmux，它连 `tmux` 这个名字都占着）—— $why；" +
                "psmux 的兼容度是它自己的事，不该拿 tmux 的行为去要求它",
        )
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

    /** 本机是不是 Windows ✓（"Windows 语义"的用例靠它决定跳不跳 ✓）。 */
    val isWindows: Boolean
        get() = System.getProperty("os.name").orEmpty().startsWith("Win", ignoreCase = true)

    /**
     * **只该在 Windows 上跑的用例** ⇒ 不是 Windows 就**跳过**，并说清为什么 ✓✓。
     *
     * 为什么要有它（2026-09-29 实测）：`CommandLookupTest` 里有两条用例断言的是
     * **Windows 语义**（`.exe` 排在 `.cmd`/`.ps1` 垫片前面 ✓；拿本机绝对路径套
     * `PATHEXT` 去找 ✓）—— 在 macOS 上它们**本来就过不去** ✗，
     * 于是一直红着 ✓（`9 tests completed, 2 failed` ✓，而且**在合并前后一模一样** ✗ ——
     * 这一点我是拿合并前的 develop 跑基线量出来的 ✓）。
     * 而项目自己的规矩（AGENTS.md §2）写着：「**环境相关的用例用 skip 而不是 fail**」✓
     * ⇒ 这就是那条规矩的落点 ✓。
     */
    fun assumeWindows(what: String) {
        assumeTrue(isWindows, "这条守的是 **Windows 语义**（$what）—— 本机不是 Windows，验不了 ⇒ 跳过 ✓")
    }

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
