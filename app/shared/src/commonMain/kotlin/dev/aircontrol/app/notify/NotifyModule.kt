package dev.aircontrol.app.notify

import com.tencent.kuikly.core.module.CallbackFn
import com.tencent.kuikly.core.module.Module
import com.tencent.kuikly.core.nvi.serialization.json.JSONObject
import com.tencent.kuikly.core.pager.Pager

/**
 * ⚠️⚠️ **通知权限 —— 按官方做法：一个 Kuikly `Module`** ✗✓（2026-10-01 新建 ✓）。
 *
 * ## 它替掉了什么 ✗
 *
 * 原来这条路上有四样东西 ✓：
 * ```
 * commonMain  object NotifyBridge { var ask: () -> Unit = {} }   ← 自创的桥 ✗
 * commonMain  expect fun askNotificationPermissionIfNeeded()
 * androidMain actual { NotifyBridge.ask() }                      ← 纯转发 ✗
 * iosMain     actual { 就地 requestAuthorization }                ← 真干活 ✓
 * androidApp  NotifyBridge.ask = { … }                           ← 宿主手动注册 ✗
 * ```
 *
 * **⇒ `kuikly-architecture` 第四节点名的正是这种写法** ✓：
 * > `object XxxBridge { var launcher: (() -> Unit)? }` ＋ 宿主手动注册 ✗
 * > **没有 `moduleName` 那种契约** ✗ ⇒ **宿主漏注册就【静默无效】** ✗✓
 * > （实测：**iOS 侧从未注册** `ScanBridge` / `NotifyBridge` / `ImageBridge` ✗）
 *
 * **那段历史是真的 ✓**：iOS 上通知权限**确实**从来没被请求过 ✓
 *（后来在 `QrScan.ios.kt` 里就地补上 ✓，提交 `052dd0cb` ✓）。
 *
 * ## `moduleName` 就是那份"契约" ✓
 *
 * **全端一致** ✓（Kuikly 侧这个常量 ＝ Android 注册的名字 ＝ iOS 的**类名** ✓）——
 * 漏了一端是**一眼能看出来的** ✓（[notificationModule] 返回 null ✓），
 * **而不是像桥那样静默什么都不做** ✗。
 */
class NotifyModule : Module() {

    override fun moduleName(): String = MODULE_NAME

    /**
     * **请求通知权限** ✓ —— 异步 ✓（`asyncToNativeMethod` ⇒ Native 侧在**主线程**执行 ✓）。
     *
     * ⚠️ 为什么必须异步 ✗：两端都要碰 UI 框架的东西 ✓
     *（Android 的 `requestPermissions` 要 Activity ✓、iOS 的 `UNUserNotificationCenter` 是 UIKit 那侧 ✓）
     * ⇒ **主线程**是硬要求 ✓。官方那张表写着 ✓：`syncToNativeMethod` 在 Kuikly 线程 ✓、
     * `asyncToNativeMethod` 在**主线程** ✓。
     *
     * ⚠️ **它不返回"用户同意了没"** ✗ —— 系统的规矩是**只弹一次** ✓，
     * 之后无论同意与否都不再弹 ✓ ⇒ 想知道结果要去**读授权状态** ✓（另一件事 ✓）。
     */
    fun askPermission(callback: CallbackFn? = null) {
        asyncToNativeMethod(METHOD_ASK, JSONObject(), callback)
    }

    companion object {
        /** ⚠️ **全端一致** ✓ —— Android/iOS 两处的名字都从这儿对 ✓。 */
        const val MODULE_NAME = "AirNotifyModule"

        /** 方法名 ✓ —— 同样要和两端 Native 实现里认的那个字符串一致 ✓。 */
        const val METHOD_ASK = "askPermission"
    }
}

/**
 * ⚠️⚠️ **取模块这一步【只能这么写】** ✗✓（2026-10-01 折腾五轮量出来的 ✓）。
 *
 * ## 为什么不在页面里直接 `acquireModule` ✗
 *
 * `kuikly-expand-api` 的示例是在页面里直接取 ✓，我照做了 ✓，**编译不过** ✗ ——
 * 而**真正的原因不是 API** ✗✓：**那段代码根本不在 `ConsolePage` 里** ✓，
 * 它在 `ConsoleCtx`（一个普通类 ✓，手里只有一个 `pagerId` 字符串 ✓）。
 * ⇒ `this` 从来就不是那个 `Pager` ✓。五种写法各自怎么挂的：
 * ```
 * acquireModule<NotifyModule>(NAME)      → Unresolved reference
 * this.acquireModule<…>(…)               → Unresolved reference
 * this@ConsolePage.acquireModule<…>(…)   → Unresolved label
 * val self = this; self.acquireModule(…) → Unresolved reference
 * val self: Pager = this; self.…         → expected Pager, actual ConsoleCtx   ← 这句就是答案 ✓
 * ```
 *
 * **⇒ 写成【显式 `Pager` 接收者上的调用】就成立** ✓（探针验过 ✓）。
 * **⇒ 那就把"取模块"收进这个扩展** ✓：形状是对的 ✓，
 * **而且以后每座搬过来的 Module 都从这儿取** ✓ —— 别在页面里各写各的 ✗。
 */
internal fun Pager.notificationModule(): NotifyModule? =
    acquireModule<NotifyModule>(NotifyModule.MODULE_NAME)
