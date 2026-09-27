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
     * ⭐⭐ **Windows 上那三个名字是什么关系** ✓✓（这段是给人看的，不是给编译器看的 ✓）。
     *
     * ## 一句话
     *
     * Windows 上（无论用 `winget install psmux` 装、还是从官方 release 下 zip 解压 ✓）
     * 出来的都是**三个文件**：
     * ```
     * psmux.exe    pmux.exe    tmux.exe
     * ```
     * 它们是**同一个程序 psmux 的三个别名版本** ✓ —— **不是真正的 tmux** ✗✓。
     *
     * 之所以摆三个名字，纯粹是为了**照顾用户的敲命令习惯** ✓：
     * 大家用惯了 `tmux` ✓、psmux 自己又叫 `psmux` ✓、还有一批人敲 `pmux` ✓ ——
     * 三个都放上，用户敲哪个都能用，不用记"这台机器上该敲哪一个" ✓。
     *
     * ## 为什么必须说清楚（而不是"反正能用就行" ✗）
     *
     * **真正的 tmux 在 Windows 上根本没有** ✗✓ —— 它是 POSIX 程序 ✓，
     * 官方 `tmux/tmux-builds` 只发 macOS / Linux ✓。
     * 所以 Windows 上那个 `tmux.exe` **不是** tmux 移植版 ✓，它就是 psmux 改了个名 ✓。
     *
     * 这件事**会实打实地带偏排查** ✗✓：
     * * 看到 `tmux.exe` → 以为"有 tmux" → 按真 tmux 的行为去预期 ✗
     *  （版本号、配置项、`-V` 的输出、某些子命令的支持程度，都可能有出入 ✓）；
     * * 报问题时会说"Windows 上的 tmux 有 bug" ✗ —— 而实际上该去找 psmux 的项目 ✓
     *  （[TmuxInstaller.PSMUX_REPO] ✓，不是 [TmuxInstaller.BUILDS_REPO] ✓）。
     *
     * 实测过的事实（2026-09-27 ✓）：三个文件**大小完全相同**（7180288 字节 ✓）、
     * SHA-256 **不同**（内嵌的自更新元数据不同 ✓）、
     * **共享同一个 socket、看得到彼此建的会话** ✓✓ ——
     * 所以确实是"一个程序、三个名字" ✓，不是三个不同的东西 ✓。
     * 官方 README 的原话也是：*"Use `psmux`, `pmux`, or `tmux`. They're identical."* ✓
     *
     * ## 我们自己的做法
     *
     * * **主名用 `psmux`** ✓（见 [managedName] ✓）—— 别在托管目录里摆一个 `tmux.exe`
     *   让人误以为"这台有 tmux" ✗；
     * * **别名照样放齐** ✓（见 [aliases] ✓）—— 用户敲 `tmux` 的习惯得照顾 ✓。
     */

    /**
     * ⭐⭐ **Windows 上我们托管的那份该叫什么名字** ✓✓（2026-09-27 用户定的 ✓）。
     *
     * ## 为什么不是 `tmux.exe`（这是"防搞混"，不是洁癖 ✓）
     *
     * psmux 的产物里有 `psmux.exe` / `pmux.exe` / `tmux.exe` **三个同体异名**的程序 ✓
     *（官方 README 原话：*"Use `psmux`, `pmux`, or `tmux`. They're identical"* ✓，
     * 三个文件的哈希不同只是因为内嵌的自更新元数据不同 ✓，
     * 实测三者**共享同一个 socket、看得到对方建的会话** ✓ —— 就是一个程序三个名字 ✓）。
     *
     * 问题出在**名字本身会误导人** ✗✓：Windows 上**没有真正的 tmux** ✓（POSIX 程序，官方不发 Windows 版 ✓），
     * 所以用户哪天在 `~/.aircontrol/bin/` 里看到一个 `tmux.exe` ✓，
     * 很自然会以为"这台机器上有 tmux" ✗ —— 而它其实是 psmux ✓。
     * 排查问题时按"真 tmux"的思路去想，就会一路想错 ✓（这个项目已经为"名字和事实不符"付过代价 ✗）。
     *
     * 所以：**Windows 上我们自己装的那份，主名就叫 `psmux.exe`** ✓，
     * 另外两个名字作为**别名**一并放好 ✓（用户想敲哪个都行 ✓，见 [aliases] ✓）。
     * Unix 上不变 ✓ —— 那边 `tmux` 就是 tmux ✓。
     */
    fun managedName(windows: Boolean = isWindows()): String = if (windows) "psmux" else "tmux"

    /**
     * Windows 上我们顺便放好的别名 ✓（**内容与主名逐字节相同** ✓，就是复制一份 ✓）。
     *
     * 为什么值得多放两份（各 7 MB 的复制 ✗）：`tmux` 这个名字是 psmux 官方提供的兼容入口 ✓，
     * 用户的脚本、肌肉记忆、以及网上抄来的命令都写的是 `tmux` ✓；
     * 我们**已经**在托管目录里放了一份，顺手让 `tmux` 也能用，成本只是磁盘 ✓。
     * 而主名保持 `psmux` ✓ —— 见 [managedName] 的"防搞混" ✓。
     *
     * ⚠️ 再强调一次（见本对象顶部那段 ✓）：这里放出来的 `tmux.exe`
     * **是 psmux 的别名** ✗✓，**不是真正的 tmux** ✗ —— Windows 上没有真 tmux ✓。
     */
    fun aliases(windows: Boolean = isWindows()): List<String> =
        if (windows) listOf("pmux", "tmux") else emptyList()

    /**
     * 我们自己装的那份的绝对路径（**不保证存在**）。
     *
     * ⚠️ **Windows 上要带 `.exe`** ✗✓（2026-09-26 加 ✓）：那边没有"可执行位"这回事 ✓，
     * 靠的是扩展名 ✓ —— 找 `…\bin\tmux` 永远找不到 ✓，而我们的托管安装往那儿放的是
     * `tmux.exe` ✓（Windows 上那份其实是 **psmux** ✓ —— 见 [TmuxInstaller] ✓）。
     */
    fun managed(home: Path = defaultHome(), windows: Boolean = isWindows()): Path =
        managedFor(managedName(windows), home, windows)

    /** 指定名字时那份的路径 ✓（Windows 上一个目录里会同时躺着 [managedName] 与 [aliases] ✓）。 */
    fun managedFor(name: String, home: Path = defaultHome(), windows: Boolean = isWindows()): Path =
        home.resolve(".aircontrol/bin/$name" + if (windows) ".exe" else "")

    /**
     * 托管目录里**所有**该认的名字 ✓（主名在前 ✓）。
     *
     * ⚠️ 为什么要认一组而不是一个 ✗✓（2026-09-27 修）：主名从 `tmux` 改成 `psmux` 之后 ✓，
     * **老用户机器上已经装好的那份仍叫 `tmux.exe`** ✓（当时的版本就是这么装的 ✓）——
     * 只认新名字的话，他们那台会突然"明明装着却用不上" ✗✓，
     * 然后被判定成"没装"再下一份 ✓（白耗流量，还多出一份重复的二进制 ✗）。
     * 认一组就没这个问题 ✓：老的那份照样能用 ✓，新版安装会补齐别名 ✓。
     */
    fun managedCandidates(home: Path = defaultHome(), windows: Boolean = isWindows()): List<Path> =
        (listOf(managedName(windows)) + aliases(windows))
            .map { managedFor(it, home, windows) }

    /**
     * 最终该跑哪个可执行文件。
     *
     * 返回 null 表示"哪儿都没有"，调用方据此走下坡路（见 [PtySession.bareShellCommand]）。
     *
     * ⚠️ **Windows 上要找的是 psmux** ✗✓（2026-09-26 按用户指正改 ✓）：
     * tmux 本身**没有 Windows 版** ✓（POSIX 程序 ✓），那边能用的是 psmux ✓ ——
     * 它装出来是 `psmux.exe` / `pmux.exe` / `tmux.exe` 三个同体异名的程序 ✓。
     * 所以 Windows 上的查找顺序是：
     * ① 我们自己托管的那份（`~/.aircontrol/bin/psmux.exe` ✓，老的 `tmux.exe` 也认 ✓）；
     * ② PATH 上的 **`psmux`** ✓ / ③ `pmux` ✓（用户自己 winget / choco / scoop 装的 ✓）；
     * ④ 最后才是 PATH 上的 `tmux` ✓（psmux 的别名 ✓，或者 MSYS2/WSL 里那份 ✓）。
     * 名字只用于**找**；对外说话用 [displayName] ✓（别对 Windows 用户说"没有 tmux" ✗）。
     */
    fun executable(home: Path = defaultHome(), windows: Boolean = isWindows()): String? =
        executableWith(
            home = home,
            windows = windows,
            env = System::getenv,
        )

    /**
     * [executable] 的实现，**环境变量可注入** ✓✓（2026-09-27 加 ✓）。
     *
     * ⚠️ 为什么必须能注入 ✗✓（这是被我自己的改动逼出来的 ✓）：
     * `executable()` 除了看托管目录 ✓，**还会扫 PATH** ✓ ——
     * 于是"托管目录里什么都没有"**并不等于** `executable()` 返回 null ✗：
     * 这台机器上只要 PATH 上有 `psmux` ✓（winget 装一个就有了 ✓），它就会返回那个名字 ✓。
     *
     * 实测就是这么红的 ✗：`TmuxPathTest > 哪儿都没有时 executable 返回 null` 报
     * `expected: <null> but was: <psmux>` ✓✓ —— 那个用例传了个空临时目录当 home ✓，
     * 却**没法把 PATH 也弄空** ✗ → 于是它测的其实是"这台机器装没装 psmux" ✓，
     * 跟它名字里说的"哪儿都没有"**根本不是一回事** ✗。
     * 它以前能过，只是因为当时的机器上恰好没装 ✓（我为了改 psmux 的别名把它装上了 ✓ → 就红了 ✓）。
     *
     * 所以把查找的**三个输入**（home / windows / env ✓）全部显式化 ✓：
     * 生产路径照旧走 [System.getenv] ✓，测试可以传一个"什么都没有"的环境 ✓，
     * 于是那条用例才真正在测它声称要测的东西 ✓。
     */
    internal fun executableWith(
        home: Path,
        windows: Boolean,
        env: (String) -> String?,
    ): String? {
        env("AIRCONTROL_TMUX")?.takeIf { it.isNotBlank() }?.let { return it }

        managedCandidates(home, windows).firstOrNull {
            Files.isRegularFile(it) && Files.isExecutable(it)
        }?.let { return it.toAbsolutePath().toString() }

        val names = if (windows) listOf("psmux", "pmux", "tmux") else listOf("tmux")
        return names.firstOrNull {
            PtySession.findOnPath(
                name = it,
                path = env("PATH"),
                pathext = env("PATHEXT"),
                windows = windows,
            )
        }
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
