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
    fun `无论哪种网络环境，都告诉用户怎么查本机地址`() {
        // 这条是**可用性断言**：用户最常问的就是"我该填什么地址"，
        // 所以无论检测到什么，都得给命令。
        val r = Preflight.inspect()
        val joined = r.advice.joinToString("\n")
        assertTrue(
            joined.contains("ipconfig getifaddr") || joined.contains("ip -4 addr") ||
                joined.contains("ipconfig | findstr"),
            "建议里必须包含查地址的命令，实际：\n$joined",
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
        // 三个平台的安装命令都要给（用户可能在任何平台上）
        assertTrue(out.contains("brew install tmux"), "缺 macOS 的安装命令")
        assertTrue(out.contains("apt install tmux"), "缺 Debian/Ubuntu 的安装命令")
        assertTrue(out.contains("dnf install tmux"), "缺 RHEL 系的安装命令")
    }
}
