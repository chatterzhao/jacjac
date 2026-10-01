package dev.aircontrol.app.store

import kotlin.random.Random
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSUserDefaults
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIDevice

/**
 * 连接历史的 iOS 落盘。
 *
 * ## 存在哪儿，以及为什么是安全的
 *
 * 用 **`NSUserDefaults`** ✓（对应 Android 那份的 `SharedPreferences(MODE_PRIVATE)` ✓）——
 * 文件落在 **App 沙箱**里 ✓（`Library/Preferences/<bundle-id>.plist` ✓），别的 App 读不到 ✓。
 * 这正是"缓存 PIN 可接受"的前提 ✓（见 [ConnEntry] 的注释 ✓）。
 *
 * ⚠️ **和 Android 那处不一样的一点** ✓（如实记 ✓）：Android 侧还有 manifest 里
 * `allowBackup="false"` 挡云备份 ✓，而 iOS 的 `NSUserDefaults` **会被 iCloud/iTunes 备份带走** ✗。
 * PIN 是**一次性、短时效**的 ✓（用完即废 ✓），令牌又长又不可枚举 ✓ ⇒ 现状可接受 ✓；
 * 要更强的话下一步是把令牌挪进 **Keychain** ✓（`kSecAttrAccessibleWhenUnlockedThisDeviceOnly` ✓
 * 能把"跟着备份跑到别的设备"这条堵掉 ✓）—— 那是独立的一件活 ✓，**这一轮没做** ✗。
 *
 * 格式与 Android **逐字节一致** ✓ —— ⚠️ **而且现在真的是同一份代码** ✓✓
 *（2026-09-30 改 ✓）：编解码都在 `commonMain` 的
 * `encodeConnHistory` / `parseConnHistory` ✓，**键名**也在共同层（`CONN_HISTORY_KEY` ✓）。
 * 这里只留**平台独有的那一半**：`NSUserDefaults` 的读写 ✓。
 *
 * ⚠️ 原来这一段承认过"**两边不共用代码 ⇒ 序列化是两份实现**" ✗ ——
 * 那正是用户点出的架构问题 ✓（不含平台类型的代码不该待在原生侧 ✓），已纠正 ✓。
 */
/*
 * ⚠️ **键名与分隔符都移到 commonMain 了** ✓✓（见 `encodeConnHistory` 的 KDoc ✓）——
 * 原来两端各留一份 ✗，一旦写歪就是"**静默丢历史**"✗（最难查的那种 ✓）。
 */
private const val KEY_HISTORY = CONN_HISTORY_KEY

/** 与 Android 同一份 `NSUserDefaults` 替身 ✓（Android 那边叫 prefs() ✓）。 */
private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

actual fun loadConnHistory(): List<ConnEntry> {
    val raw = defaults().stringForKey(KEY_HISTORY) ?: return emptyList()
    // 令牌在**另一处**（`token:<host>:<port>`）—— 必须一起取回来，理由见 parseConnHistory 的 KDoc
    return parseConnHistory(raw) { host, port -> loadDeviceToken("$host:$port") }
}

actual fun saveConnHistory(entries: List<ConnEntry>) {
    // 编码在**共享层** ✓（原来两端各写一遍 ✗ —— 见 encodeConnHistory ✓）
    val raw = encodeConnHistory(entries)
    // 写失败就失败：缓存是便利，不该拖垮连接流程（和 Android 那份同一条规矩 ✓）
    defaults().setObject(raw, forKey = KEY_HISTORY)
}

actual fun nowMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

// ── 设备标识与令牌 ──

private const val KEY_DEVICE_ID = "device_id"
private const val TOKEN_PREFIX = "token:"

/**
 * 手机型号（给人看的名字）。
 *
 * ⚠️ **iOS 16 起 `UIDevice.name` 拿不到用户起的名字了** ✗✓（系统直接回一个泛化的
 * `"iPhone"` ✓，苹果为隐私收的 ✓）⇒ 这里**不用它** ✓，改用 `model` ＋ `systemName` ✓。
 * 这与 Android 那份的取舍一致 ✓：**宁可显示"iPhone"，也别退回地址** ✓ ——
 * 地址在审批提示里认不出是谁 ✓，那正是当初要修的问题 ✓。
 *
 * ⚠️ 模拟器上 `model` 是 `"iPhone"` 之类 ✓、`systemName` 是 `"iOS"` ✓ ——
 * 拼出来是 `"iPhone (iOS)"` ✓，**不假装知道**具体机型 ✓。
 */
actual fun deviceDisplayName(): String {
    val device = UIDevice.currentDevice
    val model = runCatching { device.model }.getOrNull()?.trim().orEmpty()
    val system = runCatching { device.systemName }.getOrNull()?.trim().orEmpty()
    return when {
        model.isEmpty() && system.isEmpty() -> "iOS 设备"
        model.isEmpty() -> system
        system.isEmpty() -> model
        else -> "$model ($system)"
    }
}

/**
 * 随机生成一次并持久化。
 *
 * 用 16 字节随机经 **Base64 URL 安全编码、且不带 padding** ✓ ——**不含 `+/=`** ✓，
 * 便于进 URL、日志、文件名 ✓（与 Android 那份的 `URL_SAFE or NO_WRAP or NO_PADDING` 对齐 ✓）。
 *
 * ⚠️ **不用 `identifierForVendor`** ✗✓（那才是 iOS 上的"现成答案" ✓）：它是**平台标识** ✓
 * （同一厂商的 App 之间可关联 ✓，而且**卸载重装会变** ✗✓ —— 那正好破坏了"Server服务端认得出
 * 这是同一台手机"✓）。这里只需要"本 App 自己认得出" ✓ ⇒ 自己生成 + 自己存 ✓ 更贴题 ✓。
 */
actual fun loadOrCreateDeviceId(): String {
    defaults().stringForKey(KEY_DEVICE_ID)?.takeIf { it.isNotBlank() }?.let { return it }
    val bytes = Random.nextBytes(16)
    val id = bytes.toNSData().base64EncodedStringWithOptions(0u)
        .replace('+', '-')
        .replace('/', '_')
        .trimEnd('=')
    defaults().setObject(id, forKey = KEY_DEVICE_ID)
    return id
}

/** `ByteArray → NSData` ✓（拷一份 ✓ —— NSData 要自己持有一块内存 ✓）。 */
@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toNSData(): NSData = usePinned { pinned ->
    NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
}

/**
 * 设备令牌的读写 —— 和 PIN 同一个 `NSUserDefaults` ✓（保护级别见文件头 ✓）。
 *
 * ⚠️ 它确实比 PIN 更值钱（长期有效 ✓），但它也**更长、不可枚举** ✓，
 * 撤销只要在Server服务端删掉记录或手机上手工断一次 ✓。要更强 ⇒ Keychain ✓（这一轮没做 ✗）。
 */
actual fun loadDeviceToken(key: String): String =
    defaults().stringForKey(TOKEN_PREFIX + key).orEmpty()

actual fun saveDeviceToken(key: String, token: String) {
    if (token.isBlank()) defaults().removeObjectForKey(TOKEN_PREFIX + key)
    else defaults().setObject(token, forKey = TOKEN_PREFIX + key)
}

actual fun loadFlag(key: String, default: Boolean): Boolean {
    // ⚠️ `NSUserDefaults` 没有"这个键在不在"的布尔查询 ✓（`boolForKey` 对不存在的键回 `false` ✗）
    // ⇒ 用 `objectForKey` 先判存在 ✓，否则**用户选的 `false` 和"没设过"分不开** ✗✓
    //（Android 那份的 `getBoolean(key, default)` 天然分得开 ✓ —— 这里必须自己补上 ✓）。
    val has = defaults().objectForKey(key) != null
    return if (has) defaults().boolForKey(key) else default
}

actual fun loadString(key: String, default: String): String {
    // ⚠️ 这里**没有** `loadFlag` 那个"分不清没设过"的坑 ✓ ——
    //   `stringForKey` 对不存在的键回 `null` ✓，`?: default` 就分得开 ✓
    //（而 `boolForKey` 对不存在的键回 `false` ✗ ⇒ 那边才要先用 `objectForKey` 判存在 ✓）。
    return defaults().stringForKey(key) ?: default
}

actual fun saveString(key: String, value: String) {
    defaults().setObject(value, key)
}

actual fun saveFlag(key: String, value: Boolean) {
    // 写失败就失败：这是个界面偏好，不该拖垮任何东西（同 Android ✓）
    defaults().setBool(value, forKey = key)
}
