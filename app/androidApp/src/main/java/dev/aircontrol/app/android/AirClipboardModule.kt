package dev.aircontrol.app.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.tencent.kuikly.core.render.android.export.KuiklyRenderBaseModule
import org.json.JSONObject

/**
 * ⚠️⚠️ **`AirClipboardModule` 的 Android 实现** ✗✓（2026-10-01 新建 ✓）。
 *
 * ## 它替掉了什么 ✗
 *
 * ```kotlin
 * // Kuikly 侧
 * object ClipboardBridge { var appContext: Any? = null }
 * // 宿主里
 * ClipboardBridge.appContext = applicationContext
 * // actual
 * val ctx = ClipboardBridge.appContext as? Context ?: return    ← ⚠️ 静默失败 ✗
 * ```
 * **⚠️ 那座桥存在的【唯一理由】就是"Android 要一个 `Context`** ✗**】** ✓ ——
 * **而 `KuiklyRenderBaseModule` 自带 `getContext()`** ✓✓
 * ⇒ **搬过来之后，那套"注入 context"的机制整个不需要了** ✓，
 * 连带"没注入就静默失败"那条路也**不存在了** ✓。
 *
 * ## ⚠️ 名字全端一致 ✗✓
 * **`AirClipboardModule`** ✓ ＝ Kuikly 侧 `moduleName()` ✓ ＝ iOS 的**类名** ✓。
 * 刻意加了 `Air` 前缀 ✓：官方在别的平台有 `WXClipboardModule` ✓，
 * 而 **iOS 的 ObjC 类名是全局的** ✗（通知那次就撞过官方的 `KRNotifyModule` ✓）。
 */
class AirClipboardModule : KuiklyRenderBaseModule() {

    override fun call(method: String, params: String?, callback: ((Any?) -> Unit)?): Any? {
        when (method) {
            METHOD_COPY -> {
                // ⚠️ **参数是 JSON 字符串** ✓（`asyncToNativeMethod` 传 `JSONObject` 时会序列化 ✓，
                //   见官方「数据序列化规则」那张表 ✓）。
                val text = runCatching {
                    JSONObject(params.orEmpty()).optString(KEY_TEXT)
                }.getOrNull()
                if (text.isNullOrEmpty()) {
                    // ⚠️ **不认识的/空的参数要【说出来】✗✓** ——
                    // 两端把键名写岔了的话，这里就是唯一会响的地方 ✓
                    //（静默吃掉 = 又变回那座桥 ✗）。
                    android.util.Log.w(TAG, "收到的参数里没有「$KEY_TEXT」（params=$params）")
                    return null
                }
                copy(text)
            }
            else -> android.util.Log.w(TAG, "收到不认识的 method「$method」—— 两端名字是不是写岔了？")
        }
        return null
    }

    private fun copy(text: String) {
        val ctx: Context = context ?: run {
            android.util.Log.w(TAG, "拿不到 Context，这次复制跳过了")
            return
        }
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("aircontrol", text))
        }.onFailure {
            // ⚠️ **失败要留痕** ✗✓ —— 老桥在这里是 `?: return` ✓，
            // 于是"没复制上"和"复制上了"**在界面上长得一模一样** ✗。
            android.util.Log.w(TAG, "写剪贴板失败：${it::class.simpleName}: ${it.message}")
        }
    }

    companion object {
        /** ⚠️ **和 Kuikly 侧 `ClipboardModule` 一字不差** ✓。 */
        const val MODULE_NAME = "AirClipboardModule"
        const val METHOD_COPY = "copyText"
        const val KEY_TEXT = "text"

        private const val TAG = "AirControl/ClipboardModule"
    }
}
