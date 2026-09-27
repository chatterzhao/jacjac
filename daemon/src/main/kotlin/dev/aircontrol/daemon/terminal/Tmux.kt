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
    fun executable(
        home: Path = defaultHome(),
        windows: Boolean = isWindows(),
        /** 透传给 [onPath] ✓ —— 测试用它把补查关掉，造一个真正的空环境 ✓。 */
        extraDirs: List<String> = EXTRA_DIRS,
        /** 也透传 ✓ —— 空环境要连 `PATH` 一起空掉 ✓。 */
        path: String? = System.getenv("PATH"),
        pathext: String? = System.getenv("PATHEXT"),
    ): String? {
        System.getenv("AIRCONTROL_TMUX")?.takeIf { it.isNotBlank() }?.let { return it }

        val ours = managed(home, windows)
        if (Files.isRegularFile(ours) && Files.isExecutable(ours)) return ours.toAbsolutePath().toString()

        val names = if (windows) listOf("psmux", "pmux", "tmux") else listOf("tmux")
        // ⚠️⚠️ **要返回 `onPath` 的结果【本身】，不是那个名字** ✗✓（2026-09-26 修，模拟器上实测 ✓）：
        // 原来这里写的是 `firstOrNull { onPath(it, …) != null }` ✗ ——
        // 它**只把 `onPath` 当布尔用** ✓，然后返回**循环变量 `it`（裸名字 `"tmux"`）** ✗。
        // ⇒ 于是**就算 `onPath` 已经正确解析出 `/opt/homebrew/bin/tmux`** ✓，**这里照样把它丢掉** ✗
        //  （我先把 `onPath` 修成返回实际路径 ✓，跑完测试全绿 ✓，**而这个函数一点没变** ✗ ——
        //    最后是探针打印 `executable() = tmux` 才把它揪出来 ✓）。
        // 后果和 `onPath` 那条一样 ✓：`TmuxSession` 拿裸名字去跑 `tmux -V` ✓，
        // 窄 PATH 下必失败 ✗ ⇒ `available = false` ⇒ 界面说"没有 tmux"✗（而机器上装着 ✓）。
        return names.firstNotNullOfOrNull { onPath(it, windows, extraDirs, path, pathext) }
    }

    /** 这台机器上那个多路复用器**该叫什么**（只影响给人看的文案 ✓）。 */
    /**
     * 装了、但**不在进程 PATH 里**的常见位置 ✓（顺序：越"用户自己装的"越靠前 ✓）。
     *
     * 为什么要它们（2026-09-26 修，用户实测 ✓：「当前服务端有 tmux，但是提示没有」✓）：
     * 执行端常被 **launchd / ssh / 计划任务**拉起来 ✓，那种 PATH **极窄** ✗
     *（实测不含 `/opt/homebrew/bin` ✗），而 Apple Silicon 上 Homebrew 的 tmux 恰好装在那儿 ✓。
     */
    private val EXTRA_DIRS = listOf(
        "/opt/homebrew/bin",   // Apple Silicon 的 Homebrew ✓
        "/usr/local/bin",      // Intel 的 Homebrew ✓ / 手动装 ✓
        "/opt/local/bin",      // MacPorts ✓
        "/usr/bin",
        "/bin",
    )

    fun displayName(windows: Boolean = isWindows()): String = if (windows) "psmux" else "tmux"

    /** PATH 上有没有叫 [name] 的可执行文件（Windows 上认 PATHEXT ✓）。 */
    fun onPath(
        name: String = "tmux",
        windows: Boolean = isWindows(),
        /**
         * 补查用的目录 ✓ —— **可注入是为了让测试能关掉它** ✗✓（2026-09-26 合并时发现 ✓）：
         * 测试要在**一个人为的空环境**里验"哪儿都没有 ⇒ 返回 null"✓，
         * 而默认那五处是**这台机器上真实存在的路径** ✓ ⇒ 沙箱挡不住它 ✗，
         * 于是"空环境"里也能翻出一个真 tmux ✗（Mac 上实测 ✓）。
         * 传 `emptyList()` 就得到一个真正的空环境 ✓。
         */
        extraDirs: List<String> = EXTRA_DIRS,
        /**
         * 查哪个 `PATH` ✓ —— **也可注入** ✗✓（同上，2026-09-26 加 ✓）：
         * 测试要在真空白里验"哪儿都没有"✓，而跑测试那个进程的 `PATH`
         * **就是这台机器的 PATH** ✓ ⇒ 机器上装了 tmux 就一定找得到 ✗，
         * 于是这条断言**只在一台没装 tmux 的机器上才绿** ✗（Mac 上实测 ✓）。
         * 传 `null` 就是"没有 PATH 可查"✓。
         */
        path: String? = System.getenv("PATH"),
        pathext: String? = System.getenv("PATHEXT"),
    ): String? {
        // ⚠️⚠️ **必须返回【解析出来的实际路径】** ✗✓（2026-09-26 修，模拟器上实测 ✓）：
        // 原来这里返回的是【裸名字 `name`】✗ —— 而调用方（[TmuxSession]）拿它去
        // `ProcessBuilder(tmuxBin, "-V")` 跑 ✓，**裸名字要靠进程自己的 PATH 才起得来** ✗。
        // 而执行端常被 **launchd / nohup / 计划任务**拉起 ✓，那种 PATH **极窄** ✗
        //（实测：`nohup env PATH=…:/usr/bin:/bin` 起的执行端，PATH 里没有 `/opt/homebrew/bin` ✓）
        // ⇒ `tmux -V` 找不到 ⇒ `available = false` ⇒ **界面上说"没有 tmux"** ✗，
        //   而**这台机器明明装了** ✓（`/opt/homebrew/bin/tmux` ✓）——
        //   正是本节注释开头那个"装了却说没有"✓。
        // ⇒ 复用 [dev.aircontrol.daemon.CommandLookup.find] ✓：它返回**实际路径** ✓，
        //   而且**顺带把 Windows 的 PATHEXT / 绝对路径那两件事也交给同一处** ✓（两套逻辑合一 ✓）。
        dev.aircontrol.daemon.CommandLookup.find(name, path, pathext, windows)?.let { return it }
        // ⭐ 补查：**装了、但没在进程 PATH 里**的常见位置 ✓（顺序：越"用户自己装的"越靠前 ✓）
        // 为什么必须（2026-09-26 修，用户实测：「当前服务端有 tmux，但是提示没有」✓）：
        // 执行端常被 launchd / ssh / 计划任务拉起 ✓，那种 PATH **极窄** ✗
        //（实测不含 `/opt/homebrew/bin` ✗），而 Apple Silicon 上 Homebrew 的 tmux 恰好装在那儿 ✓。
        val suffix = if (windows) ".exe" else ""
        for (dir in extraDirs) {
            val f = java.io.File(dir, name + suffix)
            if (f.isFile && f.canExecute()) return f.absolutePath
        }
        return null
    }

    /** 这台机器是不是 Windows（`os.name` 判，测试里可以显式传 ✓）。 */
    fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    private fun defaultHome(): Path = Path.of(System.getProperty("user.home"))
}
