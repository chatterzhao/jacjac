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

        return onPath()?.let { "tmux" }
    }

    /** PATH 上有没有 tmux（**没算我们自己那份**）。 */
    fun onPath(): String? = if (
        PtySession.findOnPath(
            name = "tmux",
            path = System.getenv("PATH"),
            pathext = System.getenv("PATHEXT"),
            windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
        )
    ) {
        "tmux"
    } else {
        null
    }

    private fun defaultHome(): Path = Path.of(System.getProperty("user.home"))
}
