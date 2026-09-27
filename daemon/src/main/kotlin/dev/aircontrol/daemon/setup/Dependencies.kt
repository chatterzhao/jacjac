package dev.aircontrol.daemon.setup

import dev.aircontrol.daemon.terminal.Tmux
import dev.aircontrol.daemon.terminal.TmuxInstaller
import java.nio.file.Files
import java.nio.file.Path

/**
 * 一个**可选的环境依赖**：它给什么能力、没有它少什么、我们能不能替他装。
 *
 * ## 为什么要建这个模型
 *
 * 用户（尤其是老师、文员）不会知道 "tmux 是什么、装不装有什么区别"。
 * 只说"建议安装 tmux"等于没说 —— 他要的是**"装了能干嘛、不装会少什么"**。
 *
 * 所以每一项都必须**正面回答两件事**：
 *   - [gives]：有它，你能做这些
 *   - [missingCapabilities]：没有它，**这些做不到**（但**不阻塞**，其余照常）
 *
 * 这也正是 `Preflight` 那条原则的延伸：**在用户撞墙之前把话说清楚**。
 */
data class Dependency(
    /** 稳定标识，用于命令行参数（`tmux` / `tailscale`）。 */
    val id: String,
    /** 给人看的名字。 */
    val name: String,
    /** 一句话：它是干什么的。 */
    val role: String,
    /** 有它才能做的事。 */
    val gives: List<String>,
    /** 没有它就**做不到**的事。⚠️ 这些都不阻塞其余功能。 */
    val missingCapabilities: List<String>,
    /** 本机现在有没有。 */
    val present: Boolean,
    /** 我们能不能替用户自动装（不用 sudo、不用包管理器）。 */
    val installable: Boolean,
    /** 自动装不了时，给用户一条自己装的路。 */
    val manualHint: String?,
    /**
     * 它的**项目主页**（GitHub）✓✓ —— 2026-09-26 用户点名要的 ✓：
     * "安装的时候不同系统弹出 psmux 或 tmux 安装时要给他们的 github 地址，
     * 并说明这个是干嘛的。一句简短的话。" ✓
     *
     * 为什么要给：用户被我们"替他装了个东西"时，**有权知道那是什么、从哪来的** ✓
     *（尤其 psmux 是第三方 ✓ —— 我们钉版本、走官方 release ✓，这些都得说得出来 ✓）。
     */
    val url: String,
    /**
     * **一句简短的话**说明它是干嘛的 ✓（用户原话 ✓）。
     *
     * 和 [role] 的区别：role 是摊开讲（可以长 ✓），这句是**一行说完** ✓ ——
     * 装的那一刻用户只想知道"这是个啥" ✓。
     */
    val oneLiner: String,
) {
    /** 缺了它时，一句话总结"少什么"。 */
    val missingSummary: String get() = missingCapabilities.joinToString("；")
}

/**
 * 本机这些依赖各自什么状态。
 *
 * 检测**不联网、不改任何东西** —— 只读，所以 `daemon deps` 可以随时跑。
 */
object Dependencies {

    /** 全部依赖，按"对我们有多要紧"排。 */
    fun all(home: Path = Path.of(System.getProperty("user.home"))): List<Dependency> =
        listOf(tmux(home), tailscale())

    // ── tmux ─────────────────────────────────────────────────────────────────

    /**
     * 多路复用器：macOS / Linux 上是 **tmux** ✓，**Windows 上是 psmux** ✓✓
     *（2026-09-26 用户指正 ✓：tmux 本身没有 Windows 版 ✓，那边原生能跑的是 psmux ✓）。
     *
     * 名字、能装不能装、给了什么、缺了什么、项目主页、以及**一句简短的话** ✓
     * 全部按平台给 ✓ —— 对 Windows 用户说"去装 tmux"是**方向错了** ✓。
     */
    fun tmux(home: Path = Path.of(System.getProperty("user.home"))): Dependency {
        val present = Tmux.executable(home) != null
        val windows = Tmux.isWindows()
        val label = Tmux.displayName(windows)

        return Dependency(
            id = "tmux",
            name = label,
            role = if (windows) {
                // ⚠️ 别说成"Windows 上的 tmux" ✗（原来就是这么写的 ✓）—— 那会让人以为
                // 它是 tmux 移植过来的 ✓，而它是**独立重写**的 psmux ✓（只是提供了 `tmux` 这个别名 ✓）。
                "会话的底座（Windows 上用 psmux；它自带的 `tmux` 只是别名，不是真 tmux）：" +
                    "让「会话」能独立于连接活着，也是屏幕画面的来源"
            } else {
                "会话的底座：它让「会话」能独立于连接活着，也是屏幕画面的来源"
            },
            gives = listOf(
                "新建 / 切换 / 重开会话",
                "「打开一个智能体」——在同一个会话里再开一个窗口跑别的 CLI",
                "断线重连后画面还在（手机切后台、换网、锁屏都不丢现场）",
                "手机上看「实时画面」（那条路读的是会话的屏幕缓冲）",
            ),
            missingCapabilities = listOf(
                "新建 / 切换 / 重开会话（会报 E004）",
                "「打开一个智能体」",
                "断线后保持现场——断开就是重开一个新 shell",
                "手机上的「实时画面」",
            ),
            present = present,
            // 官方静态构建（Windows 上是 psmux 的官方 release ✓）：下载解压就能用，
            // 不用 sudo、不用包管理器、无需交互 ✓
            installable = TmuxInstaller.supported(),
            manualHint = if (windows) {
                // ⚠️ 给的是 **winget 的包名**（`psmux`）而不是那个带发布者前缀的完整 ID ✗✓：
                // 两个都能装 ✓，但用户照抄时**短的更不容易抄错** ✓
                //（`winget install psmux` 实测会解析到 `marlocarlo.psmux` ✓）。
                // 顺带给一句"想自己升级怎么办" ✓ —— 我们钉死版本，用户想更新得知道该敲什么 ✓。
                "也可以自己装/自己升级：winget install psmux" +
                    "（choco / scoop 也有：choco install psmux）" +
                    "；或直接下 release：https://github.com/${TmuxInstaller.PSMUX_REPO}/releases"
            } else {
                "也可以自己装：macOS `brew install tmux`；Debian/Ubuntu `sudo apt install tmux`"
            },
            url = if (windows) {
                "https://github.com/${TmuxInstaller.PSMUX_REPO}"
            } else {
                "https://github.com/${TmuxInstaller.BUILDS_REPO}"
            },
            oneLiner = if (windows) {
                // ⚠️ 这句里那半句"**不是真的 tmux**"是**必须有的** ✗✓（2026-09-27 用户点名 ✓）：
                // 装完目录里有 `psmux.exe` / `pmux.exe` / `tmux.exe` 三个文件 ✓ ——
                // 而 `tmux.exe` 最容易被误读成"这台机器上有 tmux" ✗（Windows 上根本没有真 tmux ✓）。
                // 用户有权在**我们替他装东西**的那一刻就知道：那三个名字是**同一个 psmux 的别名** ✓。
                "psmux：Windows 上原生跑的 tmux 替代品（不用 WSL）——同一个程序的三个名字 " +
                    "psmux.exe / pmux.exe / tmux.exe 只是一套别名，**不是真正的 tmux**" +
                    "（Windows 上没有真 tmux）；会话活在后台，断线重连现场还在。"
            } else {
                "tmux：终端复用器——会话活在后台，断线重连现场还在，手机看的就是它那块屏。"
            },
        )
    }

    // ── Tailscale ────────────────────────────────────────────────────────────

    fun tailscale(): Dependency {
        val present = tailscaleInstalled()
        return Dependency(
            id = "tailscale",
            name = "Tailscale",
            role = "组网：让手机和电脑在任何网络下都能直连（不必在同一个 Wi-Fi）",
            gives = listOf(
                "手机用流量也能连（不要求同一个 Wi-Fi）",
                "换网络后地址不变（在家、在公司、在咖啡馆都是同一个地址）",
                "链路走 WireGuard 加密",
            ),
            missingCapabilities = listOf(
                "不同网络时连不上——只能手机和电脑在同一个局域网时用",
            ),
            present = present,
            // 官方安装脚本要 root、macOS 那边还要装系统扩展并授权，
            // **做不到真正的免交互** —— 所以只报状态、给命令，不替用户动手
            installable = false,
            manualHint = "官方安装：https://tailscale.com/download —— 两端登同一个账号即可",
            url = "https://tailscale.com/download",
            oneLiner = "Tailscale：组网工具——手机用流量也能连回这台机器，不必在同一个 Wi-Fi。",
        )
    }

    /**
     * Tailscale 装没装。
     *
     * 认两样：命令行 `tailscale`（Linux / 手动装）和 macOS 的 App。
     * 只看"装没装"，**不看登没登录** —— 登没登录要跑 `tailscale status`，
     * 那会碰网络、也可能卡住，不该在这个只读检测里做。
     */
    private fun tailscaleInstalled(): Boolean {
        if (onPath("tailscale")) return true
        // macOS 的 App 形态（从 App Store 或 pkg 装的）
        return Files.isDirectory(Path.of("/Applications/Tailscale.app"))
    }

    private fun onPath(name: String): Boolean = dev.aircontrol.daemon.terminal.PtySession.findOnPath(
        name = name,
        path = System.getenv("PATH"),
        pathext = System.getenv("PATHEXT"),
        windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
    )
}
