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

    fun warmUp() {
        CompletableFuture.runAsync {
            runCatching {
                Toolkit.getDefaultToolkit()
                robot
            }.onFailure { System.err.println("[screenshot] warmup failed: $it") }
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
