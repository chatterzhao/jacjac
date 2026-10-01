package dev.aircontrol.daemon.setup

import dev.aircontrol.daemon.terminal.TmuxConfig
import dev.aircontrol.daemon.terminal.TmuxInstaller
import java.nio.file.Path

/**
 * `daemon deps` —— 把环境依赖摊开给用户看，并且能装。
 *
 * ## 为什么要有这个界面
 *
 * tmux / Tailscale 都是**可选**的：没有它们，AirControl 照样跑，只是**少几个能力**。
 * 但"可选"这件事对用户来说最容易被误读成两种极端 ——
 * 要么以为不装就没法用（于是被劝退），要么以为没用（于是永远享受不到）。
 *
 * 所以这个界面**必须正面回答**：它是什么、有它能做什么、没有它少什么。
 * 见 [Dependency] 的注释。
 *
 * ## 两种调用方式
 *
 * - `daemon deps` —— 只看（**只读，不联网、不改任何东西**）
 * - `daemon deps install` —— 把能装的装上（tmux），并顺手把推荐配置安排好
 *
 * ⚠️ 和 `daemon setup` 一样，**这是Server服务端本地入口，不是 `/ws` 上的消息** ——
 * 它会往用户机器上装东西。理由见 [TmuxInstaller] 的注释。
 */
object DepsCli {

    fun run(args: List<String>): Int {
        val home = Path.of(System.getProperty("user.home"))
        return when (args.firstOrNull() ?: "status") {
            "status", "list" -> {
                print(home)
                0
            }
            "install" -> install(home)
            else -> {
                println("用法：daemon deps [status|install]")
                2
            }
        }
    }

    /** 只看：把每一项的作用与能力摊开。 */
    fun print(home: Path = Path.of(System.getProperty("user.home"))) {
        val deps = Dependencies.all(home)
        println()
        println("── 环境依赖 ─────────────────────────────────────────────")
        println("这些都是可选的：没有也能用，只是会少几个能力。")
        println()
        deps.forEach { dep ->
            val mark = if (dep.present) "✓ 已安装" else "— 未安装"
            println("  $mark  ${dep.name}")
            // ★ **一句简短的话 + 项目主页** ✓✓（2026-09-26 用户点名要的 ✓）：
            // 我们可能会替用户装它 ✓ —— 那他有**权知道这是什么、来自哪里** ✓
            //（尤其 Windows 上那个是第三方 psmux ✓，我们钉版本、走官方 release ✓）。
            println("      ${dep.oneLiner}")
            println("      主页    ${dep.url}")
            println("      作用    ${dep.role}")
            if (dep.present) {
                dep.gives.forEach { println("      能做    $it") }
            } else {
                println("      没有它  —— 这些做不到：")
                dep.missingCapabilities.forEach { println("                · $it") }
                if (dep.installable) {
                    println("      怎么装  `daemon deps install` 可以直接帮你装（不用管理员权限）")
                }
                dep.manualHint?.let { println("      或者    $it") }
            }
            println()
        }
        println("────────────────────────────────────────────────────────")
        println()
    }

    /**
     * 把能自动装的装上，并**顺手把推荐配置安排好**。
     *
     * 全程不提问 —— 所以 `install.sh` 能在装完Server服务端之后直接调它，
     * 让用户"装完就是配好的"。
     *
     * 装不上**不是错误**：只报告，返回 0。没有 tmux 只是少几个能力，
     * 不该让安装脚本整体失败（那会让用户以为 AirControl 装坏了）。
     */
    fun install(home: Path = Path.of(System.getProperty("user.home"))): Int {
        val dep = Dependencies.tmux(home)

        if (dep.present) {
            println("==> ${dep.name} 已经装好了，跳过下载")
            // ⚠️⚠️ **"跳过下载"不等于"什么都不用做"** ✗✓（2026-09-27 实测踩到 ✓）：
            // 这里原来直接 return ✓ —— 于是**已经装好的机器永远拿不到新补齐的别名** ✗。
            // 具体后果：主名从 `tmux.exe` 改成 `psmux.exe` 之后 ✓，
            // 老用户的目录里仍然只有 `tmux.exe` ✓，他敲 `psmux` 会说"没这个命令" ✓ ——
            // 而这台机器**明明是装好的** ✓✓（正是本项目最忌讳的"装好了却用不上" ✗）。
            // 所以这条路也要把别名补一遍 ✓（幂等：已经有了就覆盖成同一份内容 ✓）。
            val made = TmuxInstaller.ensureAliases(home)
            if (made.isNotEmpty()) {
                println("    顺便把别名补齐了：${made.joinToString("、") { it.fileName.toString() }}")
            }
            ensureConfig(home)
            return 0
        }
        if (!dep.installable) {
            println("==> 本机平台没有官方构建，跳过。")
            println("    没有 ${dep.name} 也能用，只是少了：${dep.missingSummary}")
            println("    主页：${dep.url}")
            return 0
        }

        // ★ **装之前先把"这是什么、从哪来"说清楚** ✓✓（2026-09-26 用户点名要的 ✓）：
        // 一句简短的话 + **项目主页** ✓ —— 我们替用户装的是**第三方**二进制 ✓
        //（Windows 上是 psmux ✓），这件事必须说得出口 ✓。
        println("==> 装 ${dep.name}")
        println("    ${dep.oneLiner}")
        println("    项目主页：${dep.url}")

        // 包里捎带的那份**优先** —— 用它就完全不需要网络。
        // 这很重要：GitHub 在国内时通时断，而这一步是替用户做的。
        val bundled = runCatching { TmuxInstaller.bundledTarball() }.getOrNull()

        // ⚠️ **有包内自带的时候不要去问网络。** 问一次 GitHub API 要 30 秒超时，
        //    而那个结果我们根本用不上 —— 在国内就是让用户白等半分钟。
        val plan = if (bundled != null) {
            println("    用包里自带的那份（不需要联网）：${bundled.fileName}")
            null
        } else {
            println("    包里没带，得从 GitHub 下官方构建（国内可能很慢或连不上）…")
            TmuxInstaller.plan().also { p ->
                if (p != null) println("    官方版本 ${p.tag}，产物 ${p.asset}")
            }
        }

        val installed = TmuxInstaller.installDetailed(plan, home)
        if (!installed.ok) {
            println("    ✗ 没装上：${installed.reason}")
            println("      不影响使用，只是少了：${dep.missingSummary}")
            println("      想自己装：${dep.manualHint}")
            println("      项目主页：${dep.url}")
            return 0
        }
        println("    ✓ 已装到 ${installed.installed}")

        ensureConfig(home)
        return 0
    }

    /** 把推荐设置安排好 —— 装完 tmux 之后紧接着做，用户不用再管。 */
    private fun ensureConfig(home: Path) {
        println("==> 写推荐配置（鼠标滚动、历史行数、ESC 延迟等）…")
        val result = runCatching { TmuxConfig.apply(home) }.getOrNull()
        if (result == null) {
            println("    ✗ 写配置失败，不影响它本身能否使用")
            return
        }
        println("    设置文件 ${TmuxConfig.settingsPath(home)}")
        println("    ${result.note}（${result.configFile}）")
        result.backup?.let { println("    改前的备份：$it") }
    }
}
