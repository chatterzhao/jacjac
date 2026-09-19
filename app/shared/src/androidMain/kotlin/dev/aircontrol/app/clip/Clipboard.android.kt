package dev.aircontrol.app.clip

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/**
 * Android 侧：`ClipboardManager.setPrimaryClip`。
 *
 * 用 `applicationContext` 就够——剪贴板是系统服务，不需要 Activity。
 */
actual fun copyToClipboard(text: String) {
    val ctx = ClipboardBridge.appContext as? Context ?: return
    runCatching {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("aircontrol", text))
    }
}
