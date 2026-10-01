package dev.aircontrol.daemon.integration

import dev.aircontrol.daemon.protocol.Capabilities
import dev.aircontrol.daemon.terminal.Tmux

/**
 * 接入层（architecture.md ADR-8 / docs/integration-strategy.md）。
 *
 * 在**已验证**的层里取能力最强的一层；未验证的层不自动启用。
 * L4（[PTY]）是**兜底不变量**——任何情况下不弱于今天，这是
 * 「任意 AI CLI 都能被手机指挥」这条核心承诺的保障。
 */
enum class AgentIntegration(
    val id: String,
    val approvals: ApprovalMode,
    val cost: CostMode,
    val verified: Boolean = true,
) {
    /**
     * L2：Claude Code hooks。走 CLI 自身协议（PreToolUse / PermissionRequest），
     * 拿到**结构化审批**——批准前能看到完整命令文本。
     */
    CLAUDE_HOOKS("claude-hooks", ApprovalMode.STRUCTURED, CostMode.NONE),

    /**
     * L4：PTY + tmux 兜底。任意 CLI 可用，但审批只能靠往终端注入按键，
     * Client客户端无法呈现可点的批准入口。
     */
    PTY("pty", ApprovalMode.KEYSTROKE, CostMode.NONE),
    ;

    fun toCapabilities(): Capabilities = Capabilities(
        integration = id,
        verified = verified,
        approvals = approvals.wire,
        cost = cost.wire,
        host = localHostName(),
        desktop = hasDesktop(),
        screenBlank = dev.aircontrol.daemon.screenshot.ScreenCapture.blankDetected,
        // ⭐ 配上"为什么" ✓（2026-10-01 加 ✓）—— 见 Capabilities.screenBlankReason 的注释 ✓。
        screenBlankReason = dev.aircontrol.daemon.screenshot.ScreenCapture.blankReason,
        tmux = hasTmux(),
    )

    /**
     * 这台机器有没有图形界面。
     *
     * 用 AWT 自己的判定（它已经探测过了），而不是猜操作系统 ——
     * **Linux 也可以有桌面**，**Windows 也可以是 Server Core**，
     * 按系统名去猜一定会猜错。见 [ScreenCapture] 的 warmup。
     */
    /**
     * 有没有 tmux（会话管理）。
     *
     * 直接问一次 `tmux -V` —— 比查 PATH 可靠：PATH 里有但跑不起来（权限、
     * 架构不匹配）的情况也存在。
     *
     * ⚠️⚠️ **但不能裸写 `tmux`** ✗✓（2026-09-26 修 ✓，用户指正 ✓）：
     * ① 我们**自己装的那份在托管目录里**（`~/.aircontrol/bin/tmux.exe` ✓），
     *    裸写 PATH 上的 `tmux` **看不见它** ✗ → 手机会一直挂着
     *    「Server服务端没有 tmux」的提示 ✓，而Server服务端那边**会话管理明明是好的** ✓✓
     *    （真机实测就是这么对不上的 ✗）；
     * ② Windows 上那个东西叫 **psmux** ✓（tmux 本身没有 Windows 版 ✓）——
     *    名字与查找顺序都在 [Tmux.executable] 里一处说了算 ✓。
     */
    private fun hasTmux(): Boolean =
        runCatching {
            // ⚠️ **别用裸 `tmux`** ✗✓（2026-09-26 修，用户实测"有 tmux 却提示没有" ✓）：
            // 裸名字走的是**Server服务端自己的 PATH** ✗ —— 被 launchd/ssh 拉起时那个 PATH 很窄 ✓，
            // 于是"装了也说没有" ✓。改用项目自己的解析器 ✓（它现在也会补查 Homebrew 等位置 ✓）。
            val exe = dev.aircontrol.daemon.terminal.Tmux.executable(
                java.nio.file.Path.of(System.getProperty("user.home")),
            ) ?: return false
            ProcessBuilder(exe, "-V").redirectErrorStream(true).start().waitFor() == 0
        }.getOrDefault(false)

    private fun hasDesktop(): Boolean =
        !dev.aircontrol.daemon.screenshot.ScreenCapture.headlessDetected

    /** 宿主名：多机器时手机靠它区分是哪一台（用户可读，比 IP 友好）。 */
    private fun localHostName(): String =
        runCatching { java.net.InetAddress.getLocalHost().hostName }
            .getOrNull()
            ?.substringBefore('.')   // 去掉 .local / .lan 之类后缀
            ?.takeIf { it.isNotBlank() }
            ?: System.getenv("HOSTNAME").orEmpty()
}

/** 审批能力的形态；手机据此决定是否显示批准按钮。 */
enum class ApprovalMode(val wire: String) {
    /** 结构化：手机可以直接批准/拒绝，且能拿到完整请求内容。 */
    STRUCTURED("structured"),

    /** 只能注入按键：手机要提示用户「请在终端里确认」。 */
    KEYSTROKE("keystroke"),

    /** 完全不可用。 */
    NONE("none"),
}

/** 成本/token 可见性。 */
enum class CostMode(val wire: String) {
    /** CLI 自己上报，我们照实显示。 */
    REPORTED("reported"),

    /** 拿不到——不显示，而不是显示 0。 */
    NONE("none"),
}
