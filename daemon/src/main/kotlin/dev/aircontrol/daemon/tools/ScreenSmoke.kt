package dev.aircontrol.daemon.tools

import dev.aircontrol.daemon.screen.Capturers
import dev.aircontrol.daemon.screen.FrameEncoders
import dev.aircontrol.daemon.screen.JpegEncoder
import dev.aircontrol.daemon.screen.ScreenStreamer

/**
 * 像素通道冒烟：真实采集 → 分块 → JPEG，把可核对的事实打出来。
 *
 * 这是**人工核对工具**，不是自动化用例——它要屏幕录制权限，且结果依赖当时屏幕上有什么。
 * 自动化断言在 [dev.aircontrol.daemon.ScreenStreamerTest]（用假采集器，无头可跑）。
 *
 * ```
 * ./gradlew :daemon:screenSmoke
 * ./gradlew :daemon:screenSmoke -PmaxWidth=960 -Pframes=5
 * ```
 */
object ScreenSmoke {

    @JvmStatic
    fun main(args: Array<String>) {
        val maxWidth = args.option("--max-width")?.toIntOrNull() ?: 1280
        val frames = args.option("--frames")?.toIntOrNull() ?: 5
        val out = args.option("--out")

        println("[smoke] 采集后端选择中（maxWidth=$maxWidth）…")
        val selection = Capturers.select(maxWidth)
        println("[smoke] 后端 = ${selection.capturer.backend}")
        println("[smoke] 理由 = ${selection.reason}")
        println("[smoke] 尺寸 = ${selection.capturer.width}x${selection.capturer.height}")

        // 原生库的权限探针（只在原生可用时有值）
        dev.aircontrol.daemon.screen.ScreenCaptureKitCapturer.permissionGranted()?.let {
            println("[smoke] 屏幕录制授权 = $it")
        }

        val picked = FrameEncoders.select(listOf(JpegEncoder.ID), JpegEncoder.DEFAULT_QUALITY)
            ?: error("编码协商失败")
        val (encoder, why) = picked
        println("[smoke] 编码 = ${encoder.id}（$why）")

        // 先落一张全屏图供**肉眼验收**——「弹窗能不能看清」只能靠人看。
        // 注意：这写的是整块屏幕的内容，产物别随手外发。
        if (out != null) {
            val selection2 = selection
            val pixels = selection2.capturer.capture()
            val frame = dev.aircontrol.daemon.screen.Frame(
                selection2.capturer.width, selection2.capturer.height, pixels,
            )
            val jpeg = encoder.encode(dev.aircontrol.daemon.screen.FrameImages.toImage(frame))
            java.io.File(out).writeBytes(jpeg)
            println(
                "[smoke] 全屏 JPEG → $out  ${frame.width}x${frame.height}  ${jpeg.size / 1024}KB" +
                    "（平均 ${"%.2f".format(jpeg.size.toDouble() / (frame.width * frame.height))} B/像素）",
            )
        }

        ScreenStreamer(selection.capturer, encoder).use { streamer ->
            var total = 0L
            var changed = 0
            for (i in 1..frames) {
                val t0 = System.nanoTime()
                val bytes = streamer.next()
                val ms = (System.nanoTime() - t0) / 1_000_000
                if (bytes == null) {
                    println("[smoke] 第 $i 帧：无变化 → 不发帧（${ms}ms）")
                } else {
                    changed++
                    total += bytes.size
                    val (header, payload) = ScreenStreamer.unpack(bytes) ?: error("自己打的包解不开")
                    println(
                        "[smoke] 第 $i 帧：seq=${header.seq} full=${header.full} " +
                            "块=${header.tiles.size} 载荷=${payload.size}B 整帧=${bytes.size}B（${ms}ms）",
                    )
                }
                Thread.sleep(300)
            }
            println("[smoke] 发出 $changed/$frames 帧，共 $total 字节")
        }
    }

    private fun Array<String>.option(name: String): String? {
        val i = indexOf(name)
        return if (i >= 0 && i + 1 < size) this[i + 1] else null
    }
}
