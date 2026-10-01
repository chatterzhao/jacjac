package dev.aircontrol.daemon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 环境自检的测试。
 *
 * 重点不是"能不能跑"，而是**判断对不对**：
 * Tailscale 的地址段、内网判定、以及"非交互时绝不该提问"。
 */
class PreflightTest {

    @Test
    fun `跑得起来，且形状完整`() {
        val r = Preflight.inspect()
        assertTrue(r.advice.isNotEmpty(), "总要给出建议——空白的自检等于没有")
        assertTrue(r.reach in Preflight.Reach.entries.toTypedArray())
    }

    @Test
    fun `查地址的命令只在"一个地址都没有"时才给`() {
        // ⚠️ **这条断言 2026-09-26 改过** ✗✓（用户提的"打印信息重复、该分层"✓）：
        // 原来要求"无论检测到什么，建议里都要有查地址的命令" ✓ ——
        // 而地址**已经列在「连接信息」那张卡里**了 ✓（还标了哪条最快 ✓），
        // 再念一遍命令就是**同一件事说两遍** ✗。
        // 现在：**有可用地址时不给命令** ✓；**只剩回环时才教他怎么查** ✓。
        val withAddresses = Preflight.advice(
            Preflight.Reach.TAILSCALE,
            lan = listOf("192.168.43.160"),
            ts = listOf("100.98.221.122"),
            pub = emptyList(),
        ).joinToString("\n")
        assertFalse(
            withAddresses.contains("ipconfig getifaddr") || withAddresses.contains("ip -4 addr"),
            "有地址时不该再给查地址的命令（那是重复 ✗）：\n$withAddresses",
        )
        assertFalse(
            withAddresses.contains("192.168.43.160") || withAddresses.contains("100.98.221.122"),
            "地址已经在卡片里了，建议里不该再念一遍 ✗：\n$withAddresses",
        )
        assertTrue(
            withAddresses.contains("Tailscale"),
            "但**Client客户端也要装 Tailscale** 这句必须留着 —— 那是卡片给不出的动作 ✓：\n$withAddresses",
        )

        val noAddress = Preflight.advice(
            Preflight.Reach.LAN_ONLY,
            lan = emptyList(),
            ts = emptyList(),
            pub = emptyList(),
        ).joinToString("\n")
        assertTrue(
            noAddress.contains("ipconfig getifaddr") || noAddress.contains("ip -4 addr") ||
                noAddress.contains("ipconfig | findstr"),
            "**一个地址都没找到**时必须给查地址的命令，否则用户无从下手 ✗：\n$noAddress",
        )
    }

    @Test
    fun `局域网场景会说清'同一个 Wi-Fi 才行'`() {
        // 这是最常见的"就是连不上"：手机在 4G、电脑在内网。
        // 不说清楚的话，用户只会以为软件坏了。
        val r = Preflight.inspect()
        if (r.reach == Preflight.Reach.LAN_ONLY) {
            val joined = r.advice.joinToString("\n")
            assertTrue(joined.contains("同一个"), "局域网场景必须点明「同一个网络」这个前提")
        }
    }

    @Test
    fun `局域网地址判定——192_168 和 10_ 都算内网`() {
        // 直接测分类逻辑的边界：这些必须落进 lan，而不是 public。
        // （用真实 inspect 的结果断言，比构造假网卡简单且更贴近实际。）
        val r = Preflight.inspect()
        for (ip in r.lanIps) {
            assertTrue(
                ip.startsWith("192.168.") || ip.startsWith("10.") ||
                    ip.startsWith("172.") || ip.startsWith("169.254."),
                "$ip 不该被当成内网地址",
            )
        }
        // 反过来：Tailscale 段（100.64-127）绝不能出现在 lan 里
        for (ip in r.tailscaleIps) {
            assertTrue(ip.startsWith("100."), "$ip 不是 Tailscale 段")
            val second = ip.split('.').getOrNull(1)?.toIntOrNull() ?: -1
            assertTrue(second in 64..127, "$ip 不在 100.64.0.0/10 里")
        }
    }

    @Test
    fun `非交互环境下不会去提问——AI 场景没人回答会卡死`() {
        // 测试进程本身通常没有 console，正好覆盖"非交互"这一支。
        // 关键在于：print(interactive=false) 的输出里**不能有问句**。
        val r = Preflight.inspect()
        val buf = java.io.ByteArrayOutputStream()
        val old = System.out
        try {
            System.setOut(java.io.PrintStream(buf, true, "UTF-8"))
            Preflight.print(r, interactive = false)
        } finally {
            System.setOut(old)
        }
        val out = buf.toString("UTF-8")
        assertFalse(
            out.contains("要我帮你装") || out.contains("吗？"),
            "非交互模式不该出现提问：\n$out",
        )
    }

    @Test
    fun `缺 tmux 时会说清后果和怎么装，而不是只报一句缺`() {
        val r = Preflight.inspect().copy(hasTmux = false)
        val buf = java.io.ByteArrayOutputStream()
        val old = System.out
        try {
            System.setOut(java.io.PrintStream(buf, true, "UTF-8"))
            Preflight.print(r, interactive = true)
        } finally {
            System.setOut(old)
        }
        val out = buf.toString("UTF-8")
        // 说清"什么会坏"而不是"缺个东西"
        assertTrue(out.contains("E004"), "要说清用不了什么：\n$out")
        // ⚠️ **安装指引是"按本机平台给"** ✓✓（2026-09-26 修 ✓，见 roadmap #39 ✓）：
        // 原来要求**三个平台的命令都打印** ✗（`brew`/`apt`/`dnf` 一起上 ✓）——
        // 而 Windows 上给用户看 `brew install tmux` 是**噪音** ✗（敲了只会得到"命令不存在" ✓）。
        // 现在产品按平台给一条**能走通**的路 ✓，所以断言也跟着按平台来 ✓ —— 判据没变松 ✓：
        // **那一条必须真的说清怎么装** ✓。
        //
        // ⚠️⚠️ **Windows 那一条 2026-09-26 又改了一次** ✗✓（用户指正 ✓）：
        // 原来断言的是「必须指到 WSL」✗ —— 那是**方向错了** ✓：WSL 里的 tmux 管的是
        // WSL 里的 Linux 进程 ✓，而我们要托管的是 **PowerShell / cmd 会话** ✓。
        // 现在 Windows 上的正路是 **psmux** ✓（原生 Windows tmux ✓，我们逐条实测过 ✓）。
        val os = System.getProperty("os.name").orEmpty()
        when {
            os.startsWith("Win", ignoreCase = true) -> {
                assertTrue(
                    out.contains("psmux"),
                    "Windows 上必须给 psmux 那条路（原生、能托管 PowerShell 会话）✓：\n$out",
                )
                assertFalse(
                    out.contains("wsl --install"),
                    "**别再教人去 WSL** ✗ —— 那边的 tmux 管不了 Windows 会话，方向是错的 ✓：\n$out",
                )
            }
            os.startsWith("Mac", ignoreCase = true) ->
                assertTrue(out.contains("brew install tmux"), "macOS 上要给 brew 那条 ✓：\n$out")
            else -> {
                assertTrue(out.contains("apt install tmux"), "Debian/Ubuntu 上要给 apt 那条 ✓：\n$out")
                assertTrue(out.contains("dnf install tmux"), "RHEL 系上要给 dnf 那条 ✓：\n$out")
            }
        }
    }
}

/**
 * 「这条网卡算不算虚拟的」—— 决定连接卡里推荐哪个局域网地址。
 *
 * ## 为什么值得测
 *
 * 实测（Windows 10 22H2，装过 WSL）：连接卡把局域网地址推荐成了
 * **`172.24.48.1`**（`vEthernet (WSL)` 虚拟交换机），而真正能用的是
 * `192.168.43.160`。地址看着完全像局域网，**但只有宿主机自己能连** ——
 * 手机照着填必然失败，而用户完全不知道为什么。
 *
 * 反过来，**漏判只是多一条没用的地址；误判掉真网卡，用户就少一条能用的路**。
 * 所以下面既测"该排掉的排掉了"，也测"真网卡一个都不能被误伤"。
 */
class VirtualNicTest {

    @Test
    fun `认得出常见的虚拟网卡`() {
        val virtual = listOf(
            "vEthernet (WSL)",                       // Windows 上实测踩到的那个
            "vEthernet (Default Switch)",            // Hyper-V
            "Hyper-V Virtual Ethernet Adapter",
            "VirtualBox Host-Only Ethernet Adapter",
            "VMware Network Adapter VMnet1",
            "Docker Bridge",
            "vboxnet0",
            "bridge0",
            // 注：`lo0` 这类回环**不在这里** —— 它在更上层就被 `!isLoopback` 滤掉了，
            // 轮不到这个函数（先前把它写进期待值是我测试写错了）。
        )
        for (name in virtual) {
            assertTrue(Preflight.looksVirtualNic(name), "「$name」应当被判为虚拟网卡")
        }
    }

    /** **真网卡一个都不能误伤** —— 误判的代价是用户少一条能用的路。 */
    @Test
    fun `真网卡不会被误判`() {
        val real = listOf(
            "en0",                                   // macOS 有线/无线
            "en1",
            "Wi-Fi",
            "Ethernet",
            "以太网",
            "Realtek PCIe GbE Family Controller",
            "Intel(R) Wi-Fi 6 AX201 160MHz",
            "utun3",                                 // ⚠️ 见下
        )
        for (name in real.filter { it != "utun3" }) {
            assertFalse(Preflight.looksVirtualNic(name), "「$name」是真网卡，不该被排掉")
        }
    }

    /**
     * ⚠️ **`utun*` 故意不在排除列表里。**
     *
     * macOS 上 Tailscale 的接口就是 `utun*`。要是在网卡层面把它滤掉，
     * Tailscale 检测直接废掉 —— 所以虚拟网卡的判断**只在「这条地址算不算
     * 局域网」那一步用**，不在整个循环里用（见 `Preflight.inspect` 的注释）。
     */
    @Test
    fun `utun 不算虚拟网卡 否则会废掉 Tailscale 检测`() {
        assertFalse(
            Preflight.looksVirtualNic("utun3"),
            "macOS 的 Tailscale 接口就是 utun*，滤掉它 Tailscale 就检测不到了",
        )
    }

    @Test
    fun `空名字不炸`() {
        assertFalse(Preflight.looksVirtualNic(""))
    }
}
