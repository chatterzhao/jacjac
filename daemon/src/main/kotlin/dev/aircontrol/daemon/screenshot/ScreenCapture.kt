package dev.aircontrol.daemon.screenshot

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

    fun warmUp() {
        CompletableFuture.runAsync {
            runCatching {
                Toolkit.getDefaultToolkit()
                robot
            }.onSuccess {
                headlessDetected = false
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
                    //   → 服务端报 desktop=true → **手机端以为有桌面** ✗
                    // 实测就是这样：lefi 上"屏幕"视图仍是一块空白，说明没出来。
                    headlessDetected = true
                    System.err.println("[daemon] 这台机器没有图形界面（服务器）：")
                    System.err.println("[daemon]   截图 / 屏幕画面功能不可用 —— 点它会提示这个原因；")
                    System.err.println("[daemon]   终端、命令、会话、审批都不受影响，照常能用。")
                } else {
                    System.err.println("[daemon] 截图初始化失败（不影响终端）：$it")
                }
            }
        }.get()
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
