package dev.aircontrol.daemon

import java.net.Inet4Address
import java.net.Inet6Address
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
        /** Tailscale 的 **IPv4** 地址 —— 这个才适合放进"照抄"的连接卡。 */
        val tailscaleIps: List<String>,
        val publicIps: List<String>,
        val hasTmux: Boolean,
        /** 给用户看的建议行（已经排好序）。 */
        val advice: List<String>,
        /**
         * 只有 IPv6 的 Tailscale 地址（一般没有）。
         *
         * **不放进连接卡**：`fd7a:115c:a1e0::a037:8852` 有 26 个字符，
         * 让人在手机上抄这个不现实 ✗ —— 连接的可行性不等于可用的交互。
         * 只在建议里提一句"你还有 v6 地址"。
         */
        val tailscaleV6Only: List<String> = emptyList(),
    )

    fun isInteractive(): Boolean = System.console() != null

    /**
     * 跑一遍检测。不提问、不改系统。
     *
     * ⚠️ **公网地址必须问外面，不能只看网卡。**
     *
     * 云服务器（腾讯云 / AWS / 阿里云…）的公网 IP 是 **NAT 映射**的，
     * **网卡上只有内网地址**（实测：一台腾讯云机器网卡上是 `10.x.x.x`，
     * 而它的公网是 `1.x.x.x`）。所以"扫网卡找公网"这套在云上**永远查不到** ✗
     *
     * 第一版就是这么写的，于是云服务器的连接卡里**没有公网那一行** ——
     * 而"能公网直连"恰恰是云服务器相对家用电脑最大的优势，正是最该显示的那条。
     *
     * 代价：要往外发一个请求（把本机 IP 暴露给那个服务）。这是**可选**的，
     * 拿不到就留空 —— 内网和 Tailscale 那两条路照样能用。
     */
    fun inspect(probePublic: Boolean = true): Report {
        val lan = mutableListOf<String>()
        val ts = mutableListOf<String>()
        val tsV6 = mutableListOf<String>()
        val pub = mutableListOf<String>()

        runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .forEach { ni ->
                    ni.inetAddresses.toList().forEach { a ->
                        val ip = a.hostAddress?.substringBefore('%') ?: return@forEach   // 去掉 %en0 这类 scope
                        when {
                            // Tailscale：IPv4 是 100.64.0.0/10（CGNAT 段），
                            // IPv6 是 fd7a:115c:a1e0::/48。
                            //
                            // ⚠️ **不能只看 IPv4**：实测本机就同时有 Tailscale 的 v4 和 v6，
                            // 而有些环境下只有 v6（比如运营商做了 CGNAT）。
                            // 只看 v4 的话，那种机器会被判成"没有 Tailscale" ✗
                            a is Inet4Address && ip.startsWith("100.") && tailscaleOctet(ip) in 64..127 ->
                                ts.add(ip)
                            a is Inet6Address && ip.startsWith("fd7a:115c:a1e0:") ->
                                tsV6.add(ip)
                            a is Inet4Address && a.isSiteLocalAddress &&
                                !isVirtualNic(ni) -> lan.add(ip)
                            a.isLoopbackAddress || a.isLinkLocalAddress -> {}
                            // 别的 IPv6 大多是链路本地/临时地址，写进连接卡只会让人困惑。
                            // 这些**只收 IPv4** —— 用户要在手机上手输，v6 太长了。
                            a is Inet6Address -> {}
                            a is Inet4Address -> pub.add(ip)
                        }
                    }
                }
        }

        // 网卡上"看起来像公网"的地址**不算数**（多半是多播/隧道地址）。
        // 真的公网地址只能问外面。
        val realPublic = if (probePublic) queryPublicIp() else null

        val hasTmux = runCatching {
            // ⚠️⚠️ **别用裸 `tmux`** ✗✓（2026-09-26 修，用户实测：「当前服务端有 tmux，但是提示没有」✓）：
                // 裸名字走的是**执行端自己的 PATH** ✗ —— 执行端常被 launchd / ssh / 计划任务拉起 ✓，
                // 那种 PATH **极窄**（实测不含 `/opt/homebrew/bin` ✗），而 Apple Silicon 上
                // Homebrew 的 tmux 恰好装在那儿 ✓ → 于是"装了也说没有" ✗✓。
                // 用项目自己的解析器 ✓（它先查 PATH ✓，再补查 Homebrew / MacPorts 等常见位置 ✓，
                // 并且会认我们自己随包带的那份 ✓）。用 `run { }` 是为了**放在表达式位置也成立** ✓。
                run {
                    val tmuxExe = dev.aircontrol.daemon.terminal.Tmux.executable(
                        java.nio.file.Path.of(System.getProperty("user.home")),
                    )
                    tmuxExe != null &&
                        ProcessBuilder(tmuxExe, "-V").redirectErrorStream(true).start().waitFor() == 0
                }
        }.getOrDefault(false)

        val publicList = realPublic?.let { listOf(it) } ?: emptyList()

        val reach = when {
            ts.isNotEmpty() || tsV6.isNotEmpty() -> Reach.TAILSCALE
            publicList.isNotEmpty() -> Reach.PUBLIC
            else -> Reach.LAN_ONLY
        }

        return Report(
            reach, lan.distinct(), ts.distinct(), publicList, hasTmux,
            advice(reach, lan, ts, publicList),
            // 只有"没有 v4 可用"时才把 v6 单独提一下
            if (ts.isEmpty()) tsV6.distinct() else emptyList(),
        )
    }

    /**
     * 问外面"我的公网 IP 是多少"。
     *
     * 串行试几个服务，**总预算 4 秒**（每个 1.5 秒）—— 启动不能被它拖住，
     * 拿不到就返回 null，界面上少一行而整个程序照常跑。
     *
     * 选的都是只回纯文本的轻量端点（不用 JSON 解析，也少一层出错的可能）。
     */
    private fun queryPublicIp(): String? {
        val endpoints = listOf(
            "https://api.ipify.org",
            "https://ifconfig.me/ip",
            "https://ipv4.icanhazip.com",
        )
        for (url in endpoints) {
            val got = runCatching {
                val p = ProcessBuilder("curl", "-fsS", "--max-time", "2", url)
                    .redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText().trim()
                if (p.waitFor() == 0) out else ""
            }.getOrNull().orEmpty()
            // 只接受"看起来是 IPv4"的返回：有些网络环境下 curl 拿到的是
            // 运营商/门户的 HTML 页面，那种东西塞进连接卡里毫无意义。
            if (got.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))) return got
        }
        return null
    }

    private fun tailscaleOctet(ip: String): Int =
        ip.split('.').getOrNull(1)?.toIntOrNull() ?: -1

    private fun advice(
        reach: Reach,
        lan: List<String>,
        ts: List<String>,
        pub: List<String>,
    ): List<String> = buildList {
        when (reach) {
            Reach.TAILSCALE -> {
                if (ts.isNotEmpty()) {
                    add("检测到 Tailscale 地址 ${ts.first()} —— 手机也用这个地址最稳。")
                } else {
                    add("检测到 Tailscale（只有 IPv6 地址）—— 手机端也要装并登录同一账号。")
                }
                add("手机端也要装 Tailscale 并登录同一个账号，否则连不上。")
                if (lan.isNotEmpty()) {
                    add("如果手机和这台机器在同一个 Wi-Fi，也可以用局域网地址 ${lan.first()}（通常更快）。")
                }
            }
            Reach.PUBLIC -> {
                add("这台机器有公网地址 ${pub.first()}（手机在任何网络都能连它）。")
                add("  但还要确认这个端口真的放行了：")
                add("    · 云服务器 → 安全组 / 防火墙规则里放行本端口")
                add("    · 家里路由器 → 做端口转发")
                add("  不确定的话，也可以用 Tailscale，那条路不用碰网络配置。")
            }
            Reach.LAN_ONLY -> {
                add("只检测到局域网地址 ${lan.firstOrNull() ?: "（无）"}。")
                add("  · 手机和这台机器在同一个 Wi-Fi → 直接填这个地址就能连。")
                add("  · 手机在 4G/5G 或在别处 → 连不上，这不是软件的问题。")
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
     * 是不是**虚拟网卡**的地址（WSL / Hyper-V / Docker / VMware / VirtualBox…）。
     *
     * ## 为什么必须排除
     *
     * 实测（Windows 10 22H2，装过 WSL）：连接卡把局域网地址推荐成了
     * **`172.24.48.1`** —— 那是 `vEthernet (WSL)` 这个虚拟交换机的地址。
     * 它在 RFC1918 里、看着完全像局域网，但**只有宿主机自己能连**：
     *
     *     真正的局域网地址是 192.168.43.160
     *     连接卡却让人填 172.24.48.1  ← 手机必定连不上，且用户不知道为什么
     *
     * ## 为什么只看名字，而且**只在判局域网时**用它
     *
     * - Java 的 `isVirtual()` 在这些适配器上返回 false（它们是"真"网卡），所以只能看名字。
     * - ⚠️ **不能在整个网卡层面过滤**：macOS 上 Tailscale 的接口就是 `utun*`，
     *   滤掉它 Tailscale 检测直接废掉。所以只在「这条地址算不算局域网」那一步用。
     *
     * 宁可漏判也不要误判：漏判只是连接卡上多一条没法用的地址；
     * 误判掉真网卡，用户就少一条**能用**的路。
     */
    private fun isVirtualNic(ni: NetworkInterface): Boolean {
        val name = runCatching { ni.displayName }.getOrNull()
            ?: runCatching { ni.name }.getOrNull().orEmpty()
        return looksVirtualNic(name)
    }

    /**
     * [isVirtualNic] 的纯函数形态 —— 把名字判断摘出来才测得到
     *（`NetworkInterface` 造不出假对象，只能真插一块网卡）。
     */
    internal fun looksVirtualNic(nicName: String): Boolean {
        val name = nicName.lowercase()
        if (name.isEmpty()) return false
        return VIRTUAL_NIC_HINTS.any { it in name }
    }

    /** 虚拟网卡名字里的特征词。见 [isVirtualNic] 的说明。 */
    private val VIRTUAL_NIC_HINTS = listOf(
        "vethernet",   // Hyper-V 的 vEthernet (...)，WSL2 用的就是它
        "hyper-v",
        "virtualbox",
        "vbox",
        "vmware",
        "docker",
        "wsl",
        "loopback",
        "bridge",
    )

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
            println("[daemon]    能连、能用单会话，但会话管理用不了：")
            println("[daemon]    新建/切换/重开会话、以及「打开一个智能体」都会报 E004。")
            println("[daemon]    想用就装一个（不用重装本程序）：")
            // ⚠️ **Windows 要单独说。**
            //
            // 原来这里只列 macOS / Debian / RHEL 三条 —— 而在**真的 Windows 上跑**
            // 才发现（2026-09-22，用 SSH 连一台 Windows 10 实测）：
            // **tmux 没有原生 Windows 版**，那三条命令一条都用不上，
            // 于是 Windows 用户被晾在"想用就装一个"这句后面，不知道该装什么 ✗。
            val onWindows = System.getProperty("os.name").orEmpty().startsWith("Win", ignoreCase = true)
            if (onWindows) {
                println("[daemon]      Windows: 没有原生 tmux —— 要用会话管理，就在 WSL 里跑执行端：")
                println("[daemon]               wsl --install   然后进 WSL 装 tmux（sudo apt install tmux）")
                println("[daemon]      不折腾也行：能连、单会话可用（就是上面那两条限制）。")
                // ⚠️ **第一次启动的防火墙询问**（2026-09-25 加 ✓）—— 这一条是**用户必然会遇到**的 ✓：
                //
                // 执行端一监听端口，Windows 就会弹「Windows Defender 防火墙已阻止此应用的部分功能」✓
                //（对象是 `OpenJDK Platform binary` ✓，也就是我们自己 ✓）。
                // 实测踩到的后果**比"连不上"更阴** ✗✓：那个对话框**是更高完整性级别的窗口** ✓，
                // 它一出现就**占着前台** ✓ → 手机上点击/打字**全落到它身上** ✗，
                // 而**我们这边日志一切正常** ✓（`SendInput` 返回值也是满的 ✓）——
                // 看起来就像"功能坏了" ✓，其实是"你先回答一下那个弹窗" ✓。
                println("[daemon] ⚠️ 第一次在 Windows 上跑，系统会弹一次防火墙询问：")
                println("[daemon]     请点「允许访问」，否则手机连不上；")
                println("[daemon]     而且那个弹窗会**占着前台**，手机上的点击/打字会落到它身上（看起来像没反应）。")
            } else {
                println("[daemon]      macOS:              brew install tmux")
                println("[daemon]      Debian/Ubuntu:      sudo apt install tmux")
                println("[daemon]      RHEL/CentOS/OpenCloudOS: sudo dnf install tmux")
            }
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
