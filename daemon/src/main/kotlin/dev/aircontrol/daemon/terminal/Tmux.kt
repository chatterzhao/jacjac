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

    /**
     * 我们自己装的那份的绝对路径（**不保证存在**）。
     *
     * ⚠️ **Windows 上要带 `.exe`** ✗✓（2026-09-26 加 ✓）：那边没有"可执行位"这回事 ✓，
     * 靠的是扩展名 ✓ —— 找 `…\bin\tmux` 永远找不到 ✓，而我们的托管安装往那儿放的是
     * `tmux.exe` ✓（Windows 上那份其实是 **psmux** ✓ —— 见 [TmuxInstaller] ✓）。
     */
    fun managed(home: Path = defaultHome(), windows: Boolean = isWindows()): Path =
        home.resolve(if (windows) "$MANAGED_RELATIVE.exe" else MANAGED_RELATIVE)

    /**
     * 最终该跑哪个可执行文件。
     *
     * 返回 null 表示"哪儿都没有"，调用方据此走下坡路（见 [PtySession.bareShellCommand]）。
     *
     * ⚠️ **Windows 上要找的是 psmux** ✗✓（2026-09-26 按用户指正改 ✓）：
     * tmux 本身**没有 Windows 版** ✓（POSIX 程序 ✓），那边能用的是 psmux ✓ ——
     * 它装出来是 `psmux.exe` / `pmux.exe` / `tmux.exe` 三个同体异名的程序 ✓。
     * 所以 Windows 上的查找顺序是：
     * ① 我们自己托管的那份（`~/.aircontrol/bin/tmux.exe` ✓，内容就是 psmux ✓）；
     * ② PATH 上的 **`psmux`** ✓ / ③ `pmux` ✓（用户自己 winget / choco / scoop 装的 ✓）；
     * ④ 最后才是 PATH 上的 `tmux` ✓（psmux 的别名 ✓，或者 MSYS2/WSL 里那份 ✓）。
     * 名字只用于**找**；对外说话用 [displayName] ✓（别对 Windows 用户说"没有 tmux" ✗）。
     */
    fun executable(home: Path = defaultHome(), windows: Boolean = isWindows()): String? {
        System.getenv("AIRCONTROL_TMUX")?.takeIf { it.isNotBlank() }?.let { return it }

        val ours = managed(home, windows)
        if (Files.isRegularFile(ours) && Files.isExecutable(ours)) return ours.toAbsolutePath().toString()

        val names = if (windows) listOf("psmux", "pmux", "tmux") else listOf("tmux")
        return names.firstOrNull { onPath(it, windows) != null }
    }

    /** 这台机器上那个多路复用器**该叫什么**（只影响给人看的文案 ✓）。 */
    fun displayName(windows: Boolean = isWindows()): String = if (windows) "psmux" else "tmux"

    /** PATH 上有没有叫 [name] 的可执行文件（Windows 上认 PATHEXT ✓）。 */
    fun onPath(name: String = "tmux", windows: Boolean = isWindows()): String? = if (
        PtySession.findOnPath(
            name = name,
            path = System.getenv("PATH"),
            pathext = System.getenv("PATHEXT"),
            windows = windows,
        )
    ) {
        name
    } else {
        null
    }

    /** 这台机器是不是 Windows（`os.name` 判，测试里可以显式传 ✓）。 */
    fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private fun defaultHome(): Path = Path.of(System.getProperty("user.home"))
}
