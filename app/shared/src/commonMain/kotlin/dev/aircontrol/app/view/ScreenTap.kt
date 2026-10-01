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
/**
 * **画面怎么放进控件** ✓✓（2026-09-30 加 ✓ —— 用户那句"看看 rustdesk 他们成熟的"逼出来的 ✓）。
 *
 * ## 为什么必须有"不止一种" ✗✓
 *
 * 实测（真机 ✓，把归一化的入参打出来 ✓）：**控件 183×361（竖窄条 ✓），远端 1280×832（横屏 ✓）**
 * ⇒ [FIT] 下画面只占 **119 像素高（33%）** ✓ ⇒ **剩下 67% 是留白** ✓
 * ⇒ 那 67% 里点一下**算不出坐标** ✓ ⇒ 一律不发 ✓ ⇒ **用户的原话就是"点不动"** ✓✓。
 *
 * ⚠️ **而那 67% 里"不发"本身是对的** ✓（见 [ScreenTap.toFrameNormalized] 里那条注释 ✓：
 * "宁可不发，也不要在人家桌面上乱点" ✓）—— **缺的是让用户能换一种放法** ✗✓。
 *
 * ## 成熟客户端是三档（`original` / `shrink` / `stretch` ✓）
 *
 * 这一步先做两档 ✓（**够治"点不动"** ✓）：
 * · [FIT] ＝"缩到装得下" ✓（**一直以来的行为** ✓，没变 ✓）；
 * · [FILL] ＝"放大到铺满" ✓（**画面永远覆盖整个控件** ✓ ⇒ **没有留白 ⇒ 点点都有坐标** ✓✓）。
 * ⚠️ **第三档"原始尺寸 1:1 ＋ 滚动"没做** ✗ —— **放大之后看不全就靠它** ✓，
 * 见 `docs/architecture.md` 里那节 ✓。
 */
enum class ScreenFit {
    /** 缩到装得下 ✓（**等比、居中、留白** ✓）。留白处点击 → 不算数 ✓。 */
    FIT,

    /** 放大到铺满 ✓（**等比、居中、超出裁掉** ✓）。**没有留白 ⇒ 点点都有坐标** ✓✓。 */
    FILL,
    /**
     * ⭐ **原始尺寸（1:1）＋ 靠滚动看** ✓✓（2026-09-30 加 ✓ —— 参考实现的第三档 ✓）。
     *
     * ## 为什么还要它 ✗✓
     *
     * [FIT] **看得全、但边角点不着** ✓；[FILL] **点得着、但看不全** ✓ —— **两档各缺一半** ✓。
     * 这一档**一个像素都不缩** ✓ ⇒ **画面清清楚楚、字也是原始大小** ✓，
     * 代价是**只看得见一部分** ✓ ⇒ **要靠滚动找** ✓（参考实现那档就是这个意思 ✓：
     * 模式不匹配时它 `display_scale` 保持 1 ✓，靠外面的滚动条看 ✓）。
     *
     * ⚠️ **它必须配滚动才有意义** ✗✓ —— 不缩放时画面**通常比控件大** ✓，
     * 而"大"就意味着一部分在控件外面 ✓ ⇒ **坐标换算要减掉滚动偏移** ✗✓
     *（`offX`/`offY` ✓）—— **否则一滚，点哪儿都偏** ✓。
     */
    ORIGINAL,
    ;

    /**
     * **传给原生视图的那个字符串** ✓✓（2026-09-30 加 ✓）。
     *
     * ⚠️ **为什么用字符串而不是序号** ✗✓：两端各有一份"认键"的代码 ✓
     *（iOS 的 `hrv_setPropWithKey` ✓、Android 的 `setProp` ✓）——
     * **序号会在两端各错一次** ✗，而**字符串自解释、日志里也看得见** ✓。
     *
     * ⚠️ **键名与取值必须是"一处定义、三处引用"** ✗✓ ——
     * 这条链是 Kuikly → 原生 → 坐标换算 ✓，**写歪一个字母的表现是"某一档静默失效"** ✗✓
     *（**没有报错** ✗）⇒ 所以取值只许从这里来 ✓，**两端不许自己写字面量** ✓。
     */
    fun wire(): String = when (this) {
        FIT -> "fit"
        FILL -> "fill"
        ORIGINAL -> "original"
    }

    companion object {
        /** 从原生侧回的字符串还原 ✓；**认不出就当 [FIT]** ✓（保守：与老行为一致 ✓）。 */
        fun fromWire(s: String): ScreenFit = when (s.trim().lowercase()) {
            "fill" -> FILL
            "original" -> ORIGINAL
            else -> FIT
        }
    }
}
/**
 * **平移的边界** ✓✓（2026-09-30 加 ✓ —— 滚动那条路的"该共用的"一半 ✓）。
 *
 * ## 为什么它是共有的 ✗✓
 *
 * 判据摆在那儿 ✓：**它一个 UIKit / Android View 类型都不含** ✓ ——
 * 就是两个减法和一个 `coerceIn` ✓ ⇒ **它不该待在两端各写一遍** ✗。
 * 而它**必须有**：**不钳的话，用户一拖就能把画面整个甩出视野** ✓
 *（**然后屏幕上只剩一片黑，还没有任何东西能拖回来** ✗）。
 *
 * ## 边界怎么定 ✓
 *
 * 画面占 `[left, left+dw]`、控件是 `[0, viewW]` ✓ ⇒
 * · **画面比控件小**（`dw <= viewW` ✓）⇒ **居中不动** ✓（**没得滚，也别让它飘** ✗）；
 * · **画面比控件大** ⇒ **允许滚，但两边都不许露白** ✓ ⇒
 *   `left ∈ [viewW - dw, 0]` ✓ —— 换算回偏移就是 `offX ∈ [0, dw - viewW]` ✓
 *   （**0 = 看画面左上角 ✓，`dw - viewW` = 看右下角 ✓** ✓）。
 *
 * ⚠️ **沿用的是 `ScreenTap` 里那套几何** ✗✓（`scale` 与居中的算法一模一样 ✓）——
 * 这里只是把它反过来解出"偏移能到哪儿" ✓，**所以两处必须一起改** ✓
 *（**放到同一个文件里就是为了这个** ✓）。
 *
 * @return 钳好之后的 `offX to offY` ✓
 */
fun clampScreenOffset(
    viewW: Int,
    viewH: Int,
    frameW: Int,
    frameH: Int,
    fit: ScreenFit,
    offX: Float,
    offY: Float,
): Pair<Float, Float> {
    if (viewW <= 0 || viewH <= 0 || frameW <= 0 || frameH <= 0) return 0f to 0f
    // 缩放与 [ScreenTap.toFrameNormalized] **逐字一致** ✓（它算 left/top 用的就是这几行 ✓）
    val scale = when (fit) {
        ScreenFit.FIT -> minOf(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
        ScreenFit.FILL -> maxOf(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
        ScreenFit.ORIGINAL -> 1f
    }
    if (scale <= 0f) return 0f to 0f
    val dw = frameW * scale
    val dh = frameH * scale
    // 只有"画面比控件大"的那个方向才可滚 ✓；另一个方向锁死 0 ✓（**别让它飘** ✗）。
    val maxX = (dw - viewW).coerceAtLeast(0f)
    val maxY = (dh - viewH).coerceAtLeast(0f)
    return offX.coerceIn(0f, maxX) to offY.coerceIn(0f, maxY)
}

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
        /**
         * 画面怎么放 ✓（**默认 [ScreenFit.FIT]** ✓ —— 与加它之前的行为**逐位一致** ✓，
         * 所以老调用方一行都不用改 ✓）。
         */
        fit: ScreenFit = ScreenFit.FIT,
        /**
         * **滚动偏移**（画面往左 / 往上滚了多少个像素 ✓；默认 0 ✓）。
         *
         * ⚠️ **[ScreenFit.ORIGINAL] 档非有它不可** ✗✓ —— 那一档不缩放 ✓ ⇒
         * 画面通常**比控件大** ✓ ⇒ **一部分在控件外面** ✓ ⇒ 用户得滚着看 ✓。
         * 而**一滚，`left`/`top` 就变了** ✗ ⇒ 不减掉它，**点哪儿都偏** ✓。
         * （[ScreenFit.FIT] / [ScreenFit.FILL] 也有它 ✓ —— 那两档本来居中 ✓，
         * 默认 0 就等于现在 ✓，将来要加"拖动画面"也不用再改签名 ✓。）
         */
        offX: Float = 0f,
        offY: Float = 0f,
    ): Pair<Double, Double>? {
        // 尺寸还没量出来 / 帧头坏掉：**不发**。算出来的坐标必然是垃圾，
        // 而在用户桌面上乱点的代价比"这一下没生效"大得多。
        if (viewW <= 0 || viewH <= 0 || frameW <= 0 || frameH <= 0) return null

        // ⭐ **两种放法，只差一个 min / max** ✓✓（2026-09-30 加 ✓ —— 见 [ScreenFit] ✓）：
        //   · FIT  ⇒ `min` ⇒ 画面**装得下** ✓，两边（或上下）留白 ✓；
        //   · FILL ⇒ `max` ⇒ 画面**铺满** ✓，超出被裁 ✓ ⇒ **没有留白** ✓。
        // 其余（等比、居中）**两者相同** ✓ ⇒ 下面那几行一个都不用分叉 ✓。
        val scale = when (fit) {
            ScreenFit.FIT -> minOf(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
            ScreenFit.FILL -> maxOf(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
            // ⭐ 原始尺寸：**一个像素都不缩** ✓（参考实现那档就是这个意思 ✓）。
            //   ⇒ 画面可能比控件大 ⇒ 一部分在控件外 ⇒ **靠滚动看** ✓。
            ScreenFit.ORIGINAL -> 1f
        }
        if (scale <= 0f) return null

        // 与 onDraw 的布局**必须逐字对应**：等比、居中。
        // ⚠️ FILL 时 `dw`/`dh` **会大于 viewW/viewH** ✓ ⇒ `left`/`top` 是**负数** ✓
        //（画面左上角跑到控件外面去了 ✓）—— 这是对的 ✓，下面的越界判断因此永远不成立 ✓。
        val dw = frameW * scale
        val dh = frameH * scale
        // ⚠️ **再减掉滚动偏移** ✗✓（见 `offX` 那段注释 ✓）—— 滚了多少，锚点就移多少 ✓。
        val left = (viewW - dw) / 2f - offX
        val top = (viewH - dh) / 2f - offY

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
