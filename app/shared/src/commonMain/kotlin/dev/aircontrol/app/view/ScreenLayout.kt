package dev.aircontrol.app.view

/**
 * **一帧画在控件里的矩形** ✓✓（2026-10-26 加 ✓）。
 *
 * ## 为什么要有它 ✗✓
 *
 * 画面怎么放这件事，**三处**都要用同一套算式 ✓：
 * · iOS 的 `p_layoutImage`（画）与 `ScreenTap`（点）✓
 * · Android 的 `onDraw`（画）与 `TouchGesture`（点）✓
 * 一旦两处各写一份，"**看着在这、点着在那**"就会悄悄出现 ✓（本仓栽过一次）。
 * ⇒ 把"画在哪儿"抽成一个**纯函数** ✓，两端都调它 ✓，单测钉住 ✓。
 *
 * ⚠️ **单位必须一致**：所有入参与返回值都按**同一个单位**（Android 用设备像素 ✓、
 * iOS 用 point ✓，只要 view 与 frame 单位相同，结果就无量纲地正确 ✓）。
 *
 * ## 算式（与 `ScreenTap.toFrameNormalized` 逐字对应 ✓）
 *
 * ```
 * scale = FIT ? min(vw/fw, vh/fh) : FILL ? max(..) : 1        // ORIGINAL 不缩
 * dw = fw * scale;  dh = fh * scale
 * left = (vw - dw) / 2 - offX;  top = (vh - dh) / 2 - offY
 * ```
 * `offX/offY` 是"画布被拖走多少"（只有 ORIGINAL 档会非 0 ✓）。
 */
data class ScreenLayout(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

/** 见 [ScreenLayout] 的说明 ✓。尺寸非法时返回全 0（调用方据此不画 ✓）。 */
fun screenLayout(
    viewW: Float,
    viewH: Float,
    frameW: Float,
    frameH: Float,
    fit: ScreenFit,
    offX: Float = 0f,
    offY: Float = 0f,
): ScreenLayout {
    if (viewW <= 0f || viewH <= 0f || frameW <= 0f || frameH <= 0f) {
        return ScreenLayout(0f, 0f, 0f, 0f)
    }
    val scale = when (fit) {
        ScreenFit.FIT -> minOf(viewW / frameW, viewH / frameH)
        ScreenFit.FILL -> maxOf(viewW / frameW, viewH / frameH)
        ScreenFit.ORIGINAL -> 1f
    }
    val dw = frameW * scale
    val dh = frameH * scale
    return ScreenLayout(
        left = (viewW - dw) / 2f - offX,
        top = (viewH - dh) / 2f - offY,
        width = dw,
        height = dh,
    )
}
