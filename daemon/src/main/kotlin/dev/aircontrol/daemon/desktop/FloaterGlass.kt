package dev.aircontrol.daemon.desktop

import java.awt.Color
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import javax.swing.JWindow

/**
 * **浮窗能不能半透明、以及不支持时怎么办** ✓（2026-10-03 加 ✓）。
 *
 * ## 用户口径 ✓
 * > 「**另外是桌面弹窗是否支持透明度**」✓
 *
 * ## 为什么这件事【不能直接设** ✗✓（这是本类存在的唯一理由 ✓）
 *
 * Swing 里"让窗口透明"有**两条路** ✓，而**两条都可能抛** ✗✓：
 * ```
 *   ① 整窗统一： window.opacity = 0.92f
 *   ② 逐像素：   window.background = Color(0,0,0,0) ＋ 设备支持 PERPIXEL_TRANSLUCENT
 * ```
 * ⚠️ **不支持时不是"没效果"，是抛 `UnsupportedOperationException` / `IllegalComponentStateException`** ✗✓ ——
 * 而浮窗是**服务起来时顺手拉的** ✓（见 [StatusFloater] 的 KDoc ✓）⇒
 * **一抛，浮窗就整个起不来** ✗✓，用户看到的是"AirControl 在跑但没有浮窗"✓ ——
 * 而**看不出是因为透明** ✗（本仓最怕那类 ✓）。
 *
 * ⇒ 所以规矩是 ✓：**先问 `isWindowTranslucencySupported` ✓，支持才设 ✓，不支持就用不透明兜底 ✓**。
 *
 * ## 为什么选【逐像素】✗✓（而不是整窗统一 ✓）
 *
 * ```
 *   逐像素：① 能做【圆角】✓（圆角是"角上那几个像素全透明"✓）
 *          ② 【字不透】✓ —— 只有背景半透明 ✓，读起来清楚 ✓
 *   整窗统一：① 不能做圆角 ✗
 *            ② 字跟着一起透 ✗（小字＋半透明＝看不清 ✓）
 * ```
 * ⇒ 浮窗是个**一直挂着的小东西** ✓，清楚比花哨重要 ✓ ⇒ 选逐像素 ✓。
 *
 * ⚠️ **但角上那几个像素要自己抠** ✗✓ —— 逐像素只给"能画透明"✓，
 * **不负责"画出圆角"** ✗。
 * ⚠️ **本版先只做"背景半透明"** ✗✓，**不做圆角** ✗ ——
 *   抠圆角要自己写 `setShape` ＋ 逐像素遮罩 ✓，那是**另一笔** ✓；
 *   先把"看得清 ＋ 不抢焦点 ＋ 不支持也不崩"这三条做扎实 ✓（本仓那套"小步、每步可验"✓）。
 */
object FloaterGlass {

    /** 背景不透明度 ✓（0..1 ✓）。**只有背景**用 ✓ —— 字仍然全不透明 ✓。 */
    const val BACKGROUND_ALPHA: Float = 0.86f

    /** 圆角半径（像素 ✓）。 */
    const val CORNER_RADIUS: Int = 12

    /** 背景色（不含 alpha ✓）—— 与原来那版一致 ✓（`0xF2F2F2` ✓），只把 alpha 提到 [BACKGROUND_ALPHA] ✓。 */
    val BACKGROUND_RGB: Color = Color(0xF2, 0xF2, 0xF2)

    /** 带 alpha 的背景色 ✓。 */
    fun background(): Color = Color(
        BACKGROUND_RGB.red, BACKGROUND_RGB.green, BACKGROUND_RGB.blue,
        (BACKGROUND_ALPHA * 255).toInt().coerceIn(0, 255),
    )

    /**
     * 这个设备支不支持**逐像素**透明 ✓。
     *
     * ⚠️ 纯查询 ✓（**不设任何东西** ✗）—— 所以可以放心在任何地方调 ✓。
     * ⚠️ **拿不到设备时一律当"不支持"** ✗✓（宁可丑一点 ✓，也别抛 ✓）。
     */
    fun supported(device: GraphicsDevice? = GraphicsEnvironment
        .getLocalGraphicsEnvironment().defaultScreenDevice,
    ): Boolean = runCatching {
        device?.isWindowTranslucencySupported(
            GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT,
        ) == true
    }.getOrDefault(false)

    /**
     * **安全地**把浮窗变成半透明圆角 ✓；不支持就**原样留成不透明** ✓（不抛 ✓）。
     *
     * @return 真的设上了吗 ✓（调用方可以据此决定要不要画圆角 ✓ ——
     *         ⚠️ **不透明时绝不能抠圆角** ✗✓：那样四个角会是**难看的黑块** ✓）。
     */
    fun apply(win: JWindow): Boolean {
        if (!supported()) return false
        return runCatching {
            win.background = background()
            // ⚠️ 顺序：**先 `setBackground` 再 `isVisible`** ✗✓（窗口已经可见时改背景，
            //   有的 JDK 不重画 ✓ ⇒ 下面显式 repaint 一次 ✓）。
            win.repaint()
            true
        }.getOrDefault(false)
    }
}
