package dev.aircontrol.app.view

/**
 * 手机上的那一下 → 画面帧里的**归一化坐标**（0..1）。
 *
 * ## 为什么单独一个纯函数
 *
 * 屏幕上"看"和"点"用的是**同一套几何**：画面在控件里按
 * `min(控件宽/图宽, 控件高/图高)` 等比缩放、居中，两边留黑边
 * （见 `AirScreenRenderView.onDraw`）。点击要把这个过程**反过来** ——
 * 而"反过来"这件事最容易错，错了的表现是"点哪儿都偏一点"或"边角点不动"，
 * **从截图上根本看不出来**（比例对不对，肉眼看不出 3% 的偏差）。
 *
 * 所以它单独一份、单独测 —— 和 daemon 侧 `MacHostInput.mapNormalized`
 * 是同一个理由：把几何从"画图/事件处理"里拆出来，才验得了。
 *
 * ## 为什么传归一化坐标而不是像素
 *
 * Client客户端看到的画面已经被缩过**两次**（采集按 `maxWidth` 缩一次、显示又缩一次），
 * 传绝对像素必然错位，而且越往边角越偏。0..1 把两次缩放一起消掉 ——
 * Server服务端再按自己屏幕的尺寸换算（见 daemon 的 `HostInput`）。
 */
object ScreenTap {

    /**
     * 把控件坐标 `(x, y)` 换成帧内的归一化坐标。
     *
     * @param viewW / viewH 控件的测量尺寸（像素）
     * @param frameW / frameH 当前这一帧的尺寸（像素，来自帧头）
     * @param x / y 触点位置（控件坐标系）
     * @return `nx to ny`，都在 0..1；**点画面上没有的那块（黑边）返回 null**
     */
    fun toFrameNormalized(
        viewW: Int,
        viewH: Int,
        frameW: Int,
        frameH: Int,
        x: Float,
        y: Float,
    ): Pair<Double, Double>? {
        // 尺寸还没量出来 / 帧头坏掉：**不发**。算出来的坐标必然是垃圾，
        // 而在用户桌面上乱点的代价比"这一下没生效"大得多。
        if (viewW <= 0 || viewH <= 0 || frameW <= 0 || frameH <= 0) return null

        val scale = minOf(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
        if (scale <= 0f) return null

        // 与 onDraw 的布局**必须逐字对应**：等比、居中、两边留黑边。
        val dw = frameW * scale
        val dh = frameH * scale
        val left = (viewW - dw) / 2f
        val top = (viewH - dh) / 2f

        // 点在黑边上：**不发**。
        //
        // 夹住（coerceIn）看着"更宽容"，但那样用户点黑边会换來一次**他没想点的点击** ——
        // 而且反馈是"我明明点的是黑边，桌面怎么动了"。宁可不生效：
        // 没反应至少是诚实的，乱点不是。
        if (x < left || x > left + dw || y < top || y > top + dh) return null

        // 边界上正好取到 0 或 1：Server服务端会夹到 w-1 / h-1（见 MacHostInput.mapNormalized），
        // 所以这里不需要自己缩一点点。
        val nx = ((x - left) / dw).coerceIn(0f, 1f)
        val ny = ((y - top) / dh).coerceIn(0f, 1f)
        return nx.toDouble() to ny.toDouble()
    }
}
