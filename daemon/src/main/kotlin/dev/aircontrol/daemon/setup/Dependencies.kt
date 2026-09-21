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

    fun tmux(home: Path = Path.of(System.getProperty("user.home"))): Dependency {
        val present = Tmux.executable(home) != null
        return Dependency(
            id = "tmux",
            name = "tmux",
            role = "会话的底座：它让「会话」能独立于连接活着，也是屏幕画面的来源",
            gives = listOf(
                "新建 / 切换 / 重开会话",
                "「打开一个智能体」——在同一个会话里再开一个窗口跑别的 CLI",
                "断线重连后**画面还在**（手机切后台、换网、锁屏都不丢现场）",
                "手机上看「实时画面」（那条路读的是 tmux 的屏幕缓冲）",
            ),
            missingCapabilities = listOf(
                "新建 / 切换 / 重开会话（会报 E004）",
                "「打开一个智能体」",
                "断线后保持现场——断开就是重开一个新 shell",
                "手机上的「实时画面」",
            ),
            present = present,
            // 官方静态构建，curl 下来解压就能用：不用 sudo、不用包管理器、无需交互
            installable = TmuxInstaller.supported(),
            manualHint = "也可以自己装：macOS `brew install tmux`；Debian/Ubuntu `sudo apt install tmux`",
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
                "手机**用流量也能连**（不要求同一个 Wi-Fi）",
                "换网络后**地址不变**（在家、在公司、在咖啡馆都是同一个地址）",
                "链路走 WireGuard 加密",
            ),
            missingCapabilities = listOf(
                "不同网络时连不上——只能手机和电脑在**同一个局域网**时用",
            ),
            present = present,
            // 官方安装脚本要 root、macOS 那边还要装系统扩展并授权，
            // **做不到真正的免交互** —— 所以只报状态、给命令，不替用户动手
            installable = false,
            manualHint = "官方安装：https://tailscale.com/download —— 两端登同一个账号即可",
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
