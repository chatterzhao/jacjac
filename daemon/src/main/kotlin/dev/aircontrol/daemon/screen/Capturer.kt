package dev.aircontrol.daemon.screen

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Robot
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException

/**
 * **"找不到原生采集库"这句话怎么说** ✓✓（2026-09-25 加，纯函数、单独测 ✓）。
 *
 * 为什么要抽出来 ✓：这句话原来**写死了 macOS 的库名** ✗ ——
 * 而 `Capturers.select` 的默认 `nativeFactory` 就是这个 macOS 采集器 ✓、
 * **没有按平台挑** ✗ → 于是在 **Windows 上**也会看到
 * "未找到原生采集库 `libaircontrol_capture.dylib`" ✓✓（真机日志里就是这么出现的 ✗），
 * 而 Windows 上**本来就没有**这个库 ✓ —— 一句话把人往错的方向带 ✓。
 *
 * @param osName `System.getProperty("os.name")` ✓（传进来是为了能测 ✓）
 */
internal fun nativeLibMissingMessage(osName: String): String =
    if (osName.startsWith("Mac", ignoreCase = true)) {
        "未找到原生采集库 libaircontrol_capture.dylib（它随发行版放在应用里 ✓；" +
            "源码构建时先跑 ./gradlew :daemon:installDist ✓）"
    } else {
        "这个平台（$osName）没有原生采集库 —— 它只有 macOS 版 ✓；" +
            "这里走 AWT 兜底 ✓（慢一点、但能用 ✓）"
    }

/**
 * 屏幕采集。**只负责「把像素取出来」**——不理解屏幕上是什么应用，
 * 不做逐应用适配（docs/remote-desktop-design.md §1.2）。
 *
 * 返回的 `IntArray` 是小端 ARGB，长度 `width * height`（见 [Frame]）。
 */
interface Capturer : AutoCloseable {
    /** 实际生效的后端，用于「结果必须可解释」。 */
    val backend: String
    val width: Int
    val height: Int

    /**
     * **这个后端到底有没有拿到"屏幕录制"权限** ✓✓（不知道就是 null ✓）。
     *
     * 为什么要它 ✓（2026-09-25 加）：原来的提示把 `rc=5`（**等画面超时** ✗）也说成
     * "多半没有屏幕录制权限 → 去开权限" ✗ —— 而真机实测过：**权限明明是好的一样会 rc=5**
     * （同一个二进制十几分钟前还在正常出帧 ✓）→ 用户照着提示去点，**当然没用** ✗✓。
     * 现在直接问系统（`CGPreflightScreenCaptureAccess` ✓）：**权限在，就别再让人去开** ✓；
     * 权限真缺，才给那一条路 ✓。这是"报错要指向真正的原因"那条老规矩 ✓。
     */
    val permissionGranted: Boolean? get() = null

    /** 取一帧。失败抛 [IOException]，由调用方决定降级还是上报错误。 */
    fun capture(): IntArray

    override fun close() {}
}

// ---------------------------------------------------------------- 原生（macOS）

/** 与 `daemon/native/macos/aircontrol_capture.m` 的 `ACFrame` 一一对应。 */
@Structure.FieldOrder("data", "width", "height", "bytesPerRow")
class ACFrame : Structure() {
    @JvmField var data: Pointer? = null
    @JvmField var width: Int = 0
    @JvmField var height: Int = 0
    @JvmField var bytesPerRow: Int = 0
}

private interface CaptureNativeLib : Library {
    fun ac_capture_init(maxWidth: Int): Int
    fun ac_capture_frame(out: ACFrame): Int
    fun ac_capture_width(): Int
    fun ac_capture_height(): Int
    fun ac_screen_permission(): Int
}

/**
 * macOS 原生采集（ScreenCaptureKit）。
 *
 * 为什么必须走原生：`CGDisplayCreateImage` 自 **macOS 15 起被标记为 obsoleted**
 * （编译器直接拒绝），而 ScreenCaptureKit 是 ObjC API，JNA 调不了——
 * 所以有一层自写的 C ABI shim（`native/macos/`）。这也正是 ADR-4 的既定路线。
 *
 * 顺带修掉一个已知缺陷：`java.awt.Robot` 在无头 JVM 里会永久阻塞
 * （phase0-acceptance.md §5），原生路径不经过 AWT，没有这个问题。
 */
class ScreenCaptureKitCapturer(maxWidth: Int) : Capturer {

    private val lib: CaptureNativeLib
    private val frame = ACFrame()

    override val backend: String = "screencapturekit"
    override val width: Int
    override val height: Int

    init {
        val path = NativeLibrary.resolve()
            ?: throw IOException(nativeLibMissingMessage(System.getProperty("os.name").orEmpty()))
        lib = Native.load(path, CaptureNativeLib::class.java)
        val rc = lib.ac_capture_init(maxWidth)
        if (rc != 0) {
            val perm = runCatching { lib.ac_screen_permission() != 0 }.getOrNull()
            throw CaptureFailedException(rc, "ScreenCaptureKit 初始化失败：" + explainCaptureCode(rc, perm))
        }
        width = lib.ac_capture_width()
        height = lib.ac_capture_height()
        if (width <= 0 || height <= 0) throw IOException("ScreenCaptureKit 返回了非法尺寸 ${width}x$height")
    }

    override fun capture(): IntArray {
        val rc = lib.ac_capture_frame(frame)
        if (rc != 0) {
            // 带上 **rc** ✓：上层据此区分"这一下超时（软的、可以继续等）"和"真的坏了" ✓。
            val perm = runCatching { lib.ac_screen_permission() != 0 }.getOrNull()
            throw CaptureFailedException(rc, explainCaptureCode(rc, perm))
        }
        val w = frame.width
        val h = frame.height
        val bpr = frame.bytesPerRow
        val ptr = frame.data ?: throw IOException("采集返回空缓冲")
        val out = IntArray(w * h)
        if (bpr == w * 4) {
            ptr.read(0, out, 0, w * h)
        } else {
            // 行可能有填充，逐行取
            for (y in 0 until h) ptr.read((y.toLong() * bpr), out, y * w, w)
        }
        // ⚠️⚠️ **缩放到请求的尺寸** ✓✓（2026-09-25 修，这是个真 bug ✓）。
        //
        // 起因（真机日志 ✓）：
        // ```
        // /screen attach 640x416 @1fps 采集=ScreenCaptureKit 原生采集（640x416，maxWidth=640）✓
        // 采集失败：帧大小 **1064960** 与 **640x416** 不符 ✗     ← 1064960 = 1280×832 ✓（屏幕原尺寸）
        // 连续失败 3 次，结束本连接 → 界面上就是"画面出不来" ✗
        // ```
        // 根因 ✓：**`SCScreenshotManager` 不理会 `SCStreamConfiguration` 的 width/height** ✗ ——
        // 那两项是给 `SCStream` 用的 ✓；截图这条路**永远返回屏幕原尺寸** ✓。
        // 于是 `ac_capture_width()` 报的是**请求的** 640 ✓（`TileDiffer` 按 640×416 建 ✓），
        // 实际帧却是 **1280×832** ✗ → 对不上 → **省流量模式整条黑掉** ✗。
        //
        // 🔑 关键线索是"**两个后端行为不一致**" ✓：**AWT 那条早就会缩放** ✓（`AwtCapturer.scaleTo` ✓），
        // 所以 AWT 在省流量下**是好的** ✓，只有原生这条坏 ✗ ——
        // 同一件事两个实现两种行为，正是这个项目反复吃亏的地方 ✓
        //（守卫里专门有一条"两个扫描器行为一致" ✓，就是这个道理 ✓）。
        //
        // 为什么修在 Kotlin 而不是 `.m` ✓：要保证的是"**交付给上层的尺寸 = 承诺给上层的尺寸**" ✓，
        // 而"承诺"（[width]/[height]）本来就来自 Kotlin 这边 ✓；改这里**不用重发 dylib** ✓。
        return if (w == width && h == height) out else scaleRgb(out, w, h, width, height)
    }

    /** 把原生缓冲区读成 `IntArray`（0xRRGGBB ✓）。 */
    private fun readPixels(raw: ByteArray, w: Int, h: Int, bpr: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * bpr
            for (x in 0 until w) {
                val o = row + x * 4
                val b = raw[o].toInt() and 0xFF
                val g = raw[o + 1].toInt() and 0xFF
                val r = raw[o + 2].toInt() and 0xFF
                out[y * w + x] = (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    companion object {
        /** 是否已获屏幕录制授权（macOS 的 TCC）。未加载到库时返回 null。 */
        fun permissionGranted(): Boolean? = runCatching {
            val path = NativeLibrary.resolve() ?: return null
            Native.load(path, CaptureNativeLib::class.java).ac_screen_permission() == 1
        }.getOrNull()
    }
}

/**
 * 原生库定位。按「显式指定 → 随发行版 → 开发构建目录 → 系统库路径」的顺序找，
 * 找不到就让上层降级到 AWT——**不因为缺一个原生库就整个不可用**。
 */
private object NativeLibrary {
    private const val NAME = "aircontrol_capture"

    fun resolve(): String? {
        val candidates = buildList {
            System.getProperty("aircontrol.capture.lib")?.let(::add)
            System.getenv("AIRCONTROL_CAPTURE_LIB")?.let(::add)
            // 随 installDist 分发：<dist>/lib/
            System.getProperty("java.class.path")
                ?.split(File.pathSeparator)
                ?.filter { it.endsWith(".jar") }
                ?.forEach { jar -> File(jar).parentFile?.let { add(File(it, libName()).path) } }
            // 开发构建目录（Gradle 的 JavaExec/test 工作目录是模块根 daemon/）
            add("daemon/build/native/${libName()}")
            add("build/native/${libName()}")
            add("native/${libName()}")
        }
        // 必须给绝对路径：JNA 只把「绝对路径」当路径直载，
        // 相对路径会被它当成库名去做 lib<name>.dylib 的平台名映射，必然失败。
        return candidates
            .firstOrNull { it.isNotBlank() && File(it).isFile }
            ?.let { File(it).absolutePath }
    }

    private fun libName(): String = "lib$NAME.dylib"
}

// ---------------------------------------------------------------- AWT 降级

/**
 * AWT `Robot` 降级实现。
 *
 * 保留它的理由：原生库缺失、ScreenCaptureKit 初始化失败、或跑在非 macOS 上时，
 * 截图能力**不能整个消失**——这正是「兜底层是不变量」那条约束（ADR-8）。
 * 代价是慢（实测全屏约 154ms/帧）且依赖 AWT，所以只做兜底。
 */
class AwtCapturer(maxWidth: Int) : Capturer {

    private val robot = Robot()
    private val source: Rectangle = Rectangle(Toolkit.getDefaultToolkit().screenSize)
    private val scale: Double =
        if (maxWidth <= 0 || source.width <= maxWidth) 1.0 else maxWidth.toDouble() / source.width

    override val backend: String = "awt-robot"
    override val width: Int = (source.width * scale).toInt().coerceAtLeast(1)
    override val height: Int = (source.height * scale).toInt().coerceAtLeast(1)

    override fun capture(): IntArray {
        val raw = robot.createScreenCapture(source)
        val scaled = if (scale == 1.0) raw else scaleTo(raw)
        val out = IntArray(width * height)
        scaled.getRGB(0, 0, width, height, out, 0, width)
        return out
    }

    private fun scaleTo(src: BufferedImage): BufferedImage {
        val dst = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = dst.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(src, 0, 0, width, height, null)
        } finally {
            g.dispose()
        }
        return dst
    }
}

// ---------------------------------------------------------------- 选择

/**
 * 采集后端选择：**原生优先，AWT 兜底，都不行才报错**。
 * 返回理由，日志与界面都要能说明「为什么用了这个后端」。
 */
/**
 * **按平台挑原生采集器** ✓✓（2026-09-25 修 ✓，用户实测"Windows 上画面是黑的" ✗）。
 *
 * 原来这里**写死了 macOS 那个** ✗（`{ ScreenCaptureKitCapturer(it) }` ✓）——
 * 于是在 Windows 上永远走到"原生采集不可用" ✓，再退到 `java.awt.Robot` ✗，
 * 而那条在服务/无头会话里会**永久阻塞** ✓（日志里就是"采集调用挂住了（超过 20 秒没返回）" ✓）。
 *
 * 这条注释的老版本还说过一句自我检讨 ✓："`Capturers.select` 的默认 `nativeFactory` 就是这个
 * macOS 采集器 ✓、**没有按平台挑** ✗" ✓ —— 现在补上了 ✓。
 */
internal fun defaultNativeCapturer(maxWidth: Int): Capturer {
    val os = System.getProperty("os.name").orEmpty()
    return when {
        os.startsWith("Mac") -> ScreenCaptureKitCapturer(maxWidth)
        os.startsWith("Win") -> GdiCapturer(maxWidth)
        else -> throw IOException("这个平台（$os）还没有原生采集实现 ✓ —— 缺的不是配置，是这个后端 ✓")
    }
}


object Capturers {

    data class Selection(val capturer: Capturer, val reason: String)

    /**
     * [nativeFactory] / [awtFactory] 是**测试缝** ✓ —— 默认就是真的那两个 ✓，
     * 单测可以塞一个"一抓就抛"的假后端 ✓，把"兜底到底能不能用"这件事钉住 ✓✓。
     */
    fun select(
        maxWidth: Int,
        nativeFactory: (Int) -> Capturer = ::defaultNativeCapturer,
        awtFactory: (Int) -> Capturer = { AwtCapturer(it) },
        /**
         * 还允不允许用 AWT 兜底 ✓（2026-09-25 加）。
         *
         * 为什么要有它 ✓：真机实测过 —— AWT 那条在授权对不上时会**挂住** ✗
         *（`Robot.createScreenCapture` 不报错也不返回 ✓）→ 于是"重建采集器"如果又挑到它 ✗，
         * 就**白重建**一次 ✓。挂了就记住它 ✓，下次重建直接跳过 ✓（宁可只报"原生不可用" ✓，
         * 也别再挂一次 ✓）。
         */
        allowAwt: Boolean = true,
    ): Selection {
        val native = runCatching { nativeFactory(maxWidth) }
        native.getOrNull()?.let {
            return Selection(it, // ⚠️ **别写死后端名** ✗✓（2026-09-25 修，Windows 实测暴露 ✓）：
                // 原来这里写死 "ScreenCaptureKit 原生采集…" ✓ —— 于是**在 Windows 上**（走的是 GDI ✓）
                // 日志里也照样报 ScreenCaptureKit ✗，用户/我自己都会被带偏 ✓。
                // 现在用采集器**自己声明的** backend ✓（能力必须说出来、且**不许撒谎** ✓）。
                "${it.backend}（${it.width}x${it.height}，maxWidth=$maxWidth）")
        }
        val nativeError = native.exceptionOrNull()
        if (!allowAwt) {
            throw IOException(
                "原生采集不可用（${nativeError?.message}），而 AWT 兜底上次**挂住**过 ✗ " +
                    "（不报错也不返回 ✓）→ 这次直接跳过它，免得再挂一次 ✓。",
            )
        }
        val awt = runCatching { awtFactory(maxWidth) }
        awt.getOrNull()?.let { cap ->
            // ⚠️⚠️ **兜底也要"真的抓一帧"才算数** ✓✓（2026-09-25 加）。
            //
            // 起因：`ScreenCaptureKit` 初始化失败时，这里会**直接宣称**"降级 AWT Robot" ✓ ——
            // 而实测（本机 macOS）：那条路**一帧都出不来** ✗（两次连接、各 10 秒，0 帧 0 字节 ✓）。
            // 原因很朴素 ✓：**macOS 上 `Robot` 抓屏同样要「屏幕录制」权限** ✗ ——
            // 缺的从来不是"哪个后端"，而是那个权限 ✓。于是"降级"承诺的"还能用，只是慢一点"，
            // 实际变成"什么都没有" ✗✓ —— 典型的**看起来成功了** ✓（本项目最忌讳的一类 ✓）。
            //
            // 现在：**先真抓一帧** ✓ —— 抓不动就**别选它** ✓，把两条路的真实原因一起说出来 ✓；
            // 抓得动但**整屏同色**（权限缺失的典型表现）→ 仍然选 ✓（也可能真是张空桌面 ✓），
            // 但理由里**如实写清** ✓。
            val probe = runCatching { cap.capture() }
            if (probe.isFailure) {
                throw IOException(
                    "有采集后端但抓不到画面：原生=${nativeError?.message}；" +
                        "AWT 兜底抓帧失败=${probe.exceptionOrNull()?.message}。" +
                        "macOS 上两种后端都要「屏幕录制」权限 —— 去 系统设置 → 隐私与安全性 → 屏幕录制 里放行。",
                )
            }
            val why = nativeError?.message ?: "未知"
            val uniform = runCatching { probe.getOrNull()?.let { isUniform(it) } ?: false }.getOrDefault(false)
            return Selection(
                cap,
                "降级 AWT Robot（原生不可用：$why）" +
                    if (uniform) {
                        " ⚠️ 试抓的那一帧是**整屏同色** —— 多半是**缺屏幕录制权限**（也可能真是一张空桌面）"
                    } else {
                        "（已试抓一帧 ✓）"
                    },
            )
        }

        throw IOException(
            "无可用的采集后端：原生=$nativeError；AWT=${awt.exceptionOrNull()?.message}",
        )
    }

    /** 一帧是不是"整屏一个颜色" ✓（权限缺失时典型就是这样 ✓）。纯函数 ✓，单独测 ✓。 */
    internal fun isUniform(pixels: IntArray): Boolean {
        if (pixels.isEmpty()) return true
        val first = pixels[0]
        for (p in pixels) if (p != first) return false
        return true
    }
}

/**
 * **把原生采集返回的错误码翻译成人话** ✓✓（2026-09-25 加）。
 *
 * 码是我们自己在 `aircontrol_capture.m` 里定的 ✓（不是系统码 ✓），所以这张表**不会漂** ✓：
 * ```
 * 1 = 参数不对      2 = 拿不到图像    3 = 初始化失败
 * 4 = 初始化超时（15 秒）             5 = **等画面超时（5 秒）**
 * 6 = 缓冲区分配失败                 7 = 画布创建失败
 * ```
 * 实测（本机 macOS）：`rc=5` = "初始化成了、但**一帧都不来**" ✓ —— 那正是
 * **没给「屏幕录制」权限**的典型样子 ✓（流跑着、画面不出来 ✓）。而原来只打印 `采集失败 rc=5` ✗ ——
 * 谁都看不懂 ✓，明明它指向一个**用户自己能解决**的原因 ✓。
 */
/**
 * **屏幕录制**那一页的深链 ✓✓（2026-09-25 加）。
 *
 * 为什么要有它 ✓：输入那边早就有一条"去开辅助功能权限"的路 ✓（`MacHostInput.permissionSettings` ✓），
 * 而**屏幕采集**这边**一条都没有** ✗ —— 缺权限时Server服务端只在**自己终端里**打印一行 ✓，
 * 用户在手机上**什么也看不到** ✗，更没有"点了就能到那一页"的按钮 ✓。
 * 这正是项目里那条老规矩要补的地方：**能力不可用要说清，而且要给一条现成的路** ✓✓。
 *
 * ⚠️ 打开它**必须用 `/usr/bin/open`** ✓，不能用 `java.awt.Desktop.browse` ✗ ——
 * 那个坑踩过（返回成功、屏幕上什么都没发生 ✓，见 `openInputSettings` 的注释 ✓）。
 */
internal const val SCREEN_RECORDING_SETTINGS_URL: String =
    "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture"

internal fun explainCaptureCode(rc: Int, permissionGranted: Boolean? = null): String {
    val what = when (rc) {
        1 -> "参数不对"
        2 -> "拿不到这一帧的图像"
        3 -> "初始化失败"
        4 -> "初始化超时（15 秒内没起来）"
        5 -> "**等画面超时**（5 秒内一帧都没来）"
        6 -> "缓冲区分配失败"
        7 -> "画布创建失败"
        else -> "未知错误"
    }
    // ⚠️⚠️ **这里的归因以前是错的** ✗✓（2026-09-25 修）：
    //
    // 原来只要是 3/4/5，就一律说"最常见的原因是没有「屏幕录制」权限 → 去开权限" ✗ ——
    // 而真机实测过：**权限明明是好的一样会 rc=5**（同一个二进制十几分钟前还在正常出帧 ✓，
    // 换个进程就间歇性超时 ✗）。用户照着提示跑去系统设置，**看到的当然是"已经开好了"** ✗✓ ——
    // 他反馈的原话就是："**安装过开启过还是提醒，比如屏幕录制等**" ✓。
    //
    // 现在**先问系统**（`ScreenCaptureKitCapturer.permissionGranted()` ✓）：
    //   · 权限**在** → 说"这一下画面没来（采集流卡住了），正在重试" ✓，**不给**「去开权限」✗
    //   · 权限**真缺** → 才给那条路 ✓，并提醒"给完要重启Server服务端" ✓（那是 macOS 的规矩 ✓）
    //   · **问不出来**（null ✓）→ 两条都说 ✓（宁可多说一句，也别指错路 ✗）
    val likely = when (rc) {
        3, 4, 5 -> if (permissionGranted == true) {
            // ⚠️⚠️ **第三种情况：preflight 说"有"、实际拿不到** ✗✓（2026-09-25 实测补上 ✓）。
            //
            // 真机上抓到过 ✓：`CGPreflightScreenCaptureAccess()` 回**真** ✓，而采集**连续失败 54 次、
            // 一帧都没来** ✗，降级到 AWT 兜底也一样失败（`rc=2 拿不到这一帧的图像` ✗）。
            // 也就是说 ✓：**"授权开关是开的"和"系统真把画面给你"是两件事** ✗✓ ——
            // 常见于授权跟某个**旧进程/旧路径**对上了 ✓（换过构建、换过启动方式、或系统升级之后 ✓）。
            // 这时候说"权限是好的，正在重试"**也**是误导 ✗（用户会一直等一个不会来的画面 ✓）。
            "。**授权显示是开着的** ✓，但系统实际没把画面给出来 ✗ —— 这多半是 macOS 的授权" +
                "和当前这个进程**对不上**了（换过Server服务端、换过启动方式、或系统升级之后常见 ✓）。" +
                "**先把Server服务端退出再启动一次** ✓；还不行就去 系统设置 → 隐私与安全性 → 屏幕录制" +
                "里**把Server服务端删掉、再加一次** ✓（开关来回拨一下也行 ✓）"
        } else {
            "。最常见的原因是**没有「屏幕录制」权限**" +
                "（系统设置 → 隐私与安全性 → 屏幕录制）。" +
                "**给完权限要重启Server服务端**" +
                "（退出去再启动一次 —— macOS 的规矩：已经跑着的进程拿不到新给的权限）" +
                "；也可能只是这一下采集流卡住了"
        }
        else -> ""
    }
    return "ScreenCaptureKit 采集失败：$what（rc=$rc）$likely"
}

/**
 * 把一帧按**最近邻**缩放到目标尺寸 ✓✓（纯函数 ✓，单独测 ✓）。
 *
 * 为什么要它 ✓：`SCScreenshotManager` 不理会配置里的宽高 ✗（见 `ScreenCaptureKitCapturer.capture` 的注释 ✓），
 * 所以"请求 640 宽"和"拿到 1280 宽"是常态 ✓ —— 上层（`TileDiffer`）按**承诺的**尺寸收帧 ✓，
 * 于是必须在这里**把尺寸对齐** ✓，否则整条流会被判成"帧大小不符"而黑掉 ✗。
 *
 * 最近邻够用 ✓：这一层是**带宽优化**（省流量 = 少传几倍字节 ✓），不是画质优化 ✓；
 * 而且真要在这一层做双线性，代价会落在**每一帧**上 ✓（1fps 时无所谓，5fps 全屏时就明显了 ✓）。
 * 画质那件事另有 Encoder 的 q 档在管 ✓。
 */
internal fun scaleRgb(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
    if (sw == dw && sh == dh) return src
    if (sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) return src
    val out = IntArray(dw * dh)
    for (y in 0 until dh) {
        val sy = (y.toLong() * sh / dh).toInt().coerceIn(0, sh - 1)
        val srcRow = sy * sw
        val dstRow = y * dw
        for (x in 0 until dw) {
            val sx = (x.toLong() * sw / dw).toInt().coerceIn(0, sw - 1)
            out[dstRow + x] = src[srcRow + sx]
        }
    }
    return out
}

/**
 * 采集失败的异常 ✓✓ —— **带上原生的 rc** ✓（2026-09-25 加）。
 *
 * 为什么要带 ✓：上层要据此区分两种完全不同的失败 ✓：
 * ```
 * rc=5（等画面超时）→ **软的** ✓：采集流卡了一下 ✓，可以继续等/重试 ✓，
 *                     界面该说"这一下画面没来，正在重试" ✓ —— **不该**叫人去开权限 ✗
 * 其它           → 硬失败 ✓：照旧按"连续几次就收摊"处理 ✓
 * ```
 * 原来只抛一个光秃秃的 `IOException` ✗ → 上层只能看**文字**猜 ✗（那是最脆的一种判断 ✓）。
 */
class CaptureFailedException(val rc: Int, message: String) : java.io.IOException(message) {
    /**
     * 是不是"这一下没来、但值得继续等"的那种 ✓。
     *
     * `5` = 等画面超时 ✓（原生那条 ✓）；`8` = **调用整个挂住了** ✗✓（2026-09-25 加 ✓）——
     * 真机实测：AWT 兜底那条在授权对不上的时候 `Robot.createScreenCapture` **不报错也不返回** ✗，
     * 采集循环就**永远停在那一帧上** ✓（表现是"没有画面、也没有任何错误" ✓，比报错难查得多 ✓）。
     * 两种情况都该"当一次失败、然后换一个采集器" ✓，所以都算软的 ✓。
     */
    val isSoftTimeout: Boolean get() = rc == 5 || rc == 8
}
