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
     * 实测三者**共享同一个 socket、看得到Client客户端建的会话** ✓ —— 就是一个程序三个名字 ✓）。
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
    fun executable(
        home: Path = defaultHome(),
        windows: Boolean = isWindows(),
        /** 透传给 [onPath] ✓ —— 测试用它把补查关掉，造一个真正的空环境 ✓。 */
        extraDirs: List<String> = EXTRA_DIRS,
        /** 也透传 ✓ —— 空环境要连 `PATH` 一起空掉 ✓。 */
        path: String? = System.getenv("PATH"),
        pathext: String? = System.getenv("PATHEXT"),
        /**
         * `AIRCONTROL_TMUX` 那个逃生口的取值 ✓（默认走真环境 ✓，测试可注入空 ✓）。
         *
         * ⚠️ 合并时补上的（2026-09-27 ✓）：两边的"可测性"做法在这里**撞了** ——
         * 上游（main）给 [executable] 加了 `extraDirs` / `path` / `pathext` 三个参数 ✓
         *（为的是让测试能造一个**真空环境** ✓，见 [onPath] 的注释 ✓）；
         * 我这边原来另开了一个 `executableWith(home, windows, env)` ✓。
         * 两者解决的是**同一个问题** ✓ —— 保留上游那套（它已经在主线上了 ✓，
         * 而且顺带修了一个真 bug ✓：见下面那段"要返回 `onPath` 的结果本身" ✓），
         * 把 `env` 这一个口子也并进来 ✓，于是 `executableWith` **不需要存在** ✓
         *（少一个函数、少一处会漂的重复 ✓）。
         */
        env: (String) -> String? = System::getenv,
    ): String? {
        env("AIRCONTROL_TMUX")?.takeIf { it.isNotBlank() }?.let { return it }

        // ⚠️⚠️ **托管目录要认【一组】名字，不是一个** ✗✓（2026-09-27 ✓）：
        // 主名从 `tmux.exe` 改成 `psmux.exe` 之后（见 [managedName] ✓），
        // **老用户机器上已经装好的那份仍叫 `tmux.exe`** ✓ ——
        // 只认新名字的话，他们那台会突然"明明装着却用不上" ✗✓，
        // 然后被判成"没装"再下一份 ✓（白耗流量，还多出一份重复的二进制 ✗）。
        // 认一组就没这个问题 ✓：老的那份照样能用 ✓，新版安装会补齐别名 ✓（见 [aliases] ✓）。
        //
        // 顺序：主名 → `pmux` → `tmux` ✓（主名优先 ✓，与 [managedCandidates] 一致 ✓）。
        managedCandidates(home, windows).firstOrNull {
            Files.isRegularFile(it) && Files.isExecutable(it)
        }?.let { return it.toAbsolutePath().toString() }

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

    /**
     * 装了、但**不在进程 PATH 里**的常见位置 ✓（顺序：越"用户自己装的"越靠前 ✓）。
     *
     * 为什么要它们（2026-09-26 修，用户实测 ✓：「当前Server服务端有 tmux，但是提示没有」✓）：
     * Server服务端常被 **launchd / ssh / 计划任务**拉起来 ✓，那种 PATH **极窄** ✗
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
        // 而Server服务端常被 **launchd / nohup / 计划任务**拉起 ✓，那种 PATH **极窄** ✗
        //（实测：`nohup env PATH=…:/usr/bin:/bin` 起的Server服务端，PATH 里没有 `/opt/homebrew/bin` ✓）
        // ⇒ `tmux -V` 找不到 ⇒ `available = false` ⇒ **界面上说"没有 tmux"** ✗，
        //   而**这台机器明明装了** ✓（`/opt/homebrew/bin/tmux` ✓）——
        //   正是本节注释开头那个"装了却说没有"✓。
        // ⇒ 复用 [dev.aircontrol.daemon.CommandLookup.find] ✓：它返回**实际路径** ✓，
        //   而且**顺带把 Windows 的 PATHEXT / 绝对路径那两件事也交给同一处** ✓（两套逻辑合一 ✓）。
        dev.aircontrol.daemon.CommandLookup.find(name, path, pathext, windows)?.let { return it }
        // ⭐ 补查：**装了、但没在进程 PATH 里**的常见位置 ✓（顺序：越"用户自己装的"越靠前 ✓）
        // 为什么必须（2026-09-26 修，用户实测：「当前Server服务端有 tmux，但是提示没有」✓）：
        // Server服务端常被 launchd / ssh / 计划任务拉起 ✓，那种 PATH **极窄** ✗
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

    /**
     * **私有的 tmux server 名** ✓✓（2026-10-03 加 ✓ —— 全仓**唯一**一处判据 ✓）。
     *
     * ## 为什么要集中 ✗✓
     *
     * 原来这个判据在【三处】各写一遍 ✗：[TmuxSession] ／ `TestTmux`（测试侧 ✓）／
     * `PtySession.tmuxAttachCommand`（attach 那条 ✓）。
     * ⇒ 实测就是这么中的 ✗：前两处改好了 ✓，第三处**漏了** ✗ ⇒
     *   `aircontrol-pty-tmux-*` ／ `aircontrol-term-*` 仍然落进【用户真实的 server】✓✓。
     *（本仓那条：「**同一个问题只能有一份判据** ✗；两份实现必然漂 ✓」✓。）
     *
     * ## 为什么读【环境变量】优先 ✗✓
     *
     * 有些用例会起**真实的 daemon 子进程** ✓（`DaemonE2ETest` 就是"真起、再杀"✓），
     * 而 ★【`-D` 系统属性不会被子进程继承】✗ ⇒ 子进程会退回默认 server ✓。
     * 环境变量**会**被继承 ✓✓（本仓 `AIRCONTROL_HOME` 就是这么用的 ✓）。
     * ⇒ 两个都认 ✓：环境变量优先 ✓、系统属性兜底 ✓（`-D` 那条路保持能用 ✓）。
     *
     * @return 设了就是那个名字 ✓；没设就是 `null`（⇒ 用默认 server，行为不变 ✓）。
     */
    fun testSocket(): String? =
        System.getenv("AIRCONTROL_TMUX_SOCKET")?.takeIf { it.isNotBlank() }
            ?: System.getProperty("aircontrol.tmuxSocket")?.takeIf { it.isNotBlank() }
}
