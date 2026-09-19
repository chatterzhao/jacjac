package dev.aircontrol.daemon.screen

/**
 * 一帧屏幕像素。
 *
 * [argb] 是小端 ARGB（`0xAARRGGBB`）、行优先、长度恰为 `width * height`。
 * 屏幕是不透明的，所以高 8 位恒为 0xFF——这也让它可以零拷贝喂给
 * [java.awt.image.BufferedImage] 的 `TYPE_INT_RGB`（只用低 24 位）。
 */
class Frame(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(argb.size == width * height) {
            "argb 长度 ${argb.size} 与 ${width}x$height 不符"
        }
    }
}

/** 帧内矩形，像素坐标，左上原点。用于「哪一块变了」。 */
data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
    val isEmpty: Boolean get() = w <= 0 || h <= 0
}

/**
 * 把帧裁到不超过 [maxWidth] 的宽度（等比）。
 * 手机屏不需要全分辨率——这是最省事的一档降质，且不引入任何编码依赖。
 */
fun scaledSize(width: Int, height: Int, maxWidth: Int): Pair<Int, Int> =
    if (maxWidth <= 0 || width <= maxWidth) width to height
    else maxWidth to ((height.toLong() * maxWidth) / width).toInt().coerceAtLeast(1)
