package dev.aircontrol.daemon.setup

import dev.aircontrol.daemon.Preflight
import java.nio.file.Path

/**
 * Server服务端本地的配置界面（终端里跑）。
 *
 * ## 为什么是终端界面而不是图形窗口
 *
 * Server服务端**可能跑在没有桌面的云主机上**（Sealos / 轻量云）。
 * 那种机器上弹不出窗口，但**一定有一个终端**。所以界面做成终端交互式，
 * 有桌面和没桌面都能用同一套。
 *
 * ## 这个类只管 IO
 *
 * 真正的活全在 [AiSetup] / [AiProfile] / [ShellConfig] 里，**它们都有单测**。
 * 这一层只负责问问题和打印，所以**薄到不值得测**——
 * 反过来，如果把逻辑写在这里，就没法测了。
 *
 * ## 唯一入口约束
 *
 * 这个类是**写配置的唯一入口**，而它**只被 `main()` 在本地调用**。
 * 绝不接进 `/ws` 的协议分派——理由见 [AiSetup] 的类注释（一条 RCE 链）。
 */
object AiSetupCli {

    private val TOOLS = AiProfile.Tool.entries.toList()
    private val PERMS = AiProfile.Permission.entries.toList()

    /** 从 `main` 进来。返回进程退出码。 */
    fun run(args: List<String>, home: Path = AiSetup.userHome()): Int {
        // 无参数的非交互调用 → 只打印现状，不提问。
        // 这样它能被脚本、CI、AI 安全地调用（没人回答问题会卡住）。
        val interactive = args.isEmpty() && PreflightInteractivity.isInteractive()

        if (!interactive) {
            printStatus(home)
            return 0
        }

        while (true) {
            println()
            println("=== AirControl 配置 ===")
            printStatus(home)
            println()
            println("  [1] 新增档案      [2] 删除档案")
            println("  [3] 同步别名      [4] 环境依赖（tmux 等）")
            println("  [0] 退出")
            print("选择: ")
            when (readLine()?.trim()) {
                "1" -> addProfile(home)
                "2" -> removeProfile(home)
                "3" -> sync(home)
                "4" -> depsMenu(home)
                "0", null -> return 0
                else -> println("  （不认识的选项）")
            }
        }
    }

    /**
     * 环境依赖那一屏。
     *
     * ## 为什么要放在这里
     *
     * tmux / Tailscale 都是**可选**的：没有它们 AirControl 照样跑，只是**少几个能力**。
     * 但"可选"最容易被误读成两个极端 —— 以为不装就没法用（被劝退），
     * 或者以为没用（于是永远享受不到）。
     *
     * 所以这一屏**正面回答**：它是什么、有它能做什么、没有它少什么（见 [Dependency]），
     * 并且**能装的当场就装**。装的是官方构建，不用 sudo、不用包管理器。
     *
     * 装完**顺手把推荐配置安排好**（tmux 的鼠标滚动、历史行数、ESC 延迟等）——
     * 用户不该为了"好用"再去研究一遍 tmux 配置。
     */
    private fun depsMenu(home: Path) {
        // 先摊开讲清楚：是什么、有它能做什么、没有它少什么
        DepsCli.print(home)

        val installable = Dependencies.all(home).filter { it.installable && !it.present }
        if (installable.isEmpty()) {
            println("  能自动装的都已经装好了。")
            print("  回车返回: ")
            readLine()
            return
        }

        println("  能帮你自动装：${installable.joinToString("、") { it.name }}")
        print("  现在装吗？[y/N] ")
        if (readLine()?.trim()?.lowercase() !in listOf("y", "yes", "是")) {
            println("  已跳过。想装随时回来选 [4]。")
            return
        }
        println()
        DepsCli.install(home)
        print("  回车返回: ")
        readLine()
    }

    // ── 打印现状 ──────────────────────────────────────────────────────────────

    private fun printStatus(home: Path) {
        val shells = ShellConfig.detectShells(home)
        println()
        if (shells.isEmpty()) {
            println("检测到的终端：一个都没有")
            println("  （别名没有地方可写——但档案本身仍然可以建）")
        } else {
            println("检测到的终端：")
            shells.forEach { sh ->
                val p = ShellConfig.resolveConfigPath(home, sh)?.toString() ?: "（需要运行时探测）"
                println("  · ${sh.displayName.padEnd(12)} $p")
            }
        }

        val profiles = AiProfile.list(home)
        println()
        if (profiles.isEmpty()) {
            println("已有档案：无")
        } else {
            println("已有档案：${profiles.size} 个")
            profiles.forEach { p ->
                println("  · ${p.name}")
                println("      ${p.tool.displayName} / ${p.provider} / ${p.model} / ${p.permission.displayName}")
            }
        }
        println()
        println("配置目录：${home.resolve(AiProfile.ROOT)}")
    }

    // ── 新增 ──────────────────────────────────────────────────────────────────

    private fun addProfile(home: Path) {
        println()
        println("--- 新增档案 ---")

        println("工具：")
        TOOLS.forEachIndexed { i, t -> println("  [${i + 1}] ${t.displayName}（${t.segment}）") }
        val tool = pick(TOOLS.size)?.let { TOOLS[it] } ?: return

        val provider = ask("提供商（如 ds）") ?: return
        val model = ask("模型（如 flash）") ?: return

        println("权限：")
        PERMS.forEachIndexed { i, p ->
            val warn = if (p == AiProfile.Permission.AUTO) "  ⚠️ 完全权限：AI 可以不经确认直接动手" else ""
            println("  [${i + 1}] ${p.displayName}$warn")
        }
        // **默认选第一个（ask，最保守的那个）**——危险档位必须显式选
        val perm = pick(PERMS.size, default = 1)?.let { PERMS[it] } ?: PERMS.first()

        val baseUrl = ask("API 地址（留空用默认）") ?: ""
        val apiKey = ask("API Key（留空则稍后自己配）") ?: ""

        val shells = pickShells(home) ?: return

        val spec = AiProfile.Spec(
            name = AiProfile.buildName(tool, provider, model, perm),
            tool = tool,
            provider = provider,
            model = model,
            permission = perm,
            baseUrl = baseUrl.ifBlank { null },
            apiKey = apiKey.ifBlank { null },
        )

        println()
        println("将创建：${spec.name}")
        if (perm == AiProfile.Permission.AUTO) {
            println("⚠️  这是完全权限档位——AI 在Server服务端可以不经确认直接操作。")
        }
        print("确认？[y/N] ")
        if (readLine()?.trim()?.lowercase() !in listOf("y", "yes")) {
            println("  已取消")
            return
        }

        val out = runCatching { AiSetup.save(spec, shells, home) }
            .getOrElse { println("  ❌ 失败：${it.message ?: "未知错误"}"); return }

        // **不回显 apiKey**——只报结果
        out.notes.forEach { println("  · $it") }
        if (out.backups.isNotEmpty()) {
            println("  备份：")
            out.backups.forEach { println("    $it") }
        }
    }

    // ── 删除 ──────────────────────────────────────────────────────────────────

    private fun removeProfile(home: Path) {
        val profiles = AiProfile.list(home)
        if (profiles.isEmpty()) {
            println("  没有可删的档案")
            return
        }
        println()
        println("--- 删除档案 ---")
        profiles.forEachIndexed { i, p -> println("  [${i + 1}] ${p.name}") }
        val p = pick(profiles.size)?.let { profiles[it] } ?: return

        println()
        println("将删除：${p.name}")
        println("（它的别名会同时从各终端配置里摘掉）")
        print("确认？[y/N] ")
        if (readLine()?.trim()?.lowercase() !in listOf("y", "yes")) {
            println("  已取消")
            return
        }

        val shells = pickShells(home) ?: return
        runCatching { AiSetup.remove(p.name, shells, home) }
            .getOrElse { println("  ❌ 失败：${it.message ?: "未知错误"}"); return }
            .notes.forEach { println("  · $it") }
    }

    // ── 同步 ──────────────────────────────────────────────────────────────────

    private fun sync(home: Path) {
        val shells = pickShells(home) ?: return
        runCatching { AiSetup.syncAliases(shells, home) }
            .getOrElse { println("  ❌ 失败：${it.message ?: "未知错误"}"); return }
            .notes.forEach { println("  · $it") }
    }

    // ── 输入小工具 ────────────────────────────────────────────────────────────

    /** 读一行；EOF 返回 null（调用方据此退出，别死循环）。 */
    private fun ask(prompt: String): String? {
        print("  $prompt: ")
        return readLine()?.trim() ?: return null
    }

    /** 选序号。返回 0-based；[default] 是 1-based 的默认项（直接回车就用它）。 */
    private fun pick(count: Int, default: Int? = null): Int? {
        if (count == 0) return null
        print("  选择${if (default != null) "（回车=$default）" else ""}: ")
        val line = readLine()?.trim() ?: return null
        if (line.isEmpty()) return default?.minus(1)
        val n = line.toIntOrNull() ?: return null
        if (n !in 1..count) {
            println("  （超出范围）")
            return null
        }
        return n - 1
    }

    /**
     * 让用户勾选要写入的终端（多选，逗号分隔）。
     *
     * **回车 = 全部**——对目标用户（不会配环境的人）来说，
     * "我什么都不选就用默认"比"必须选一个"友好得多。
     */
    private fun pickShells(home: Path): List<String>? {
        val shells = ShellConfig.detectShells(home)
        if (shells.isEmpty()) {
            println("  （没有检测到任何终端配置，别名将不会写入）")
            return emptyList()
        }
        println("  写入哪些终端？（逗号分隔，回车=全部）")
        shells.forEachIndexed { i, sh -> println("    [${i + 1}] ${sh.displayName}") }
        print("  选择: ")
        val line = readLine()?.trim() ?: return null
        if (line.isEmpty()) return shells.map { it.id }
        return line.split(',', '，').mapNotNull { part ->
            part.trim().toIntOrNull()?.let { shells.getOrNull(it - 1)?.id }
        }
    }
}

/**
 * 是否交互式。
 *
 * 抽出来是为了让 [AiSetupCli] **不直接依赖 `System.console()`**——
 * 那东西在测试和 CI 里恒为 null，直接依赖会让行为无法注入。
 * 真实现沿用项目里 [Preflight.isInteractive] 的判据。
 */
internal object PreflightInteractivity {
    fun isInteractive(): Boolean = Preflight.isInteractive()
}
