package dev.aircontrol.daemon.screen

import java.util.Arrays

/**
 * 变化检测：把一帧切成 [tileSize] 的方块，只报告**变了的那些**。
 *
 * 这是像素通道省带宽的核心（对应 docs/remote-desktop-design.md §5）：
 * 先整帧比对挡掉「没动」的绝大多数帧，再分块定位变化区域，
 * 相邻的块按贪心合并成尽量少的矩形——每个矩形后面会单独压成一张 JPEG。
 *
 * **不做脏矩形计算之外的理解**：只回答「哪块变了」，不回答「是什么变了」。
 * 这是管道与「屏幕上的应用」之间那条线的技术体现。
 *
 * 约定：调用方**每次传入新的数组**（采集器本来就每帧新建），
 * 因此这里直接持有引用而不复制——全屏一帧 5.6 MB，复制不起。
 */
class TileDiffer(
    private val width: Int,
    private val height: Int,
    private val tileSize: Int = DEFAULT_TILE,
) {
    init {
        require(width > 0 && height > 0) { "非法尺寸 ${width}x$height" }
        require(tileSize > 0) { "非法块大小 $tileSize" }
    }

    private val cols = (width + tileSize - 1) / tileSize
    private val rows = (height + tileSize - 1) / tileSize
    private val changed = BooleanArray(cols * rows)
    private var previous: IntArray? = null

    /** 上一帧是否为整屏发送——重连/关键帧后需要重新对齐。 */
    var lastWasFull: Boolean = false
        private set

    /** 丢弃基线，下一帧按整屏发送。Client客户端重连、切换显示器、请求关键帧时调用。 */
    fun reset() {
        previous = null
    }

    /**
     * @param current 本帧像素（长度 `width * height`）；无变化返回空列表。
     * @return 变化的矩形；**首帧返回整屏一个矩形**（Client客户端据此重建画布）。
     */
    fun diff(current: IntArray): List<Rect> {
        require(current.size == width * height) {
            "帧大小 ${current.size} 与 ${width}x$height 不符"
        }
        val prev = previous
        if (prev == null) {
            previous = current
            lastWasFull = true
            return listOf(Rect(0, 0, width, height))
        }
        if (prev === current) return emptyList()
        if (Arrays.equals(prev, current)) return emptyList()

        markChangedTiles(prev, current)
        val rects = mergeChangedTiles()
        previous = current
        lastWasFull = false
        return rects
    }

    private fun markChangedTiles(prev: IntArray, cur: IntArray) {
        for (ty in 0 until rows) {
            val y0 = ty * tileSize
            val y1 = minOf(y0 + tileSize, height)
            for (tx in 0 until cols) {
                val idx = ty * cols + tx
                if (changed[idx]) continue
                val x0 = tx * tileSize
                val x1 = minOf(x0 + tileSize, width)
                for (y in y0 until y1) {
                    val off = y * width
                    // 逐行区间比对：Arrays.equals 在 JVM 上是内建的高效路径
                    if (!Arrays.equals(prev, off + x0, off + x1, cur, off + x0, off + x1)) {
                        changed[idx] = true
                        break
                    }
                }
            }
        }
    }

    /**
     * 贪心合并：向右吃满连续的变化块，再向下扩展（要求整行都变化）。
     * 目的只有一个——**减少 JPEG 张数**，每张都有独立头部开销。
     */
    private fun mergeChangedTiles(): List<Rect> {
        val rects = ArrayList<Rect>()
        for (ty in 0 until rows) {
            var tx = 0
            while (tx < cols) {
                if (!changed[ty * cols + tx]) {
                    tx++
                    continue
                }
                var txEnd = tx
                while (txEnd + 1 < cols && changed[ty * cols + txEnd + 1]) txEnd++

                var tyEnd = ty
                down@ while (tyEnd + 1 < rows) {
                    for (x in tx..txEnd) {
                        if (!changed[(tyEnd + 1) * cols + x]) break@down
                    }
                    tyEnd++
                }

                for (y in ty..tyEnd) {
                    for (x in tx..txEnd) changed[y * cols + x] = false
                }

                val x = tx * tileSize
                val y = ty * tileSize
                rects += Rect(
                    x = x,
                    y = y,
                    w = minOf((txEnd - tx + 1) * tileSize, width - x),
                    h = minOf((tyEnd - ty + 1) * tileSize, height - y),
                )
                tx = txEnd + 1
            }
        }
        return rects
    }

    companion object {
        /** 64 是「少发几张」与「少发几个像素」之间的折中；可调。 */
        const val DEFAULT_TILE = 64
    }
}
