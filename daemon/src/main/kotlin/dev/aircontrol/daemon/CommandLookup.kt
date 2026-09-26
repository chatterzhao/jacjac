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
 * 而执行端日志里**一个字都不会说** ✓（`which` 的失败被吞了 ✓），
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
     */
    private fun expansions(base: File, pathext: String?, windows: Boolean): List<File> {
        if (!windows || base.name.contains('.')) return listOf(base)
        val exts = (pathext?.takeIf { it.isNotBlank() } ?: DEFAULT_PATHEXT)
            .split(';')
            .filter { it.isNotBlank() }
        return exts.map { File(base.parentFile, base.name + it.lowercase()) } +
            exts.map { File(base.parentFile, base.name + it.uppercase()) }
    }

    private val isWindows: Boolean
        get() = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
}
