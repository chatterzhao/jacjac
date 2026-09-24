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
            ?: throw IOException("未找到原生采集库 libaircontrol_capture.dylib")
        lib = Native.load(path, CaptureNativeLib::class.java)
        val rc = lib.ac_capture_init(maxWidth)
        if (rc != 0) throw IOException("ScreenCaptureKit 初始化失败：" + explainCaptureCode(rc))
        width = lib.ac_capture_width()
        height = lib.ac_capture_height()
        if (width <= 0 || height <= 0) throw IOException("ScreenCaptureKit 返回了非法尺寸 ${width}x$height")
    }

    override fun capture(): IntArray {
        val rc = lib.ac_capture_frame(frame)
        if (rc != 0) throw IOException(explainCaptureCode(rc))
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
object Capturers {

    data class Selection(val capturer: Capturer, val reason: String)

    /**
     * [nativeFactory] / [awtFactory] 是**测试缝** ✓ —— 默认就是真的那两个 ✓，
     * 单测可以塞一个"一抓就抛"的假后端 ✓，把"兜底到底能不能用"这件事钉住 ✓✓。
     */
    fun select(
        maxWidth: Int,
        nativeFactory: (Int) -> Capturer = { ScreenCaptureKitCapturer(it) },
        awtFactory: (Int) -> Capturer = { AwtCapturer(it) },
    ): Selection {
        val native = runCatching { nativeFactory(maxWidth) }
        native.getOrNull()?.let {
            return Selection(it, "ScreenCaptureKit 原生采集（${it.width}x${it.height}，maxWidth=$maxWidth）")
        }
        val nativeError = native.exceptionOrNull()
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
 * 而**屏幕采集**这边**一条都没有** ✗ —— 缺权限时执行端只在**自己终端里**打印一行 ✓，
 * 用户在手机上**什么也看不到** ✗，更没有"点了就能到那一页"的按钮 ✓。
 * 这正是项目里那条老规矩要补的地方：**能力不可用要说清，而且要给一条现成的路** ✓✓。
 *
 * ⚠️ 打开它**必须用 `/usr/bin/open`** ✓，不能用 `java.awt.Desktop.browse` ✗ ——
 * 那个坑踩过（返回成功、屏幕上什么都没发生 ✓，见 `openInputSettings` 的注释 ✓）。
 */
internal const val SCREEN_RECORDING_SETTINGS_URL: String =
    "x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture"

internal fun explainCaptureCode(rc: Int): String {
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
    val likely = when (rc) {
        3, 4, 5 -> "。最常见的原因是**没有「屏幕录制」权限**" +
            "（系统设置 → 隐私与安全性 → 屏幕录制），也可能只是这一下采集流卡住了"
        else -> ""
    }
    return "ScreenCaptureKit 采集失败：$what（rc=$rc）$likely"
}
