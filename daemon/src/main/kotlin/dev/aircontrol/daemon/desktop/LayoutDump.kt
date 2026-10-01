package dev.aircontrol.daemon.desktop

import java.awt.Component
import java.awt.Container
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JScrollPane
import javax.swing.SwingUtilities

/**
 * ⚠️⚠️ **布局诊断：把窗口的几何量出来，并且【让窗口把自己画成 PNG】✗✓**（2026-10-01 加 ✓）。
 *
 * ## 为什么非有这个 ✗
 *
 * 用户报的是三句话 ✓：
 * ```
 * ① 滚动无效，只能鼠标去拖滚动条
 * ② 滚不到底
 * ③ 宽度：要么有横向滚动，要么自适应换行
 * ```
 * **⇒ 这三句全是【几何问题 ✗】** ✓ —— 而几何**猜不出来 ✗**：
 * `BorderLayout` 的 `CENTER` 在父容器比首选还矮时会被**压到 0 甚至负数** ✓，
 * `JScrollPane` 的 `preferredSize` **又是由内容算出来的** ✓ ——
 * **光看代码推不出"到底滚到了哪一格"** ✗。
 *
 * ## 为什么是"自己画"而不是 `screencapture` ✗✓
 *
 * 系统截图**这次根本拿不到像素** ✗：
 * ```
 * $ screencapture -x -o -l227 out.png
 * could not create image from window
 * $ screencapture -x -o full.png      # 2940×1912，全黑
 * ```
 * 原因：**屏幕锁着 / 被 shield** ✓（窗口清单里有 `universalAccessAuthWarn「录屏」` ✓）。
 * ⇒ **而 Swing 组件可以【自己 `paint` 到 `BufferedImage` ✓】** ✓ ——
 * **那才是真正的窗口截图 ✓**，而且**不依赖录屏权限、不怕锁屏** ✓✓。
 *
 * ⚠️ 这条也和本仓那条老规矩对得上 ✓：**"量的工具自己要先验一遍"** ✓ ——
 * 所以 [dump] 除了存图 ✓，**还会把每个组件的 `bounds` / `pref` / `min` / `max` 打出来 ✓**，
 * 让"图长什么样"和"数是多少"能**互相印证** ✓（只有图没有数 ⇒ 又变回"看截图下结论"✗）。
 *
 * ## 怎么开 ✓
 *
 * ```
 * AIRCONTROL_DIAG_LAYOUT=1            # 存到 <home>/layout-dump-<时间戳>.png
 * AIRCONTROL_DIAG_LAYOUT=/path/x.png  # 指定路径（以 .png 结尾时按路径用）
 * ```
 *
 * 默认**关着** ✓ —— 它只给排查用 ✓，平时不该产生文件 ✓。
 */
internal object LayoutDump {

    /** 环境变量名 ✓ —— 不设就是不转储 ✓。 */
    const val ENV = "AIRCONTROL_DIAG_LAYOUT"

    /** 设了没 ✓。 */
    fun enabled(): Boolean = !System.getenv(ENV).isNullOrBlank()

    /**
     * ⚠️ **窗口一被改大小，就再转储一次** ✗✓（2026-10-01 加 ✓）。
     *
     * ## 为什么要它 ✗
     *
     * 用户报的第三条是**宽度** ✓（原话："要么有横向滚动，要么自适应换行" ✓）——
     * 而"宽度对不对"**只有【把窗口拖窄】才看得出来** ✗：
     * `pack()` 出来的那一版**刚好装得下** ✓ ⇒ 光看启动那一眼，什么都发现不了 ✗。
     *
     * ⇒ 挂上这个监听 ✓ ⇒ `AIRCONTROL_DIAG_LAYOUT` 开着时，
     * **拖一次就存一张 ✓** —— 于是"窄到多少开始切"✗ 变成一个**数** ✓，不再靠猜 ✓。
     *
     * ⚠️ **没开环境变量时它什么都不做** ✓（`enabled()` 先判 ✓）⇒ 平时零开销 ✓。
     */
    fun watchResize(frame: java.awt.Window, fallbackDir: File, root: Component) {
        if (!enabled()) return
        frame.addComponentListener(
            object : java.awt.event.ComponentAdapter() {
                private var n = 0
                override fun componentResized(e: java.awt.event.ComponentEvent) {
                    // 拖动时事件很密 ✓ ⇒ 只在 **EDT 空下来之后**再量 ✓（不然会刷爆 ✓）。
                    SwingUtilities.invokeLater {
                        runCatching {
                            root.revalidate()
                            (root.parent as? javax.swing.JComponent)?.validate()
                            n += 1
                            dump("改了大小-$n", fallbackDir, root)
                        }
                    }
                }
            },
        )
    }

    /**
     * 转储一次 ✓ —— **必须已经在 EDT 上** ✓（外面用 [SwingUtilities.invokeLater] 包 ✓）。
     *
     * @param where 给日志用的名字 ✓（"创建时" / "刷新后" ✓）
     * @param fallbackDir 没指定路径时存哪儿 ✓
     */
    fun dump(where: String, fallbackDir: File, root: Component) {
        val spec = System.getenv(ENV)?.takeIf { it.isNotBlank() } ?: return
        val out = if (spec.endsWith(".png", ignoreCase = true)) File(spec)
        else File(fallbackDir, "layout-dump-$where.png")

        println("[diag] ════════ 布局转储（$where）════════")
        runCatching { out.parentFile?.mkdirs() }
        // ⚠️⚠️ **把【窗口尺寸 vs 屏幕可用区】也打出来** ✗✓（2026-10-01 加 ✓）。
        //
        // ## 为什么 ✗
        //
        // 用户第 ③ 条是「**打开时还不要超出屏幕**」✓ —— 而这一条**之前【量不了** ✗**】**：
        // 组件树里【没有"窗口"这一层** ✗**】**（那张图是**面板**自己 `paint` 的 ✓），
        // 而 `maximumWindowBounds` **也不是组件** ✓
        // ⇒ **"超没超屏"这件事【只能靠眼睛看** ✗**】** ✓ —— 那正是本仓反复吃亏的那种判据 ✓。
        //
        // ⚠️ **而"外面看"恰恰在锁屏时【做不到** ✗**】**（`screencapture` 黑屏 ✓）——
        // **所以必须在这儿打** ✓，**不然这条永远只能"我记得当时没超"** ✗。
        runCatching {
            val usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            // 找最外层那个 Window ✓（`root` 是面板 ✓，往上爬 ✓）。
            var w: java.awt.Component? = root
            while (w != null && w !is java.awt.Window) w = w.parent
            val win = w as? java.awt.Window
            if (win == null) {
                println("[diag] ⚠️ 找不到外层 Window ✗ ⇒ 窗口尺寸那一条【没量到】")
            } else {
                val b = win.bounds
                val fits = b.x >= usable.x && b.y >= usable.y &&
                    b.x + b.width <= usable.x + usable.width &&
                    b.y + b.height <= usable.y + usable.height
                println(
                    "[diag] 窗口 bounds=${b.x},${b.y} ${b.width}x${b.height} " +
                        "／ 屏幕可用区=${usable.x},${usable.y} ${usable.width}x${usable.height} " +
                        "／ ${if (fits) "✅ 装得下" else "❌ 超出屏幕"}" +
                        "（第 ③ 条判据就是这个 ✓）",
                )
            }
        }.onFailure { println("[diag] ⚠️ 窗口尺寸没量到：$it") }
        printTree(root, 0)

        runCatching {
            val w = root.width.coerceAtLeast(1)
            val h = root.height.coerceAtLeast(1)
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            try {
                root.printAll(g)
            } finally {
                g.dispose()
            }
            ImageIO.write(img, "png", out)
            println("[diag] 已存图：${out.absolutePath}（${w}×${h}）")
        }.onFailure { println("[diag] ⚠️ 存图失败：$it") }

        // ⚠️⚠️ **再存一张【整页图】✗✓**（2026-10-01 加 ✓）—— 上面那张只是**视口那一屏** ✓。
        //
        // 为什么非要有它 ✗：**布局的毛病【恰恰长在看不见的那截上】✗✓**。
        // 实测那次就是这样 ✓：`root`（滚动条里那个 view ✓）是 **874** 高 ✓、
        // 而视口只有 **788** ✓ —— 底下那 **86 点**（**权限区 ＋ 关闭说明** ✓）
        // **从来没进过任何一张截图** ✗ ⇒ "底下到底长什么样"**只能靠猜** ✗✓ ——
        // **而用户报的正是"滚不到底"** ✓。
        //
        // ⇒ 直接把 `view`（那个 874 高的面板 ✓）画出来 ✓ ⇒ **整页一眼看全 ✓**：
        // 哪块挤了、哪块被切了、哪块留白过多 ✓，全在同一张图上 ✓。
        val sp = root as? JScrollPane ?: return
        val view = sp.viewport?.view ?: return
        runCatching {
            val w = view.width.coerceAtLeast(1)
            val h = view.height.coerceAtLeast(1)
            // 只有"内容比视口高"时才另存 ✓ —— 一样高的话上面那张就是整页 ✓，别存重复的 ✓。
            if (h <= sp.viewport.extentSize.height) return@runCatching
            val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            val g = img.createGraphics()
            try {
                view.printAll(g)
            } finally {
                g.dispose()
            }
            val full = File(out.parentFile, out.nameWithoutExtension + "-整页.png")
            ImageIO.write(img, "png", full)
            println("[diag] 已存【整页】图：${full.absolutePath}（${w}×${h}）")
        }.onFailure { println("[diag] ⚠️ 整页图失败：$it") }
        println("[diag] ════════ 转储结束 ════════")
    }

    /** 逐层打印 ✓ —— 只打"有意思"的层（滚动条 / 面板 / 有名字的 ✓），免得刷屏 ✓。 */
    private fun printTree(c: Component, depth: Int) {
        val pad = "  ".repeat(depth + 1)
        val b = c.bounds
        val sb = StringBuilder()
        sb.append(pad)
            .append(c.javaClass.simpleName)
        (c as? javax.swing.JComponent)?.let { }
        if (c.name != null) sb.append(" name=").append(c.name)
        sb.append("  bounds=").append(b.x).append(',').append(b.y)
            .append(' ').append(b.width).append('x').append(b.height)
        val pref = c.preferredSize
        sb.append("  pref=").append(pref.width).append('x').append(pref.height)
        val min = c.minimumSize
        sb.append("  min=").append(min.width).append('x').append(min.height)
        // 可见性只有 false 才打 ✓（true 是常态 ✓）
        if (!c.isVisible) sb.append("  ⚠️invisible")
        println("[diag] $sb")

        if (c is JScrollPane) {
            val vp = c.viewport
            val v = vp.view
            println(
                "[diag] $pad  ↳ 视口 extent=${vp.extentSize.width}x${vp.extentSize.height}" +
                    " view=${vp.viewSize.width}x${vp.viewSize.height}" +
                    " 竖向条=${c.verticalScrollBar.isVisible}" +
                    " 横向条=${c.horizontalScrollBar.isVisible}" +
                    " 能滚到=${c.verticalScrollBar.maximum - c.verticalScrollBar.visibleAmount}" +
                    " 现在=${c.verticalScrollBar.value}",
            )
            if (v != null) {
                println(
                    "[diag] $pad  ↳ view 的 pref=${v.preferredSize.width}x${v.preferredSize.height}" +
                        " min=${v.minimumSize.width}x${v.minimumSize.height}",
                )
            }
        }
        if (c is Container) {
            for (child in c.components) printTree(child, depth + 1)
        }
    }
}
