package dev.aircontrol.app.android

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.tencent.kuikly.core.render.android.KuiklyRenderViewContext
import com.tencent.kuikly.core.render.android.adapter.HRImageLoadOption
import com.tencent.kuikly.core.render.android.adapter.IKRImageAdapter
import java.util.concurrent.Executors

/**
 * Phase 0 图片适配器：只处理 daemon 推来的 `data:image/png;base64,…` 截图。
 *
 * Kuikly 默认适配器不认 base64 data URI，参考项目也是自己实现
 * （deepseek-harness-mobile/androidApp/.../adapter/KRImageAdapter.kt 的 loadFromBase64）。
 * 解码放子线程，避免几百 KB 的 PNG 阻塞 Kuikly 线程。
 */
class AirImageAdapter : IKRImageAdapter {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun fetchDrawable(
        imageLoadOption: HRImageLoadOption,
        callback: (drawable: Drawable?) -> Unit,
    ) {
        val src = imageLoadOption.src
        if (!src.startsWith("data:image")) {
            callback(null)
            return
        }
        io.execute {
            val drawable = runCatching {
                val bytes = Base64.decode(src.substringAfter(','), Base64.DEFAULT)
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?.let { BitmapDrawable(Resources.getSystem(), it) }
            }.getOrNull()
            main.post { callback(drawable) }
        }
    }

    override fun getDrawableWidth(
        kuiklyRenderViewContext: KuiklyRenderViewContext,
        drawable: Drawable,
    ): Float = drawable.intrinsicWidth.toFloat()

    override fun getDrawableHeight(
        kuiklyRenderViewContext: KuiklyRenderViewContext,
        drawable: Drawable,
    ): Float = drawable.intrinsicHeight.toFloat()
}
