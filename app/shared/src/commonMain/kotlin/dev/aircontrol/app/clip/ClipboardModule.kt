package dev.aircontrol.app.clip

import com.tencent.kuikly.core.module.Module
import com.tencent.kuikly.core.nvi.serialization.json.JSONObject
import com.tencent.kuikly.core.pager.Pager

/**
 * ⚠️⚠️ **剪贴板 —— 按官方做法：一个 Kuikly `Module`** ✗✓（2026-10-01 新建 ✓）。
 *
 * ## 它替掉了什么 ✗
 *
 * ```kotlin
 * // commonMain
 * object ClipboardBridge { var appContext: Any? = null }   ← 自创的桥 ✗
 * expect fun copyToClipboard(text: String)
 * // androidMain
 * actual fun copyToClipboard(text: String) {
 *     val ctx = ClipboardBridge.appContext as? Context ?: return    ← ⚠️ 【静默失败】✗✓
 *     …
 * }
 * // androidApp
 * ClipboardBridge.appContext = applicationContext     ← 宿主手动注册 ✗
 * ```
 *
 * **⚠️ 而它自己的 KDoc 里就写着那句要命的话** ✗✓：
 * > **「没注册就【静默失败** ✗**】—— 复制不成不该让页面崩，用户顶多自己长按选中 ✓」**
 *
 * **⇒ 那句话的前半段是真的 ✓、后半段是自我安慰** ✗：
 * **"复制不成"和"复制成了"在界面上【长得一模一样** ✗**】**（点完照样弹「已复制 ✓」✗），
 * 用户只会以为**自己粘错了** ✓ —— 这正是本仓反复吃过的那一类亏 ✓。
 *
 * ## 为什么剪贴板【必须自己写】，不能蹭官方的 ✗
 *
 * 查过了 ✓：Kuikly 自带的 Module 有 16 个 ✓
 *（`KRBackPress` / `KRCalendar` / `KRCodec` / `KRFile` / `KRFont` / `KRKeyboard` / `KRLog` /
 *  `KRMemoryCache` / `KRNetwork` / `KRNotify` / `KRPerformance` / `KRReflection` / `KRRouter` /
 *  `KRSharedPreferences` / `KRSnapshot` / `KRVsync` ✓），
 * **两端都【没有剪贴板** ✗**】**（只有 wx 小程序那半边有 `WXClipboardModule` ✓，那用不上 ✓）。
 * ⇒ **所以这一座得自己搬 ✓**，和通知那座一样 ✓。
 *
 * ## 为什么它特别适合搬 ✗✓
 *
 * **那座桥存在的【唯一理由】是"Android 要一个 `Context`** ✗**】**（见老 KDoc ✓）——
 * **而 `KuiklyRenderBaseModule` 自带 `getContext()`** ✓✓。
 * ⇒ **搬过来之后，那个"注入 context"的机制【整个不需要了** ✓**】**，
 * 连带"没注入就静默失败"那条路也**不存在了** ✓。
 *
 * ## ⚠️ 名字别和官方的撞 ✗✓
 *
 * 官方在**其他平台**有 `WXClipboardModule` / `KRWXClipboardModule` ✓（小程序那套 ✓）。
 * **iOS 的 ObjC 类名是全局的** ✗ ⇒ 本仓用 **`AirClipboardModule`** 前缀 ✓
 *（`NotifyBridge` 那次就是撞了官方自带的 `KRNotifyModule` ✓，见 `docs/architecture.md` ✓）。
 */
class ClipboardModule : Module() {

    override fun moduleName(): String = MODULE_NAME

    /**
     * **把一段文本放进系统剪贴板** ✓ —— 异步 ✓。
     *
     * ⚠️ 为什么必须异步 ✗：**iOS 的 `UIPasteboard` 只能在【主线程】碰** ✓
     *（和 UIKit 一样 ✓），而 Kuikly 的页面回调**不保证在主线程** ✓
     *（老 `Clipboard.ios.kt` 的 KDoc 记着这一条 ✓，那边是靠 `onMainThread` 兜的 ✓）。
     * 官方那张表写着 ✓：`syncToNativeMethod` 在 **Kuikly 线程** ✓、
     * `asyncToNativeMethod` 在**主线程** ✓ ⇒ **异步这一条直接把那个坑填了** ✓。
     *
     * ⚠️ **没有回调** ✗：这件事没有"成功/失败"可回 ✓（放进去了就是放进去了 ✓）。
     * 硬要回一个"成功"，只会**再造一个"看起来成功了"** ✗。
     */
    fun copyText(text: String) {
        asyncToNativeMethod(METHOD_COPY, JSONObject().apply { put(KEY_TEXT, text) }, null)
    }

    companion object {
        /** ⚠️ **全端一致** ✓ —— Android 注册名与 iOS **类名**都从这儿对 ✓。 */
        const val MODULE_NAME = "AirClipboardModule"

        /** 方法名 ✓ —— 两端 Native 实现里认的也是这个串 ✓。 */
        const val METHOD_COPY = "copyText"

        /** 参数名 ✓ —— 两端都按这个键取文本 ✓。 */
        const val KEY_TEXT = "text"
    }
}

/**
 * ⚠️ **取模块 —— 形状和 [dev.aircontrol.app.notify.notificationModule] 一样** ✗✓。
 *
 * **必须是「显式 `Pager` 接收者上的调用」** ✓ ——
 * 在页面类体里直接写 `acquireModule(...)` 会 `Unresolved reference` ✗
 *（原因是"你以为你在 `ConsolePage` 里、其实不在" ✓，详见 notify 那份的 KDoc ✓）。
 */
internal fun Pager.clipboardModule(): ClipboardModule? =
    acquireModule<ClipboardModule>(ClipboardModule.MODULE_NAME)
