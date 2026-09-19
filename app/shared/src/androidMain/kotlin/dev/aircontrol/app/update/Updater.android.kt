package dev.aircontrol.app.update

import android.content.Intent
import android.net.Uri
import dev.aircontrol.app.notify.AirAndroidContext

/**
 * Android 侧打开外部链接。
 *
 * `FLAG_ACTIVITY_NEW_TASK` 是必须的：调用方可能不在 Activity 上下文里
 * （Kuikly 的页面回调没有 Activity 引用），不加这个 flag 会直接崩。
 *
 * 用 `runCatching` 包住：设备上可能没有浏览器（精简 ROM / 企业设备），
 * 那种情况下**打不开就打不开**，不该把 App 带崩。
 */
actual fun openUrl(url: String) {
    val context = AirAndroidContext.require() ?: return
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
