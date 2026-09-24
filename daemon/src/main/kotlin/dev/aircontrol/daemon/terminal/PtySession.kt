package dev.aircontrol.daemon.terminal

import com.pty4j.PtyProcess
import com.pty4j.PtyProcessBuilder
import com.pty4j.WinSize
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/**
 * 真伪终端（PTY）会话。终端管道的正确底座，见 [docs/terminal-pipe-design.md]。
 *
 * 与 [TmuxSession] 的区别是根本性的：
 * - [TmuxSession] 用 `capture-pane` 拉**渲染后的可见区**（等于截屏，有损）
 * - 本类把 CLI 挂在一个真 PTY 上，暴露**原始字节流**（等于投屏，无损）
 *
 * 有了它，vim / htop / REPL / 彩色 TUI 才真的「能用」——它们依赖备用屏、
 * 光标定位、SIGWINCH 重排、行规程的 Ctrl-C→SIGINT，这些在快照模型里全都表达不了。
 *
 * tmux 仍然留着，但角色变了：从「画面来源」变成「**会话持久化 + 重连重绘**」。
 * 它是现成的终端模拟器，重连时能重绘整屏——正是 protocol.md §4.3 要的挂接语义。
 */
class PtySession(
    private val sessionName: String = "aircontrol",
    initialCols: Int = DEFAULT_COLS,
    initialRows: Int = DEFAULT_ROWS,
    command: List<String> = tmuxAttachCommand(sessionName),
) : Closeable {

    private val process: PtyProcess

    init {
        val env = HashMap(System.getenv()).apply {
            // 不设 TERM，CLI 会退化成一堆不带颜色的纯文本
            put("TERM", "xterm-256color")
            put("COLORTERM", "truecolor")
        }
        process = PtyProcessBuilder()
            .setCommand(command.toTypedArray())
            .setEnvironment(env)
            .setConsole(false)
            .setInitialColumns(initialCols)
            .setInitialRows(initialRows)
            .start()
    }

    /** PTY 主端的读出流 = CLI 吐出的原始字节（含全部转义序列）。 */
    val output: InputStream get() = process.inputStream

    /** PTY 主端的写入流 = 送进 CLI 的原始字节（手机翻译好的按键）。 */
    val input: OutputStream get() = process.outputStream

    fun write(bytes: ByteArray) {
        input.write(bytes)
        input.flush()
    }

    fun write(text: String) = write(text.toByteArray())

    /**
     * 手机把屏幕网格尺寸告诉 daemon；内核据此发 `SIGWINCH`，CLI 重排布局。
     * **这是「尺寸由手机决定」那一步**——capture-pane 方案做不到。
     */
    fun resize(cols: Int, rows: Int) {
        process.winSize = WinSize(cols, rows)
    }

    val isAlive: Boolean get() = process.isAlive

    fun exitCode(): Int = process.waitFor()

    override fun close() {
        runCatching { process.destroy() }
    }

    companion object {
        const val DEFAULT_COLS = 80
        const val DEFAULT_ROWS = 24

        /**
         * 默认：挂到 tmux 会话上（`-A` = 有则 attach、无则新建）。
         *
         * 可执行文件走 [Tmux.executable] —— 我们可能自己往 `~/.aircontrol/bin/`
         * 装了一份，而它不一定在用户的 PATH 上。
         */
        fun tmuxAttachCommand(sessionName: String): List<String> =
            listOf(Tmux.executable() ?: "tmux", "-u", "new-session", "-A", "-s", sessionName)

        /**
         * 无 tmux 时的降级：裸登录 Shell。代价是没有断线保持——会话随 daemon 起落。
         *
         * 这条路径对 **Windows 尤其重要**：Windows 上根本没有 tmux，
         * 所以那边所有交互式终端都只能走这里。
         */
        fun bareShellCommand(): List<String> = defaultShellCommand()

        private val isWindows: Boolean =
            System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

        /**
         * 登录 Shell 的启动命令——**必须是完整的「命令 + 参数」列表，不能只给可执行文件名**。
         *
         * 踩过的坑：原来是 `listOf(defaultShell(), "-l")`，而 `defaultShell()` 是
         * `SHELL ?: "/bin/sh"`。两个问题叠在一起，在 Windows 上必然起不来：
         *
         * 1. **Windows 上 `SHELL` 根本不存在**——那是 POSIX 的约定，Windows 用 `ComSpec`。
         *    于是退到 `/bin/sh`，一个 Windows 上不存在的路径。
         * 2. `-l` 是 POSIX 登录 shell 的参数，**PowerShell 和 cmd 都不认**。
         *
         * [windows] / [env] / [onPath] 都可注入，是为了在任意平台上把两条分支都测到
         * （本机是 macOS，测不了真的 Windows）。
         */
        internal fun defaultShellCommand(
            windows: Boolean = isWindows,
            env: (String) -> String? = System::getenv,
            onPath: (String) -> Boolean = ::onPath,
        ): List<String> = if (windows) windowsShellCommand(env, onPath) else posixShellCommand(env)

        /**
         * Windows：`pwsh` → `powershell.exe` → `cmd`。
         *
         * ⚠️ **顺序必须和 [dev.aircontrol.daemon.setup.ShellConfig] 写 profile 的偏好一致。**
         * 快速启动靠的是写进 PowerShell profile 的别名，而 **pwsh 7 和 Windows
         * PowerShell 5.1 的 profile 是两个不同的文件**
         * （`Documents/PowerShell/` 对 `Documents/WindowsPowerShell/`）。
         * 探测顺序反了，就会出现「配置写进了 7、启动的却是 5.1」——
         * 别名不在，用户点了快速启动**什么也不会发生**，而且完全不报错。
         *
         * `powershell.exe` 敢排第二：Windows 10+ **必定自带** 5.1，
         * 它就在 PATH 上。`cmd` 只做保底——一定存在，但交互体验差得多。
         */
        private fun windowsShellCommand(
            env: (String) -> String?,
            onPath: (String) -> Boolean,
        ): List<String> {
            // -NoLogo 只是不打印那几行版本横幅，不影响交互
            listOf("pwsh", "powershell.exe").firstOrNull(onPath)?.let { return listOf(it) + utf8ShellArgs(it) }
            val comspec = env("ComSpec")?.takeIf { it.isNotBlank() } ?: "cmd.exe"
            return listOf(comspec) + utf8ShellArgs(comspec)
        }

        /**
         * **把控制台代码页顶成 UTF-8** —— 中文 Windows 上不做这一步，终端里就是 cp936 ✗：
         * 远端回显的中文在我这边按 UTF-8 读全是乱码 ✓，连"会话是不是 Active"都看不出来 ✓。
         *
         * 配方抄自参考项目 rustdesk（`references/rustdesk` ✓，AGPL 只读架构、不复制代码 ✓）——
         * 它的 `src/server/terminal_helper.rs::utf8_shell_args()` 就是这么干的：
         *
         * | shell | 参数 |
         * |---|---|
         * | `cmd` / `cmd.exe` | `/K chcp 65001 >NUL` |
         * | `pwsh` / `powershell.exe` | `-NoLogo -NoExit -Command "chcp.com 65001 > $null; …"` |
         *
         * 它那边还把 `[Console]::InputEncoding` 一起设成 UTF-8 ✓ —— 两个都要 ✓：
         * **chcp 管控制台**（外部程序的输出走它 ✓）、**`[Console]::*Encoding` 管 PowerShell 自己**的读写 ✓。
         *
         * ⚠️ 这几条参数**只影响我们这个 PTY**（`chcp` 改的是当前控制台 ✓），
         * **不会动用户自己那个窗口** ✓ —— 和 [ConsoleOutput] 那条"别改用户控制台"的取舍是一致的 ✓。
         *
         * ⚠️ 必须在**同一条命令行**里设完再进交互 ✓：分成两步的话，第二步又是新控制台 ✓，白设 ✓。
         */
        internal fun utf8ShellArgs(shell: String): List<String> {
            val name = shell.substringAfterLast('\\').substringAfterLast('/').lowercase()
            return when (name) {
                "cmd", "cmd.exe" -> listOf("/K", "chcp 65001 >NUL")
                "pwsh", "pwsh.exe", "powershell", "powershell.exe" -> listOf(
                    "-NoLogo",
                    "-NoExit",
                    "-Command",
                    "chcp.com 65001 > \$null; " +
                        "[Console]::InputEncoding = [System.Text.Encoding]::UTF8; " +
                        "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8",
                )
                else -> emptyList()
            }
        }

        /**
         * POSIX：听 `SHELL` 的（它就是用户的登录 shell），拿不到才退 `/bin/sh`。
         *
         * `-l` 按登录 shell 启动，读 `.zprofile` / `.bash_profile`——用户 PATH 里的东西
         * （包括我们写进 `.zshrc` 的别名）才认得出来。
         */
        private fun posixShellCommand(env: (String) -> String?): List<String> =
            listOf(env("SHELL")?.takeIf { it.isNotBlank() } ?: "/bin/sh", "-l")

        /**
         * 在 PATH 上找可执行文件。
         *
         * Windows 上**必须连 `PATHEXT` 的后缀一起试**：`pwsh` 在磁盘上叫 `pwsh.exe`，
         * 只按原名找永远找不到，于是无谓地掉到 `powershell.exe`。
         */
        private fun onPath(name: String): Boolean = findOnPath(
            name = name,
            path = System.getenv("PATH"),
            pathext = System.getenv("PATHEXT"),
            windows = isWindows,
        )

        /**
         * [onPath] 的纯函数形态 —— 把它从环境里摘出来才测得到。
         *
         * ⚠️ **名字本身已经带扩展名时，不能再拼一次 `PATHEXT`。**
         *
         * 这条是实测踩出来的：先前无条件拼后缀，于是 `powershell.exe` 被拼成
         * `powershell.exe.EXE`，永远找不到 —— Windows 上于是**静默掉到 `cmd.exe`**。
         * 而 cmd **不读 PowerShell profile**，我们写进去的快速启动别名全部失效，
         * 且完全不报错。
         *
         * 发现方式是**真的在 Windows 上连了一次 `/term`**，看它回显的横幅是
         * cmd 的而不是 PowerShell 的（单元测试测不到，因为 `onPath` 被注入替代了）。
         */
        internal fun findOnPath(
            name: String,
            path: String?,
            pathext: String?,
            windows: Boolean,
        ): Boolean {
            val dirs = path?.takeIf { it.isNotBlank() }?.split(java.io.File.pathSeparatorChar)
                ?: return false

            // 带扩展名就按原名找；不带才逐个 PATHEXT 后缀试。
            val names = if (name.contains('.')) {
                listOf(name)
            } else if (windows) {
                val exts = (pathext?.takeIf { it.isNotBlank() } ?: ".COM;.EXE;.BAT;.CMD").split(';')
                exts.filter { it.isNotBlank() }.map { name + it }
            } else {
                listOf(name)
            }

            return dirs.any { dir ->
                dir.isNotBlank() && names.any { java.io.File(dir, it).isFile }
            }
        }
    }
}
