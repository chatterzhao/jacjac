package dev.aircontrol.daemon

import java.io.File

/**
 * 「这个命令在这台机器上能不能起来」✓✓ —— **纯 Kotlin，不 shell out** ✗✓。
 *
 * ## 为什么不能再 shell out 到 `which` ✗✓（2026-09-26 真机踩到 ✓）
 *
 * 原来这里是 `ProcessBuilder("which", command).waitFor() == 0` ✓ —— 在 macOS / Linux 上没问题 ✓，
 * 而 **Windows 上没有 `which`** ✗（那是 POSIX 的东西 ✓；PowerShell 里叫 `Get-Command` ✓，
 * cmd 里叫 `where` ✓）。于是 `ProcessBuilder` 直接抛 IOException ✓ →
 * 被 `getOrDefault(false)` 吞掉 ✓ → **"这台机器上装了哪些 AI CLI"永远是空列表** ✗✓。
 *
 * 后果不是"少个小功能" ✗：手机上的智能体列表**永远是空的** ✓，
 * 于是"打开一个智能体"这条路在 Windows 上**整个是死的** ✗ ——
 * 而Server服务端日志里**一个字都不会说** ✓（`which` 的失败被吞了 ✓），
 * 用户只会觉得"它不认识我装的 claude" ✓。
 *
 * ## 规矩（每条都对着一个真踩过的坑）
 *
 * | 情形 | 做法 |
 * |---|---|
 * | 给的是**绝对路径**（测试夹具就是这么给的 ✓） | 就地看它是不是文件 ✓，**不去扫 PATH** ✗ |
 * | 给的是**裸名字**（`claude` / `codex` ✓） | 扫 `PATH` 的每个目录 ✓ |
 * | Windows 上名字**没带扩展名** | 逐个 `PATHEXT` 后缀试 ✓（`claude` 在磁盘上叫 `claude.exe`/`.cmd` ✓） |
 * | Windows 上名字**已经带扩展名** | **不能**再拼一次后缀 ✗✓（`powershell.exe` 拼成 `.exe.EXE` 就永远找不到 ✓ —— 这条是项目里另一次实测的账 ✓） |
 *
 * 两个平台参数（[path] / [pathext] / [windows]）都是**参数** ✓ —— 所以上面每一条都能在任何机器上单测 ✓。
 */
object CommandLookup {

    /** 找不到可执行文件时用的兜底后缀表（与 Windows 自己的默认值一致 ✓）。 */
    const val DEFAULT_PATHEXT = ".COM;.EXE;.BAT;.CMD"

    /**
     * 找 [command] ✓：找到返回**实际路径** ✓，找不到返回 `null` ✓。
     *
     * @param command 裸名字（`claude`）或带目录的路径（`D:\jdk17\bin\java.exe`）✓
     */
    fun find(
        command: String,
        path: String? = System.getenv("PATH"),
        pathext: String? = System.getenv("PATHEXT"),
        windows: Boolean = isWindows,
    ): String? {
        if (command.isBlank()) return null

        // ① 带目录分隔符 / 本身就是绝对路径 → **就地看** ✓（不扫 PATH ✗：那会让"我给的是绝对路径"
        //    变成"它顺便在 PATH 里找了个同名的"，两边指的根本不是同一个东西 ✓）
        if (command.contains('/') || command.contains('\\') || File(command).isAbsolute) {
            return expansions(File(command), pathext, windows).firstOrNull { it.isFile }?.absolutePath
        }

        // ② 裸名字 → 扫 PATH ✓（`pathSeparatorChar` 是平台相关的 ✓：Windows 是 `;` ✓，POSIX 是 `:` ✓）
        val dirs = path?.takeIf { it.isNotBlank() }?.split(File.pathSeparatorChar) ?: return null
        return dirs.asSequence()
            .filter { it.isNotBlank() }
            .flatMap { dir -> expansions(File(dir, command), pathext, windows).asSequence() }
            .firstOrNull { it.isFile }
            ?.absolutePath
    }

    /** 能不能起来 ✓（`find` 的布尔形态 ✓）。 */
    fun exists(
        command: String,
        path: String? = System.getenv("PATH"),
        pathext: String? = System.getenv("PATHEXT"),
        windows: Boolean = isWindows,
    ): Boolean = find(command, path, pathext, windows) != null

    /**
     * 一个基础名 → 要试的那几个文件名 ✓。
     *
     * ⚠️ **带扩展名就不再拼** ✗✓（见类注释表里最后一行 ✓）。
     *
     * ⚠️⚠️ **顺序按"Windows 真能起得来"重排** ✗✓（2026-09-26 修 ✓，真机踩到 ✓）：
     * `PATHEXT` 是**继承来的** ✓ —— 从 PowerShell 里起的Server服务端，它那份**末尾带 `.PS1`** ✗✓
     * （PowerShell 会往里塞 ✓）。而 `.PS1` / `.CMD` / `.BAT` 这三种
     * **`CreateProcess` 一个都起不来** ✗✓（要靠解释器 ✓）——
     * 真机表现：`codex` 被解析成 `codex.ps1` / `codex.cmd` ✓ →
     * `ProcessBuilder` 抛 *"不是有效的 Win32 应用程序"* ✗ → **智能体一个都打不开** ✓，
     * 而日志里只有一句"打开 -> codex" ✓，**失败原因一个字都没有** ✗✓。
     *
     * 所以：**`.exe` / `.com` 排最前** ✓（那才是能直接起的 ✓），
     * `.cmd` / `.bat` / `.ps1` 留在后面 ✓（[toSpawnCommand] 会用解释器把它们包起来 ✓）。
     */
    private fun expansions(base: File, pathext: String?, windows: Boolean): List<File> {
        if (!windows || base.name.contains('.')) return listOf(base)
        val exts = (pathext?.takeIf { it.isNotBlank() } ?: DEFAULT_PATHEXT)
            .split(';')
            .filter { it.isNotBlank() }
            .distinctBy { it.uppercase() }
            .sortedBy { ext ->
                PREFERRED_ORDER.indexOf(ext.uppercase()).let { if (it < 0) Int.MAX_VALUE else it }
            }
        return exts.map { File(base.parentFile, base.name + it.lowercase()) } +
            exts.map { File(base.parentFile, base.name + it.uppercase()) }
    }

    /** 能**直接被 `CreateProcess` 起**的排前面 ✓；要靠解释器的排后面 ✓。 */
    private val PREFERRED_ORDER = listOf(".EXE", ".COM", ".CMD", ".BAT", ".PS1")

    /**
     * 把「在 PATH 上找到的那个文件」变成**当前平台真能起的命令行** ✓✓（2026-09-26 加 ✓）。
     *
     * ## 为什么必须有它 ✗✓（真机踩到 ✓）
     *
     * Windows 上 **`.cmd` / `.bat` / `.ps1` 都不是可执行文件** ✗ ——
     * `ProcessBuilder` 直接给它们会抛 *"不是有效的 Win32 应用程序"* ✓，必须交给解释器 ✓：
     *
     * | 后缀 | 起法 |
     * |---|---|
     * | `.cmd` / `.bat` | `cmd.exe /c <它> <参数…>` ✓ |
     * | `.ps1` | `powershell.exe -NoProfile -ExecutionPolicy Bypass -File <它> <参数…>` ✓ |
     * | `.exe` / 其它 | 原样 ✓ |
     *
     * 而 Scoop / npm 装的 CLI **全都是 `.cmd` + `.ps1` 垫片** ✓✓
     *（真机实测：`codex.cmd` ✓、`codex.ps1` ✓、`opencode.ps1` ✓、`claude.ps1` ✓）——
     * 也就是说**在这台机器上"打开智能体"这条路以前整个是死的** ✗，
     * 而日志只写着"打开 -> codex" ✓（详见 [expansions] 的注释 ✓）。
     */
    fun toSpawnCommand(resolved: String, args: List<String> = emptyList()): List<String> = when {
        !isWindows -> listOf(resolved) + args
        resolved.endsWith(".cmd", true) || resolved.endsWith(".bat", true) ->
            listOf("cmd.exe", "/c", resolved) + args
        resolved.endsWith(".ps1", true) ->
            listOf("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", resolved) + args
        else -> listOf(resolved) + args
    }

    private val isWindows: Boolean
        get() = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /**
     * ⭐⭐ **用户级安装目录** ✓✓（2026-09-27 加 ✓）—— **服务默认【看不见】的那些** ✗。
     *
     * ## 为什么必须补（真机实测 ✓）
     *
     * 现在的 CLI **多半装在自己的目录里** ✓，靠改 `~/.zshrc` / `~/.bashrc` 的 `PATH` 生效 ✓：
     *
     * | 目录 | 里面有多少个可执行（这台机器实测 ✓）|
     * |---|---|
     * | `~/.local/bin` | **40** ✓（`claude` / `codex` / `cursor-agent` 都在这儿 ✓）|
     * | `~/.nvm/versions/node/<版本>/bin` | 11 ＋ 28 ✓（`gemini` / `qwen` ✓）|
     * | `~/.cargo/bin` | 15 ✓ |
     * | `~/.bun/bin` | 2 ✓ |
     * | `~/.opencode/bin` | 1 ✓（`opencode` ✓）|
     * | `~/bin` | 1 ✓ |
     *
     * ⇒ **一共 98 个可执行** ✓ —— 而**Server服务端被 launchd / ssh / 计划任务拉起时读不到那份 shell 配置** ✗
     * ⇒ **这 98 个它一个都看不见** ✗ ⇒ 界面上"打开智能体"是空的 ✓，
     * **而用户明明装了** ✓ —— 和 tmux 那条**同一类** ✗✓（见 `Tmux.EXTRA_DIRS` ✓）。
     *
     * ## 为什么不放进 `Tmux.EXTRA_DIRS` ✗
     *
     * 那一份是**系统目录** ✓（`/opt/homebrew/bin` 等 ✓），**没装也可能存在** ✓；
     * 这一份是**用户目录** ✓，**依赖 `$HOME`** ✓ 而且 **nvm 那类带版本号** ✓。
     * 两件事的失效方式不一样 ✓ ⇒ **分开列** ✓，各自能单独测 ✓。
     */
    fun userBinDirs(home: java.nio.file.Path, windows: Boolean = isWindows): List<String> {
        if (windows) {
            // Windows 的 CLI 多半靠安装器写进系统 PATH ✓；这里只补**最常被漏掉的那个** ✓
            //（`%USERPROFILE%\scoop\shims` 是 scoop 的入口 ✓ —— 真机上 git/bash 都在那儿 ✓）。
            return listOf(
                home.resolve("scoop/shims").toString(),
                home.resolve(".bun/bin").toString(),
                home.resolve(".cargo/bin").toString(),
            )
        }
        val dirs = mutableListOf(
            home.resolve(".local/bin").toString(),
            home.resolve("bin").toString(),
            home.resolve(".opencode/bin").toString(),
            home.resolve(".bun/bin").toString(),
            home.resolve(".cargo/bin").toString(),
        )
        // nvm 那类**带版本号**的目录 ✓ —— 把各版本都列上 ✓（排序让新版本靠前 ✓）
        // nvm 那类**带版本号**的目录 ✓ —— 把各版本都列上 ✓（新的靠前 ✓）。
        // ⚠️ 用 `File.listFiles()` 而不是 `Files.list` ✗✓：后者的 Java `Stream` 在 Kotlin 里
        // 类型推断要显式写一堆 ✓（实测报 "Not enough information to infer type argument" ✓），
        // 而这里**只需要文件名** ✓ ⇒ 用更笨但更短的 API ✓。
        listOf(".nvm/versions/node", ".volta/bin", ".fnm/node-versions").forEach { rel ->
            val bins = java.io.File(home.toFile(), rel).listFiles()
                ?.filter { it.isDirectory }
                ?.map { java.io.File(it, "bin") }
                ?.filter { it.isDirectory }
                ?.map { it.absolutePath }
                ?.sortedDescending()
                .orEmpty()
            dirs += bins
        }
        return dirs
    }

    /**
     * 把 [userBinDirs] 接在真 `PATH` 后面 ✓ —— 需要"看得见用户装的东西"的地方用它 ✓。
     *
     * ⚠️ **只用于【探测】，不用于【执行】** ✗✓：真去跑一个命令时**仍应显式给出绝对路径** ✓
     *（`Tmux.executable` 就是这么做的 ✓）—— 改全局 `PATH` 会污染用户所有终端 ✗。
     */
    fun augmentedPath(home: java.nio.file.Path = java.nio.file.Path.of(System.getProperty("user.home"))): String {
        val base = System.getenv("PATH").orEmpty()
        val extra = userBinDirs(home).filter { java.nio.file.Files.isDirectory(java.nio.file.Path.of(it)) }
        return (listOf(base) + extra).filter { it.isNotBlank() }.joinToString(java.io.File.pathSeparator)
    }
}
