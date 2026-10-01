package dev.aircontrol.daemon.screenshot

import dev.aircontrol.daemon.screen.FrameHeuristic
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Toolkit
import java.util.Base64
import java.util.concurrent.CompletableFuture

/**
 * JVM Robot 截图 → PNG → Base64。
 * macOS 需要屏幕录制权限；无头 Linux 容器里该模块返回错误而不是崩溃。
 */
object ScreenCapture {
    // AWT Toolkit 必须在"普通线程"上完成首次初始化；若第一次触碰发生在
    // Ktor/Netty 协程线程上，macOS AppKit 会死锁（jstack 已证实无 AWT 线程产生）。
    // 因此进程启动时先在一条后台线程里把 Toolkit/Robot 预热出来，之后所有
    // 协程都复用这个已就绪的单例。
    private val robot: Robot by lazy { Robot() }

    /**
     * 这台机器有没有可用的图形界面。
     *
     * [warmUp] 跑完之后才准 —— 它的探测比 `GraphicsEnvironment.isHeadless()`
     * 更可靠（有些环境 isHeadless 说不是，Toolkit 初始化仍然失败）。
     * 初值取 AWT 的判断，作为 warmUp 之前的兜底。
     */
    @Volatile
    var headlessDetected: Boolean = true
        private set

    /**
     * **有桌面，但采到的帧是"整幅同色"** —— 也就是采不到真画面。
     *
     * 典型场景：Server服务端跑在 Windows 的**会话 0** 里（从 SSH / 服务启动时就在那儿）。
     * 那里 `Robot` 能创建成功（所以 headlessDetected 是 false、报"有桌面"），
     * 但采到的是空桌面、整幅一个颜色。实测（2026-09-22，连一台真 Windows）：
     * 手机上「屏幕」视图是一块纯黑，**而Client客户端一句解释都没有** ✗。
     *
     * 判据与理由见 [dev.aircontrol.daemon.screen.FrameHeuristic]（那份有单元测试）。
     */
    @Volatile
    var blankDetected: Boolean = false
        private set

    /**
     * ⭐ **采不到画面的【原因】** ✓✓（2026-10-01 加 ✓）—— 空串 = 采得到，或还没探出来。
     *
     * ## 为什么非要有它 ✗✓
     *
     * 原来只有 `blankDetected` 一个布尔 ✗ ⇒ **界面上那句话只能靠猜** ✓ ——
     * 而它猜的是「**多半跑在服务/SSH 会话里**」✓。
     * ⚠️ **实测打脸** ✓（2026-10-01 ✓）：这台机器**根本没跑在 SSH 里** ✓，
     * **是屏幕【锁着】** ✓（`ioreg` 里 `IOConsoleLocked=true` ✓）——
     * 而用户看到的是"你去查 SSH 吧" ✗ ⇒ **被带偏** ✓（**解锁就好了 ✓，跟 SSH 一点关系没有** ✗）。
     *
     * ⇒ **布尔不够，得有原因** ✓。取值（**这几个字符串是【线上约定】** ✓，两端都得认 ✓）：
     *   · `""`           —— 没这个问题（或者还没探 ✓）
     *   · `"locked"`     —— **屏幕锁着** ✓（macOS ✓：`IOConsoleLocked` ✓）⇒ **解锁就能看** ✓
     *   · `"no-session"` —— **没有图形会话** ✓（SSH / 服务 / 会话 0 ✓）
     *   · `"unknown"`    —— **采到纯色，但说不清为什么** ✓（**不许硬猜** ✗）
     *
     * ⚠️ **`"unknown"` 必须留着** ✗✓：探不出来时说"不知道" ✓，
     * 比**编一个像模像样的原因**强 ✓（这一条就是上面那个教训换来的 ✓）。
     */
    @Volatile
    var blankReason: String = ""
        private set

    /**
     * **采到纯色时，探一探到底为什么** ✓（2026-10-01 加 ✓）。
     *
     * ## macOS 上怎么判"锁屏" ✓（**实测出来的，不是猜的** ✓）
     *
     * `ioreg -n Root -d1 -a` 的输出里有一行：
     * ```
     * <key>IOConsoleLocked</key><true/>      ← 锁着
     * <key>IOConsoleLocked</key><false/>     ← 没锁（实测就是这种 ✓）
     * ```
     * ⚠️ **必须带 `-a`（XML）** ✗✓：**纯文本形式里【没有】这个键** ✓（实测比过 ✓）——
     * 而 XML 这一份**又稳又好认** ✓ ⇒ 不引 plist 库 ✓，直接找那个模式 ✓。
     *
     * ⚠️ **探不出来就回 `"unknown"`** ✗✓ —— **绝不硬猜** ✓
     * （这一条是拿"锁屏被说成 SSH"那个教训换来的 ✓）。
     */
    private fun probeBlankReason(): String = runCatching {
        val pb = ProcessBuilder("ioreg", "-n", "Root", "-d1", "-a")
        pb.redirectErrorStream(true)
        val out = pb.start().inputStream.bufferedReader().use { it.readText() }
            .replace("\n", "").replace("\t", "")
        when {
            out.contains("<key>IOConsoleLocked</key><true/>") -> "locked"
            out.contains("<key>IOConsoleLocked</key><false/>") -> "no-session"
            else -> "unknown"
        }
    }.getOrElse { "unknown" }

    fun warmUp() {
        CompletableFuture.runAsync {
            runCatching {
                Toolkit.getDefaultToolkit()
                robot
            }.onSuccess {
                headlessDetected = false
                // 采一帧看看**到底有没有东西**：有桌面 ≠ 采得到画面。
                // 失败不影响别的功能（最多是判不出 blank），所以包在 runCatching 里。
                // ⚠️ **这个探测必须留下可观测的痕迹**（成功也要打一行）。
                //
                // 原来整段包在 runCatching 里、**只在判为"空白"时才出声** ——
                // 于是它要是**永远抛异常**（比如 getRGB 在全屏尺寸上失败），
                // `blankDetected` 就永远是 false、**功能静默失效**，
                // 而日志里一个字都没有 ✗。**成功也要说话**，否则没法验证它跑过。
                runCatching {
                    val rect = Rectangle(Toolkit.getDefaultToolkit().screenSize)
                    val img = robot.createScreenCapture(rect)
                    val px = IntArray(img.width * img.height)
                    img.getRGB(0, 0, img.width, img.height, px, 0, img.width)
                    if (FrameHeuristic.isFlat(px)) {
                        blankDetected = true
                        blankReason = probeBlankReason()
                        when (blankReason) {
                            "locked" -> {
                                System.err.println("[daemon] 屏幕自检：采到的是**整幅同色** —— 因为**屏幕锁着** ✓（IOConsoleLocked=true ✓）")
                                System.err.println("[daemon]   ⇒ **解锁那台电脑就能看到画面** ✓（跟 SSH / 服务会话无关 ✓）。")
                            }
                            "no-session" -> {
                                System.err.println("[daemon] 屏幕自检：采到的是**整幅同色** —— 这台机器**没有图形会话** ✓（SSH / 服务里跑的 ✓）")
                                System.err.println("[daemon]   ⇒ 想看到画面：在**那台机器的桌面上**直接启动本程序 ✓。")
                            }
                            else -> {
                                System.err.println("[daemon] 屏幕自检：采到的是**整幅同色**，但**说不清为什么** ✓（不硬猜 ✗）")
                                System.err.println("[daemon]   ⇒ 手机上的「屏幕」视图会**只报「看不到画面」** ✓，不会编一个原因 ✓。")
                            }
                        }
                    } else {
                        System.err.println("[daemon] 屏幕自检：采到的是真画面 ✓（${img.width}×${img.height}）")
                    }
                }.onFailure {
                    System.err.println("[daemon] 屏幕自检没跑成（不影响其它功能）：$it")
                }
            }.onFailure {
                // 无图形界面（服务器）时这里必然失败——**这不是错误，是这台机器的属性**。
                // 以前打的是 `warmup failed: java.awt.AWTException: headless environment`，
                // 看着像故障，用户会以为装坏了 ✗
                //
                // 现在**说清是什么、影响什么、不影响什么**：
                val headless = it is java.awt.HeadlessException ||
                    it.message?.contains("headless", ignoreCase = true) == true ||
                    it is java.awt.AWTException && it.message?.contains("headless", ignoreCase = true) == true
                if (headless) {
                    // ⚠️ **必须在这里把标志置真**。
                    //
                    // 初值取的是 `GraphicsEnvironment.isHeadless()` —— 而 Java
                    // 是**惰性探测**的：在真正碰 Toolkit 之前它经常返回 false，
                    // 哪怕这台机器根本没有图形界面。于是：
                    //   初值 false → warmup 失败（确实没桌面）→ 但没人改这个值
                    //   → Server服务端报 desktop=true → **Client客户端以为有桌面** ✗
                    // 实测就是这样：lefi 上"屏幕"视图仍是一块空白，说明没出来。
                    headlessDetected = true
                    System.err.println("[daemon] 这台机器没有图形界面（服务器）：")
                    System.err.println("[daemon]   截图 / 屏幕画面功能不可用 —— 点它会提示这个原因；")
                    System.err.println("[daemon]   终端、命令、会话、审批都不受影响，照常能用。")
                } else {
                    System.err.println("[daemon] 截图初始化失败（不影响终端）：$it")
                }
            }
        }.let { f ->
            // ⚠️⚠️ **这里必须【带超时】等** ✗✓（2026-09-30 修，`jstack` 抓到的 ✓）
            //
            // ## 现场（实测 ✓）
            //
            // 起一个新实例，它**半天不写 `local-token`、HTTP 端口也不答** ✗。
            // `jstack` 直接指出卡在哪 ✓：
            // ```
            // "main" WAITING (parking)
            //   at java.util.concurrent.CompletableFuture.get(CompletableFuture.java:2072)
            //   at ScreenCapture.warmUp(ScreenCapture.kt:103)   ← 就是这一行 ✗
            //   at MainKt.main(Main.kt:4350)
            // ```
            // ⇒ **采集预热一旦不返回，`main()` 就永远卡住** ✗ ⇒ **整个Server服务端起不来** ✓
            //（不是"屏幕功能坏"，是**连带终端、命令、审批全都用不了** ✗✗）。
            //
            // ⚠️ 而**同一份代码别处早就学会兜这个了** ✓ —— 日志里那句
            // 「采集调用挂住了（超过 20 秒没返回）」✓ 就是；**只有 `warmUp()` 这处漏了** ✗。
            //
            // ⇒ 改成**带超时** ✓：超时就当"采集不可用" ✓ ——
            //   和上面那条 headless 分支**同一个处理方式** ✓（说清楚原因、别的功能照常 ✓）。
            //   宁可屏幕功能不可用，也不能让Server服务端起不来 ✓。
            val t0 = System.nanoTime()
            runCatching { f.get(20, java.util.concurrent.TimeUnit.SECONDS) }
                .onSuccess {
                    // ⚠️ **把实测耗时打出来** ✗✓（2026-09-30 ✓）——
                    // 原来只在超时那条路上出声 ✓，于是"到底几秒"永远是个谜 ✓。
                    // 实测这台机器是 **29 秒** ✓（三次都是 ✓）⇒ 20 秒的预算太小了 ✓。
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    System.err.println("[daemon] 屏幕采集预热用了 ${ms}ms ✓")
                }
                .onFailure { e ->
                    if (e is java.util.concurrent.TimeoutException) {
                        val ms = (System.nanoTime() - t0) / 1_000_000
                        // ⚠️⚠️ **超时 ≠ 没有图形界面** ✗✓（2026-09-30 修 ✓）
                        //
                        // 原来这里写的是 `headlessDetected = true` ✗ ——
                        // 于是**"采得慢"被记成了"这台机器没有桌面"** ✓，
                        // 而后果是**手机那边显示「没有图形界面」、根本不去开画面通道** ✗
                        // ⇒ **"屏幕视图总是连不上"** ✓（用户第 7 条的形状 ✓）。
                        //
                        // ⚠️ 而**同一个函数里其实已经有正确的机制** ✓：
                        // 上面那个 `runAsync { … }` **还在跑** ✓ —— 它采完会自己
                        // `headlessDetected = false` ✓（真没桌面时则走 headless 分支置真 ✓）。
                        // ⇒ **这里【不该抢答】** ✗✓：把判断留给它 ✓。
                        //
                        // 实测（这台机器，三次）：预热要 **29~30 秒** ✓ ⇒ **20 秒必然超时** ✗
                        // ⇒ 原来那个写法**每次启动都把屏幕功能误判成不可用** ✗✓。
                        System.err.println(
                            "[daemon] 屏幕采集预热超过 20 秒还没返回（已等 ${ms}ms）—— " +
                                "**先不当它没有桌面** ✓，让它继续采 ✓"
                        )
                        System.err.println("[daemon]   终端、命令、会话、审批都不受影响，照常能用 ✓。")
                        System.err.println(
                            "[daemon]   采完了会自己定：真采到画面就当【可用】✓、" +
                                "真没图形界面才标【不可用】✓（两者都会打日志 ✓）。"
                        )
                        // ⚠️ **不要在这里写 `headlessDetected = true`** ✗✓
                    } else {
                        System.err.println("[daemon] 屏幕采集预热异常（不影响终端）：$e")
                    }
                }
        }
    }

    fun capturePngBase64(): String {
        val screen = Toolkit.getDefaultToolkit().screenSize
        val image = robot.createScreenCapture(Rectangle(screen))
        val png = encodePng(image)
        return Base64.getEncoder().encodeToString(png)
    }

    private fun encodePng(image: java.awt.image.BufferedImage): ByteArray {
        val baos = java.io.ByteArrayOutputStream()
        javax.imageio.ImageIO.write(image, "png", baos)
        return baos.toByteArray()
    }
}
