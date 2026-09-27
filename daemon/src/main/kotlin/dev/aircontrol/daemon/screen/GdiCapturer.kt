package dev.aircontrol.daemon.screen

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.io.IOException

/**
 * 每多少帧打一次"进/出" ✓（2026-09-26 加 ✓ —— 每帧两行在 5fps 下就是**每秒 10 行** ✓，
 * 而 Windows 控制台输出很贵 ✓，叠上 `--log` 的 tee 写文件更贵 ✓）。
 *
 * 60 帧 ≈ 12 秒一行 ✓：既不刷屏 ✓，又保住"编号在走"这个关键判据 ✓
 *（**慢帧**另有单独日志 ✓，卡死照样看得见 ✓）。
 */
private const val LOG_EVERY_FRAMES = 60L

/**
 * **Windows 原生采集 —— GDI `StretchBlt`** ✓✓（2026-09-25 加 ✓，用户实测"画面那块是黑的" ✗）。
 *
 * ## 为什么不能用 `java.awt.Robot`（就是原来那个兜底）
 *
 * 它在**无头 / 服务会话**里会**永久阻塞** ✗ ——
 * `Robot.createScreenCapture` **不报错也不返回** ✓，本项目已经实测挂过 ✓
 *（日志原话：「采集调用挂住了（超过 20 秒没返回）」✓）。
 * 而 Windows 上原来**默认就走它** ✗（`Capturers.select` 的 nativeFactory 写死了 macOS 那个 ✓），
 * 于是手机上永远只有一块黑 ✓ —— 这不是"配置问题"，是**这个平台压根没实现** ✓。
 *
 * ## 为什么选 GDI 而不是 DXGI Desktop Duplication
 *
 * GDI 的 `StretchBlt` 从桌面 DC 拷一块像素 ✓：**几十行、零依赖、够用** ✓ ——
 * 这个场景是"看清那台机器在干什么" ✓，不是游戏串流 ✓。
 * DXGI 那条快得多 ✓，但要写 COM 接口 ✓、独占全屏程序还会拒 ✓ → 作为**第一版**不值得 ✓。
 *
 * ## ⚠️ 采的是**整块虚拟桌面**（2026-09-26 改）
 *
 * 原来源矩形写死 `(0, 0)` + `SM_CXSCREEN/SM_CYSCREEN` ✗ ——
 * 那两个数只描述**主显示器** ✓ → 接着第二块屏的用户**永远看不到它** ✗，
 * 而且**不报错** ✓（帧照流、尺寸也对 ✓）。现在取 [WindowsScreen.Bounds] ✓：
 * 虚拟桌面做源矩形 ✓、虚拟桌面的左上角作为归一化原点 ✓ ——
 * **注入侧 `WindowsHostInput` 读的是同一套** ✓✓。
 *
 * ⚠️ **单显示器时这两个矩形相等** ✓ → 本机（单屏 1366×768）上行为逐位不变 ✓，
 * 这也是这次改动能安全落地的前提 ✓。
 *
 * ## ⚠️ 一条必须如实说清的边界
 *
 * **它只在"有真桌面"的会话里才能抓到画面** ✓：
 * 服务会话（session 0）里抓出来是**整幅同色** ✓（没有桌面可言 ✓）。
 * 所以调用方拿到帧之后要**继续做那个"整幅同色"的自检** ✓，
 * 并且**不许**在这种情况下把 `screen` 报成 ok ✗（能力位不许撒谎 ✓）。
 */
internal class GdiCapturer(maxWidth: Int) : Capturer {

    override val backend: String = "Windows GDI（StretchBlt ✓）"

    override val width: Int
    override val height: Int

    /**
     * 桌面矩形（**虚拟桌面** ✓，2026-09-26 改）—— 抓帧时用它做源矩形 ✓，
     * 它的 `(x, y)` 同时是**归一化坐标的原点** ✓（见 [WindowsScreen] ✓）。
     *
     * 原来这里只取 `SM_CXSCREEN/SM_CYSCREEN` + 源矩形写死 `(0,0)` ✗ ——
     * 那两个数只描述**主显示器** ✓ → 接着第二块屏的用户**永远看不到它** ✗，
     * 而且**不会报错** ✓（帧照流、尺寸也对 ✓）。单屏机器上两者相等 ✓ → 行为逐位不变 ✓。
     */
    internal val source: WindowsScreen.Bounds
    private val srcWidth: Int get() = source.width
    private val srcHeight: Int get() = source.height

    init {
        source = WindowsScreen.boundsOf { index -> user32.GetSystemMetrics(index) }
        // ⚠️ **0x0 = 没有桌面** ✓（服务会话就是这个样子 ✓）→ 直接抛 ✓，
        // 让上层去报「原生采集不可用 + 原因」✓，而不是给一块黑还说好着呢 ✗。
        if (source.isEmpty) {
            throw IOException(
                "拿不到桌面尺寸（GetSystemMetrics 返回 ${source.width}x${source.height} ✓）" +
                    "——这台机器现在没有可用的桌面会话 ✓",
            )
        }
        val scale = if (srcWidth > maxWidth) maxWidth.toDouble() / srcWidth else 1.0
        width = (srcWidth * scale).toInt().coerceAtLeast(1)
        height = (srcHeight * scale).toInt().coerceAtLeast(1)
    }


    /** 采集序号 ✓（只为了在日志里把"进/出"配上对 ✓）。 */
    private val enterSeq = java.util.concurrent.atomic.AtomicLong()

    /** 桌面 DC ✓（**全程一个** ✓ —— 每帧要一个的话，几秒就把 GDI 资源耗光 ✓）。 */
    private val screenDc: Pointer = user32.GetDC(null)
        ?: throw IOException("拿不到桌面 DC（GetDC 返回空 ✓）——多半是没有桌面会话 ✓")
    private val memDc: Pointer = gdi32.CreateCompatibleDC(screenDc)
        ?: throw IOException("CreateCompatibleDC 失败 ✓")
    private val bitmap: Pointer = gdi32.CreateCompatibleBitmap(screenDc, width, height)
        ?: throw IOException("CreateCompatibleBitmap 失败 ✓")
    private val oldObj: Pointer? = gdi32.SelectObject(memDc, bitmap)

    /** 抓帧用的 DIB 缓冲 ✓（也**建一次** ✓ —— 每帧 new 一块 1MB 纯属浪费 ✓）。 */
    private val dib: Memory = Memory(width.toLong() * height * 4)

    /** 复用的目标数组 ✓（见 [dibToArgb] ✓ —— 每帧 new 一个 2M 的 IntArray 是白给的 GC 压力 ✓）。 */
    private val out: IntArray = IntArray(width * height)

    /** `GetDIBits` 要的那个头 ✓（也建一次 ✓ —— 每帧重建等于每帧白写 40 字节 ✓）。 */
    private val dibInfo: BITMAPINFO = BITMAPINFO().apply {
        bmiHeader.biWidth = width
        // **负高度 = 自上而下的 DIB** ✓✓ —— 省得自己翻行 ✓（翻行最容易写出上下颠倒的 bug ✓）
        bmiHeader.biHeight = -height
    }

    override fun capture(): IntArray {
        // ⚠️⚠️ **进入时也打一行** ✓✓（2026-09-26 加 —— 上一轮的教训 ✓）：
        // 原来只在**完成时**打印 ✓ → 于是"进去了没出来"的那种卡死**什么都不会打印** ✗，
        // 表现就是"一条慢帧都没有、但每拍都在超时" ✓（日志里 123 次挂住 ✓）。
        // 现在进出各一行、带**单调编号** ✓ → **最后一条只有"进"没有"出"的编号**就是卡住的那一次 ✓。
        val n = enterSeq.incrementAndGet()
        val enterMs = System.currentTimeMillis()
        // ⚠️⚠️ **每帧两行日志本身也是成本** ✗✓（2026-09-26 改 ✓，被"吃算力/耗电"那份分析逼出来 ✓）：
        //
        // 5fps × 两行 = **每秒 10 行** ✓ —— 而 Windows 上控制台输出**很贵** ✓（同步、进内核 ✓），
        // 再叠上 `--log` 的 tee 写文件 ✓ → 一开一整天光是"打日志"就吃掉可观的 CPU ✓✓，
        // 日志文件也会长到几百 MB ✓（实测 307 KB / 十来个钟头里的一小段 ✓）。
        //
        // 但**不能干脆不打** ✗ —— 上一轮正是靠"进/出 + 单调编号"才定位到"进去了没出来"的卡死 ✓
        //（注释就在下面 ✓）。所以照样打 ✓，只是**挑着打** ✓：
        // 开头几帧（确认链路通了 ✓）+ 每 [LOG_EVERY_FRAMES] 帧一行 ✓ + **慢帧一律打** ✓
        //（慢帧本来就有单独一行 ✓）。这样正常情况下**从每秒 10 行降到每 12 秒 2 行** ✓✓。
        val verbose = n <= 3 || n % LOG_EVERY_FRAMES == 0L
        if (verbose) println("[daemon] GDI #$n 进 ✓")
        // ⚠️⚠️ **不需要缩放时绝不能走 StretchBlt** ✗✓（2026-09-25 改 ✓ —— 实测教训）：
        // 第一版无条件 `StretchBlt` + `HALFTONE` ✓，结果 **1.4 fps** ✗
        //（日志：`20 帧 / 14.3 秒` ✓，目标是 5fps ✓）→ HALFTONE 是**重采样**路径 ✓，
        // 即使源和目标一样大也走慢路 ✓；而抓屏这条路上"不缩放"才是常态 ✓
        //（`maxWidth` 一般就等于桌面宽 ✓）。所以：**同尺寸走 `BitBlt`** ✓（纯内存拷贝 ✓），
        // 只有真的要缩小时才付 HALFTONE 的代价 ✓。
        // ⚠️ **分阶段计时** ✓✓（2026-09-26 加 —— 用来定位"单次采集为什么会挂过 20 秒" ✗）：
        // 实测过正常情况下一帧约 400ms ✓，所以**只在超过 1 秒时才打日志** ✓（不然会把日志刷爆 ✗）。
        // 三段分开记 ✓：blt（拷像素）/ dib（取位）/ conv（转 ARGB ✓）。
        // ⚠️ 源矩形用**虚拟桌面的左上角** ✓（多屏时可以是负的 ✓）——
        // 写死 `(0,0)` 的话第二块屏根本进不了画面 ✗（见类注释 ✓）。
        val t0 = System.nanoTime()
        val ok = if (width == srcWidth && height == srcHeight) {
            gdi32.BitBlt(memDc, 0, 0, width, height, screenDc, source.x, source.y, SRCCOPY)
        } else {
            gdi32.SetStretchBltMode(memDc, HALFTONE)
            gdi32.StretchBlt(
                memDc, 0, 0, width, height,
                screenDc, source.x, source.y, srcWidth, srcHeight, SRCCOPY,
            )
        }
        val t1 = System.nanoTime()
        if (!ok) throw IOException("抓屏调用失败 ✓（没有桌面会话时常见 ✓）")

        val lines = gdi32.GetDIBits(memDc, bitmap, 0, height, dib, dibInfo, DIB_RGB_COLORS)
        val t2 = System.nanoTime()
        if (lines == 0) throw IOException("GetDIBits 一行都没拿到 ✓")

        dibToArgb(dib, out, width * height)
        val t3 = System.nanoTime()
        val totalMs = (t3 - t0) / 1_000_000
        if (totalMs > 1000) {
            println(
                "[daemon] GDI 慢帧 $totalMs ms：抓屏=${(t1 - t0) / 1_000_000}ms " +
                    "取位=${(t2 - t1) / 1_000_000}ms 转ARGB=${(t3 - t2) / 1_000_000}ms " +
                    "（${width}x$height ✓）",
            )
        }
        if (verbose) {
            println(
                "[daemon] GDI #$n 出 ✓（${System.currentTimeMillis() - enterMs} ms，" +
                    "${width}x$height）",
            )
        }
        return out
    }

    override fun close() {
        runCatching { gdi32.SelectObject(memDc, oldObj) }
        runCatching { gdi32.DeleteObject(bitmap) }
        runCatching { gdi32.DeleteDC(memDc) }
        runCatching { user32.ReleaseDC(null, screenDc) }
    }


    private companion object {
        /**
         * ⚠️ **Kotlin 的 `interface : Library` 不会像 Java 那样自动生成 `INSTANCE`** ✗✓
         *（那次编译报的就是 `Unresolved reference 'INSTANCE'` ✓）→ 得自己 `Native.load` ✓。
         * 放在 companion 里 → **一个进程只加载一次** ✓。
         */
        val user32: User32 = Native.load("user32", User32::class.java)
        val gdi32: Gdi32 = Native.load("gdi32", Gdi32::class.java)

        const val SRCCOPY = 0x00CC0020
        const val HALFTONE = 4
        const val DIB_RGB_COLORS = 0
    }
}

/**
 * GDI 的 32bpp DIB（**BGRA 小端** ✓）→ 我们统一的 **ARGB** ✓✓。
 *
 * ## 为什么不是原来那个逐字节循环（2026-09-26 改，**先量过** ✓）
 *
 * 原来每像素做三次数组下标 + 三次移位 + 一次 OR ✓（`bytes[i*4]` / `[i*4+1]` / `[i*4+2]` ✓）。
 * 在一台真 Windows（1366×768）上量到的账（`GdiProbe`，30 帧平均 ✓）：
 *
 * ```
 * 逐字节循环  : 17.4 ms/帧
 * 整块拷贝+OR :  2.8 ms/帧      ← 快 6.2 倍
 * ```
 *
 * 而且**两边的输出逐位相同** ✓（同一个探针里 `Arrays.equals` 为真 ✓）——
 * 所以这不是"用画质换速度" ✗，是纯粹的浪费 ✓。
 *
 * ## 为什么可以整块拷贝
 *
 * `Memory.read(offset, int[], ...)` 按**本机字节序**把 4 字节读成 `Int` ✓。
 * x86/x64 与 ARM 上我们都是小端 ✓，而 DIB 里的字节序正是 `B,G,R,A` ✓ →
 * 读出来的 `Int` 低 24 位就是 `0x00RRGGBB` ✓、高 8 位是 DIB 的 alpha（GDI 通常是 0）✓。
 * 于是"补上不透明 alpha"就退化成**一次 OR** ✓ —— 不必逐通道搬 ✓。
 *
 * ⚠️ **`or 0xFF000000` 不能省** ✗✓：DIB 的 alpha 通道在 GDI 下常常是 0 ✓，
 * 而我们对外承诺的是"屏幕是不透明的、高 8 位恒为 0xFF" ✓（见 [Frame] ✓）——
 * 漏了它，经 [FrameImages] 之后画面会整块发黑 ✓，而采集侧的日志一切正常 ✓。
 *
 * @param count 像素数 ✓（= `width * height` ✓；传长度而不是取 `dst.size`，
 *   是为了让"复用数组"这件事**在签名上就看得见** ✓）
 */
internal fun dibToArgb(dib: Memory, dst: IntArray, count: Int) {
    require(count <= dst.size) { "目标数组太小：需要 $count，实际 ${dst.size} ✓" }
    dib.read(0, dst, 0, count)
    for (i in 0 until count) {
        dst[i] = dst[i] or ALPHA_OPAQUE
    }
}

/** 不透明 ✓（见 [dibToArgb] 的注释：DIB 的 alpha 在 GDI 下是 0，必须自己补 ✓）。 */
internal const val ALPHA_OPAQUE: Int = 0xFF shl 24

/** `GetDIBits` 要的那个头 ✓（只要头，不要调色板 —— 32bpp 用不上 ✓）。 */
@Structure.FieldOrder(
    "biSize", "biWidth", "biHeight", "biPlanes", "biBitCount", "biCompression",
    "biSizeImage", "biXPelsPerMeter", "biYPelsPerMeter", "biClrUsed", "biClrImportant",
)
internal class BITMAPINFOHEADER : Structure() {
    @JvmField var biSize: Int = size()
    @JvmField var biWidth: Int = 0
    @JvmField var biHeight: Int = 0
    @JvmField var biPlanes: Short = 1
    @JvmField var biBitCount: Short = 32
    @JvmField var biCompression: Int = 0 // BI_RGB
    @JvmField var biSizeImage: Int = 0
    @JvmField var biXPelsPerMeter: Int = 0
    @JvmField var biYPelsPerMeter: Int = 0
    @JvmField var biClrUsed: Int = 0
    @JvmField var biClrImportant: Int = 0
}

/** `BITMAPINFO` = 头 + 调色板 ✓（32bpp 下调色板为空 ✓，但结构体得在 ✓）。 */
@Structure.FieldOrder("bmiHeader")
internal class BITMAPINFO : Structure() {
    @JvmField var bmiHeader: BITMAPINFOHEADER = BITMAPINFOHEADER()
}

internal interface Gdi32 : Library {
    fun CreateCompatibleDC(hdc: Pointer?): Pointer?
    fun CreateCompatibleBitmap(hdc: Pointer?, width: Int, height: Int): Pointer?
    fun SelectObject(hdc: Pointer?, obj: Pointer?): Pointer?
    fun DeleteObject(obj: Pointer?): Boolean
    fun DeleteDC(hdc: Pointer?): Boolean
    fun BitBlt(dst: Pointer?, x: Int, y: Int, w: Int, h: Int, src: Pointer?, sx: Int, sy: Int, rop: Int): Boolean
    fun SetStretchBltMode(hdc: Pointer?, mode: Int): Int
    fun StretchBlt(
        dst: Pointer?, x: Int, y: Int, w: Int, h: Int,
        src: Pointer?, sx: Int, sy: Int, sw: Int, sh: Int, rop: Int,
    ): Boolean
    fun GetDIBits(
        hdc: Pointer?, hbm: Pointer?, start: Int, lines: Int,
        bits: Pointer?, info: BITMAPINFO, usage: Int,
    ): Int
}

internal interface User32 : Library {
    fun GetDC(hwnd: Pointer?): Pointer?
    fun ReleaseDC(hwnd: Pointer?, hdc: Pointer?): Int
    fun GetSystemMetrics(index: Int): Int
}
