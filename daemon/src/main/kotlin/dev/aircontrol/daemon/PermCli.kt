package dev.aircontrol.daemon

/**
 * `daemon perm` —— 非交互地管理永久配对码。
 *
 * ## 为什么要有它
 *
 * 以前只能**进控制台按 `d`** 换码：随机生成、当场显示明文，之后只剩哈希。
 * 后果是两个：① 想给多台机器配同一个已知的码做不到；
 * ② 脚本化（发版后自动铺设）的时候没法设。
 *
 * ## 明文只有这一次
 *
 * 我们**只存哈希**，所以 `--rotate` 是唯一能看到明文的时刻 —— 这条要在输出里说清楚，
 * 否则用户会以为以后还能查。
 */
object PermCli {

    fun run(args: List<String>, home: java.nio.file.Path): Int {
        val perm = PermCode(home)
        return when (args.firstOrNull()) {
            null -> {
                if (perm.exists) {
                    println("永久码：**已设置**（6 位；只存哈希，明文找不回来）")
                    println("  换一个：daemon perm --rotate")
                    println("  用指定的：daemon perm --set <6位码>")
                    println("  验一个码：daemon perm --check <码>")
                    println("  取消：daemon perm --clear")
                } else {
                    println("永久码：**没设置**（只有一次性码可用）")
                    println("  设一个：daemon perm --rotate（随机）或 --set <6位码>")
                }
                0
            }

            "--rotate" -> {
                val code = perm.rotate()
                show(code, "已随机生成新的永久码")
                0
            }

            "--set" -> {
                val raw = args.getOrNull(1)
                if (raw.isNullOrBlank()) {
                    System.err.println("用法：daemon perm --set <6位码>")
                    return 2
                }
                runCatching { perm.set(raw) }
                    .onSuccess { show(it, "已设为这个永久码") }
                    .onFailure {
                        System.err.println("❌ ${it.message}")
                        return 1
                    }
                0
            }

            "--check" -> {
                val raw = args.getOrNull(1)
                if (raw.isNullOrBlank()) {
                    System.err.println("用法：daemon perm --check <码>")
                    return 2
                }
                if (perm.verify(raw)) {
                    println("✅ 这个码**有效**。")
                    0
                } else {
                    println("❌ 这个码**无效**（或者根本没设过永久码）。")
                    1
                }
            }

            "--clear" -> {
                perm.clear()
                println("永久码已删除 —— 从此不再接受它。")
                println("  **已经配对过的设备不受影响**（它们用的是设备令牌）。")
                0
            }

            else -> {
                System.err.println("不认识的参数：${args.first()}")
                System.err.println("用法：daemon perm [--rotate | --set <6位码> | --clear]")
                2
            }
        }
    }

    private fun show(code: String, headline: String) {
        println()
        println("  ══════════════════════════════════════════")
        println("  $headline：**$code**")
        println("  ══════════════════════════════════════════")
        println()
        println("  ⚠️ **只有这一次会显示明文** —— 我们只存哈希，之后找不回来。")
        println("     （不用背：已配对的设备靠设备令牌重连，用不到它。）")
        println("  旧的那个立刻作废；**已经配对过的设备不受影响**。")
        println()
    }
}
