package dev.aircontrol.daemon.screen

/**
 * 判断"采到的这一帧是不是等于什么都没有"。
 *
 * ## 为什么需要它
 *
 * Server服务端**跑在 Windows 的会话 0 里**（从 SSH / 服务启动时就在那儿）时，
 * `java.awt.Robot` **能创建成功** —— 所以 `headlessDetected` 是 false、
 * 报的是"这台机器有桌面"。**但它采到的是会话 0 的空桌面：整幅一个颜色。**
 *
 * 实测（2026-09-22，连一台真 Windows）：手机上的「屏幕」视图就是**一块纯黑**，
 * 而Client客户端一句解释都没有 —— 用户只会以为连坏了 ✗。
 *
 * 所以除了"有没有桌面"，还得看"采到的帧里到底有没有东西"。
 *
 * ## 为什么是"整幅一个颜色"而不是"很黑"
 *
 * 真桌面**几乎不可能整幅完全同色**（图标、任务栏、字体边缘总会有差别）。
 * 反过来，把"很黑"当判据会误伤：深色主题的桌面、锁屏、全屏播放的黑场
 * 都可能是大片黑，但那些是**真画面**。所以判据取"完全一致"这一条。
 */
object FrameHeuristic {

    /**
     * 采样到的像素是不是**全都相同**。
     *
     * 不必看每个像素：隔 [step] 个取一个就够（一帧几百万像素，全扫没必要）。
     * 空桌面的每一处都一样，怎么采样都相同；真桌面怎么采样都会碰到差异。
     *
     * @param pixels ARGB 像素
     * @param step 采样步长（至少 1）
     */
    fun isFlat(pixels: IntArray, step: Int = 37): Boolean {
        if (pixels.isEmpty()) return true
        val s = if (step < 1) 1 else step
        val first = pixels[0]
        var i = 0
        while (i < pixels.size) {
            if (pixels[i] != first) return false
            i += s
        }
        return true
    }
}
