package dev.aircontrol.daemon

import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 启动自检 —— **在用户遇到问题之前，先把话说明白**。
 *
 * ## 为什么要它
 *
 * 实测里最常见的三种"就是连不上"：
 *
 * 1. **手机在 4G/5G，电脑在家里的内网** —— 两边根本不在一个网络里，
 *    再怎么试地址都没用。用户不知道，只会以为软件坏了。
 * 2. **没有 tmux** —— 能连，但会话管理用不了。不预先说，
 *    用户点了「新建会话」看到 `E004` 会以为是 bug。
 * 3. **手机上没有 Tailscale** —— 电脑装了、手机没装，照样连不上，
 *    而用户会以为是自己装错了。
 *
 * 这三件事**都能在启动时判断**，所以没有理由让用户去猜。
 *
 * ## 两种模式
 *
 * - **交互式**（人在终端前）：可以问 "要我帮你装 tmux 吗？"
 * - **非交互式**（AI 执行、CI、`nohup`）：**只报告，不提问** ✗
 *
 * 判断依据是 `System.console()` 是否为 null —— `nohup`/管道/CI 下它是 null。
 * **非交互却去问问题是最糟的**：AI 场景下没人回答，程序会卡在那儿直到超时。
 */
object Preflight {

    /** 网络环境，决定"该建议用户走哪条路"。 */
    enum class Reach {
        /** 只有内网地址 —— 手机同一个 Wi-Fi 能用，否则要用 Tailscale。 */
        LAN_ONLY,

        /** 有 Tailscale 地址（100.64.0.0/10）—— 推荐路径。 */
        TAILSCALE,

        /** 有公网地址且端口可能可达。 */
        PUBLIC,
    }

    data class Report(
        val reach: Reach,
        val lanIps: List<String>,
        val tailscaleIps: List<String>,
        val publicIps: List<String>,
        val hasTmux: Boolean,
        /** 给用户看的建议行（已经排好序）。 */
        val advice: List<String>,
    )

    fun isInteractive(): Boolean = System.console() != null

    /** 跑一遍检测。不提问、不改系统、不联网（公网地址只从网卡读，不做外部查询）。 */
    fun inspect(): Report {
        val lan = mutableListOf<String>()
        val ts = mutableListOf<String>()
        val pub = mutableListOf<String>()

        runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .forEach { ni ->
                    ni.inetAddresses.toList()
                        .filterIsInstance<Inet4Address>()
                        .forEach { a ->
                            val ip = a.hostAddress ?: return@forEach
                            when {
                                // Tailscale 的地址段是 100.64.0.0/10（CGNAT）
                                ip.startsWith("100.") && tailscaleOctet(ip) in 64..127 -> ts.add(ip)
                                a.isSiteLocalAddress || ip.startsWith("192.168.") ||
                                    ip.startsWith("10.") || ip.startsWith("172.") -> lan.add(ip)
                                a.isLoopbackAddress -> {}
                                else -> pub.add(ip)
                            }
                        }
                }
        }

        val hasTmux = runCatching {
            ProcessBuilder("tmux", "-V").redirectErrorStream(true).start().waitFor() == 0
        }.getOrDefault(false)

        val reach = when {
            ts.isNotEmpty() -> Reach.TAILSCALE
            pub.isNotEmpty() -> Reach.PUBLIC
            else -> Reach.LAN_ONLY
        }

        return Report(reach, lan.distinct(), ts.distinct(), pub.distinct(), hasTmux, advice(reach, lan, ts))
    }

    private fun tailscaleOctet(ip: String): Int =
        ip.split('.').getOrNull(1)?.toIntOrNull() ?: -1

    private fun advice(reach: Reach, lan: List<String>, ts: List<String>): List<String> = buildList {
        when (reach) {
            Reach.TAILSCALE -> {
                add("检测到 Tailscale 地址 ${ts.first()} —— **手机也用这个地址最稳**。")
                add("手机端也要装 Tailscale 并登录同一个账号，否则连不上。")
                if (lan.isNotEmpty()) {
                    add("如果手机和这台机器在同一个 Wi-Fi，也可以用局域网地址 ${lan.first()}（通常更快）。")
                }
            }
            Reach.PUBLIC -> {
                add("这台机器有公网地址，但**能不能连上还取决于是不是真的能穿进来**：")
                add("  路由器要做了端口转发，或者云服务器的防火墙/安全组放行了这个端口。")
                add("  不确定就先试局域网或 Tailscale —— 那条路不用配置网络。")
                add("手机端如果不在同一个网络，需要能访问这个公网地址。")
            }
            Reach.LAN_ONLY -> {
                add("只检测到局域网地址 ${lan.firstOrNull() ?: "（无）"}。")
                add("  · 手机和这台机器在**同一个 Wi-Fi** → 直接填这个地址就能连。")
                add("  · 手机在 4G/5G 或在别处 → **连不上**，这不是软件的问题。")
                add("    这种情况用 Tailscale：电脑和手机各装一个、登录同一账号，")
                add("    然后用 Tailscale 给这台机器的 100.x 地址。")
            }
        }
        add("")
        add("看本机地址的命令：")
        add("  macOS:   ipconfig getifaddr en0")
        add("  Linux:   ip -4 addr show | grep inet")
        add("  Windows: ipconfig | findstr IPv4")
    }

    /**
     * 把报告打出来。
     *
     * [interactive] 为 true 时**只多说一句**"要我帮你装 tmux 吗"，
     * 但**不在这里真的去装** —— 装系统包是改用户环境的事，
     * 交给他自己决定；这里的职责是**说清楚**，不是替他做决定。
     */
    fun print(report: Report, interactive: Boolean) {
        println()
        println("[daemon] ── 环境自检 ─────────────────────────────────────")
        if (!report.hasTmux) {
            println("[daemon] ⚠️ 没有 tmux")
            println("[daemon]    能连、能用单会话，但**会话管理用不了**：")
            println("[daemon]    新建/切换/重开会话、以及「打开一个大脑」都会报 E004。")
            println("[daemon]    想用就装一个（不用重装本程序）：")
            println("[daemon]      macOS:              brew install tmux")
            println("[daemon]      Debian/Ubuntu:      sudo apt install tmux")
            println("[daemon]      RHEL/CentOS/OpenCloudOS: sudo dnf install tmux")
            if (interactive) {
                println("[daemon]    （装完重新启动本程序即可，不需要别的操作。）")
            }
        } else {
            println("[daemon] ✓ tmux 已装 —— 会话管理可用")
        }
        report.advice.forEach { println("[daemon] $it") }
        println("[daemon] ─────────────────────────────────────────────────")
        println()
    }
}
