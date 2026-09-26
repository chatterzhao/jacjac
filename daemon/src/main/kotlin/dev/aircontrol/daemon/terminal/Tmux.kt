package dev.aircontrol.daemon.terminal

import java.nio.file.Files
import java.nio.file.Path

/**
 * 「用哪个 tmux」。
 *
 * ## 为什么需要它
 *
 * 我们**可能自己装了一份 tmux**（见 [TmuxInstaller]），放在
 * `~/.aircontrol/bin/tmux`。那份**不一定在用户的 PATH 上** ——
 * 而 PATH 是用户自己管的东西，**我们不该替他改**（改了会污染他所有终端）。
 *
 * 所以凡是跑 tmux 的地方都走这里拿路径，而不是裸写 `"tmux"`。
 * 裸写的话会出现"明明装好了却用不上"这种最难查的错。
 *
 * ## 顺序
 *
 * 1. `$AIRCONTROL_TMUX` —— 留个逃生口，排障时能强制指定
 * 2. **我们自己装的那份**
 * 3. PATH 上的（用户自己装的，尊重他的）
 *
 * 前两者找不到才用 PATH —— 用户自己装的 tmux 往往版本更新，而且是他有意装的。
 */
object Tmux {

    /** 我们自己装的那份，相对 home 的路径。和 `install.sh` 的 `bin/` 同一个目录。 */
    const val MANAGED_RELATIVE = ".aircontrol/bin/tmux"

    /** 我们自己装的那份的绝对路径（**不保证存在**）。 */
    fun managed(home: Path = defaultHome()): Path = home.resolve(MANAGED_RELATIVE)

    /**
     * 最终该跑哪个可执行文件。
     *
     * 返回 null 表示"哪儿都没有"，调用方据此走下坡路（见 [PtySession.bareShellCommand]）。
     */
    fun executable(home: Path = defaultHome()): String? {
        System.getenv("AIRCONTROL_TMUX")?.takeIf { it.isNotBlank() }?.let { return it }

        val ours = managed(home)
        if (Files.isRegularFile(ours) && Files.isExecutable(ours)) return ours.toAbsolutePath().toString()

        // ⚠️ **要返回解析出来的那个路径** ✓✓（2026-09-26 修）：原来这里 `?.let { "tmux" }` ✗
        // 把刚解析出来的绝对路径又丢回成裸名字 ✓ —— 于是一旦进程 PATH 很窄 ✗，拿到的名字就**跑不起来** ✓。
        return onPath()
    }

    /**
     * PATH 上有没有 tmux（**没算我们自己那份**）✓；返回**可直接执行的路径** ✓。
     *
     * ⚠️⚠️ **不能只看 `System.getenv("PATH")`** ✗✓（2026-09-26 修，用户实测 ✓：
     * 「当前服务端有 tmux，但是提示没有」✓）：
     * 执行端常常是被 **launchd / ssh / 计划任务**拉起来的 ✓，那种 PATH **极窄** ✗
     *（实测：`launchctl asuser` 起的执行端，PATH 里**没有 `/opt/homebrew/bin`** ✗）——
     * 而 Apple Silicon 上 Homebrew 的 tmux 恰好就装在那儿 ✓ → 于是"明明装了却提示没有" ✗✓。
     *
     * 所以：**先按 PATH 找 ✓，再补查几个常见位置 ✓**，并且**一律返回绝对路径** ✓。
     */
    fun onPath(): String? {
        if (
            PtySession.findOnPath(
                name = "tmux",
                path = System.getenv("PATH"),
                pathext = System.getenv("PATHEXT"),
                windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
            )
        ) {
            return "tmux"
        }
        // 补查：**装了、但没在进程 PATH 里**的常见位置 ✓（顺序：越"用户自己装的"越靠前 ✓）
        val extra = listOf(
            "/opt/homebrew/bin",   // Apple Silicon 的 Homebrew ✓
            "/usr/local/bin",      // Intel 的 Homebrew ✓ / 手动装 ✓
            "/opt/local/bin",      // MacPorts ✓
            "/usr/bin",
            "/bin",
        )
        for (dir in extra) {
            val f = java.io.File(dir, "tmux")
            if (f.isFile && f.canExecute()) return f.absolutePath
        }
        return null
    }

    private fun defaultHome(): Path = Path.of(System.getProperty("user.home"))
}
