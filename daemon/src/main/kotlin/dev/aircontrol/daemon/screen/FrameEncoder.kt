package dev.aircontrol.daemon.screen

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.awt.image.DirectColorModel
import java.awt.image.Raster
import java.io.ByteArrayOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.ImageWriter

/**
 * 帧编码器。**按编码阶梯协商选用**（docs/remote-desktop-design.md §4）。
 *
 * 首发只有 [JpegEncoder]——它在 JDK 里自带（`javax.imageio`），
 * 零新依赖、零原生库；WebP 要引 libwebp 的 JNI 封装，故列为可选升级档，
 * 走同一条协商路径接入，不影响这里的分层。
 */
interface FrameEncoder : AutoCloseable {
    /** 线上标识，Client客户端据此选解码器。 */
    val id: String

    fun encode(image: BufferedImage): ByteArray

    override fun close() {}
}

/** 像素 → `BufferedImage`，**零拷贝**：直接拿帧的 int 数组当光栅的数据缓冲。 */
object FrameImages {
    // 与 BufferedImage.TYPE_INT_RGB 的 ColorModel 等价（24 位，R/G/B 各 8 位）
    private val RGB_MODEL = DirectColorModel(24, 0xFF0000, 0x00FF00, 0x0000FF)
    private val MASKS = intArrayOf(0xFF0000, 0x00FF00, 0x0000FF)

    fun toImage(frame: Frame): BufferedImage {
        val raster = Raster.createPackedRaster(
            DataBufferInt(frame.argb, frame.argb.size),
            frame.width,
            frame.height,
            frame.width,
            MASKS,
            null,
        )
        return BufferedImage(RGB_MODEL, raster, false, null)
    }
}

/**
 * JPEG 编码。复用 [ImageWriter]——每次 `ImageIO.getImageWritersByFormatName`
 * 都有可观开销，而我们是每帧每块都要编一次。
 */
class JpegEncoder(private val quality: Float = DEFAULT_QUALITY) : FrameEncoder {

    override val id: String = ID

    private val writer: ImageWriter =
        ImageIO.getImageWritersByFormatName("jpeg").next()
            ?: error("JDK 未提供 JPEG 编码器")

    private val param: ImageWriteParam = writer.defaultWriteParam.apply {
        compressionMode = ImageWriteParam.MODE_EXPLICIT
        compressionQuality = quality.coerceIn(0.05f, 1.0f)
    }

    override fun encode(image: BufferedImage): ByteArray {
        val out = ByteArrayOutputStream(64 * 1024)
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            writer.write(null, IIOImage(image, null, null), param)
        }
        return out.toByteArray()
    }

    override fun close() {
        runCatching { writer.dispose() }
    }

    companion object {
        const val ID = "jpeg"
        const val DEFAULT_QUALITY = 0.72f
    }
}

/**
 * 编码协商（ADR-10 §4.3）：在**Client客户端声明且Server服务端已实现**的交集里取最强的一档。
 *
 * 与 ADR-8 是同一套模式——未验证/未实现的档不自动启用，选择结果可解释。
 * Stage A 只有 jpeg，但接口先按阶梯留好。
 */
/**
 * 画质档位：Client客户端在 `/screen` 的查询串里用 `q=low|normal|high` 说一句。
 *
 * ## 为什么要有它
 *
 * 省流量模式以前只降了**分辨率与帧率**（640 宽 / 1fps ✓），但**画质还是 0.72** ✗ ——
 * 而对"只是瞄一眼对面在干什么"来说，画质那一档的浪费一点不比分辨率小 ✓。
 * 三个杠杆一起用（分辨率 × 帧率 × 画质）才是量级上的省 ✓。
 *
 * ## 为什么是"档位"而不是让Client客户端直接给数字
 *
 * 直接给 0.0~1.0 的话，Client客户端可以传 `0.0`（整张黑）或 `1.0`（几十兆一帧）✗ ——
 * 那是把**Server服务端的资源**交给Client客户端随便定 ✓。档位是**受限的选择**：
 * 想要省就 low、想要清楚就 high，中间没有"把对面编码器拖死"的选项 ✓。
 *
 * 认不出的值 → [NORMAL]（**不报错** ✓：一个拼错的参数不该让屏幕流直接失败 ✗）。
 */
object ScreenQuality {
    /** 省流量档：文字仍可读，够看清"对面在干什么"。 */
    const val LOW = 0.40f

    /** 默认档（老版本 Client客户端不带 `q` 时就是它 —— 行为与以前完全一致 ✓）。 */
    const val NORMAL = 0.72f

    /** 看清文字细节（看代码/日志时用）。 */
    const val HIGH = 0.92f

    fun of(raw: String?): Float = when (raw?.trim()?.lowercase()) {
        "low", "l" -> LOW
        "high", "h" -> HIGH
        else -> NORMAL
    }
}

object FrameEncoders {
    /** Server服务端已实现的档，按能力从强到弱。 */
    private val IMPLEMENTED = listOf(JpegEncoder.ID)

    /** Server服务端已实现的编码 id，用于把「无共同编码」说清楚。 */
    fun implementedIds(): List<String> = IMPLEMENTED

    /**
     * @param clientCaps Client客户端声明支持的编码 id（握手时给）；空 = 不挑，用默认
     * @return 选中的编码器；无交集返回 null（调用方应回错误帧，而不是静默降级到未声明格式）
     */
    fun select(clientCaps: List<String>, quality: Float): Pair<FrameEncoder, String>? {
        val wanted = if (clientCaps.isEmpty()) IMPLEMENTED else clientCaps
        val picked = IMPLEMENTED.firstOrNull { it in wanted } ?: return null
        val reason = if (clientCaps.isEmpty()) {
            "Client客户端未声明编码，用Server服务端默认 $picked"
        } else {
            "Client客户端支持 $clientCaps，取交集里最强的 $picked"
        }
        return when (picked) {
            JpegEncoder.ID -> JpegEncoder(quality) to reason
            else -> null
        }
    }
}
