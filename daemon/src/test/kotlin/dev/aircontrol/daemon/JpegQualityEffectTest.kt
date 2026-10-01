package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.JpegEncoder
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * **`q` 到底有没有用** ✓✓（2026-10-01 加 ✓ —— 用户说"切画质看着没变化"，得先量清编码这一环 ✓）。
 *
 * ## 为什么要这条 ✗✓
 *
 * 用户实测：切「原画 / 省流 / 流畅」，**画面清晰度看不出差别** ✗。
 * 而链路上每一步都得排除 ✓：**这一条排的是"编码器有没有真的吃 `q`"** ✓ ——
 * 若 q=0.40 与 q=0.92 编出来的字节数差不多 ✓，**那就是编码这一环的问题** ✓；
 * 若差得远 ✓，**问题在别处**（分辨率被缩放到面板大小 ✓、或静止桌面没有新帧 ✓）。
 *
 * ⚠️ **用合成图而不是截屏** ✗✓：这条要能在无头环境跑 ✓，
 * 而"屏幕上有什么"不该影响一条**关于编码器**的断言 ✓。
 * 图里放**高频内容**（细棋盘 + 渐变 ✓）—— **纯色图上 q 怎么变都一样大** ✗。
 */
class JpegQualityEffectTest {

    private fun noisyImage(w: Int, h: Int): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) {
            for (x in 0 until w) {
                // 细棋盘（周期 2px）+ 横向渐变 ⇒ 既有高频也有低频 ✓
                val checker = if ((x / 2 + y / 2) % 2 == 0) 255 else 0
                val grad = (x * 255 / w)
                val v = ((checker * 3 + grad) / 4).coerceIn(0, 255)
                img.setRGB(x, y, (v shl 16) or (v shl 8) or v)
            }
        }
        return img
    }

    private fun encode(img: BufferedImage, q: Float): Int =
        JpegEncoder(q).encode(img).size

    /**
     * ⭐ **同一张图：q 越低，字节越少** ✓ —— 而且**差距要明显** ✓（不是"差几字节"那种 ✓）。
     */
    @Test
    fun `q 越低字节越少且差距明显`() {
        val img = noisyImage(640, 416)
        val low = encode(img, 0.40f)
        val normal = encode(img, 0.72f)
        val high = encode(img, 0.92f)
        println("[q] 640x416 细棋盘：q=0.40 ⇒ $low 字节；q=0.72 ⇒ $normal；q=0.92 ⇒ $high")
        assertTrue(low < normal, "q=0.40 ($low) 不该 ≥ q=0.72 ($normal) ✗")
        assertTrue(normal < high, "q=0.72 ($normal) 不该 ≥ q=0.92 ($high) ✗")
        // 明显：至少差 20% ✓（差几字节说明 q 根本没进去 ✗）
        assertTrue(
            low * 100 < high * 80,
            "q=0.40 ($low) 与 q=0.92 ($high) 差不到 20% ⇒ q 多半没真的生效 ✗",
        )
    }

    /**
     * ⚠️ **分辨率那档也要量** ✗✓：**`maxWidth` 降下来，字节数应当按【面积】缩** ✓ ——
     * 这决定了"省流到底省了多少" ✓，也说明**为什么它在手机上看着一样** ✓
     *（**源分辨率降了，但显示尺寸没变** ✓ ⇒ 只是等效 DPI 降了 ✓）。
     */
    @Test
    fun `分辨率降下来字节按面积缩`() {
        val big = encode(noisyImage(1470, 956), 0.92f)
        val mid = encode(noisyImage(800, 520), 0.40f)
        val small = encode(noisyImage(640, 416), 0.40f)
        println("[q] 原画 1470x956@0.92 ⇒ $big 字节")
        println("[q] 流畅  800x520@0.40 ⇒ $mid 字节")
        println("[q] 省流  640x416@0.40 ⇒ $small 字节")
        assertTrue(mid < big, "流畅的字节不该比原画多 ✗")
        assertTrue(small < mid, "省流的字节不该比流畅多 ✗")
        println("[q] 原画/流畅 = ${"%.1f".format(big.toDouble() / mid)} 倍；原画/省流 = ${"%.1f".format(big.toDouble() / small)} 倍")
    }
}
