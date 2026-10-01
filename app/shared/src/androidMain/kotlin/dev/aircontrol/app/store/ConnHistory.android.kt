package dev.aircontrol.app.store

import android.content.Context
import dev.aircontrol.app.notify.AirAndroidContext

/**
 * 连接历史的 Android 落盘。
 *
 * **用 `MODE_PRIVATE`**：文件落在 `/data/data/<包名>/shared_prefs/`，
 * 其他应用读不到（应用沙箱）。配合 manifest 里的 `allowBackup="false"`，
 * 也不会被云备份带出去——这两条是「缓存 PIN 可接受」的前提（见 [ConnEntry] 的注释）。
 *
 * 格式用最朴素的 TSV，不引序列化：内容就四个字段，且 PIN 是纯数字（见 pairing 解析），
 * 分隔符不会出现在值里。
 */
private const val PREF_NAME = "aircontrol_connections"
/*
 * ⚠️ **键名与分隔符都移到 commonMain 了** ✓✓（见 `encodeConnHistory` 的 KDoc ✓）——
 * 原来两端各留一份 ✗，一旦写歪就是"**静默丢历史**"✗（最难查的那种 ✓）。
 */
private const val KEY_HISTORY = CONN_HISTORY_KEY

actual fun loadConnHistory(): List<ConnEntry> {
    val context = AirAndroidContext.require() ?: return emptyList()
    val raw = runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_HISTORY, null)
    }.getOrNull() ?: return emptyList()
    // 令牌在**另一处**（`token:<host>:<port>`）——必须一起取回来，理由见 parseConnHistory 的 KDoc
    return parseConnHistory(raw) { host, port -> loadDeviceToken("$host:$port") }
}

actual fun saveConnHistory(entries: List<ConnEntry>) {
    val context = AirAndroidContext.require() ?: return
    // 编码在**共享层** ✓（原来两端各写一遍 ✗ —— 见 encodeConnHistory ✓）
    val raw = encodeConnHistory(entries)
    // 写失败就失败：缓存是便利，不该拖垮连接流程
    runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY, raw)
            .apply()
    }
}

actual fun nowMs(): Long = System.currentTimeMillis()

// ── 设备标识与令牌 ──

private const val KEY_DEVICE_ID = "device_id"
private const val TOKEN_PREFIX = "token:"

private fun prefs() =
    AirAndroidContext.require()?.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

/**
 * 随机生成一次并持久化。
 *
 * 用 16 字节随机经 Base64 URL 安全编码——**不含 `+/=`**，便于进 URL、日志、文件名。
 * 不用 Android ID / IMEI：那是**平台标识**，跨 App 可关联到用户，
 * 而且新版系统也拿不到了。这里只需要"本 App 认得出这是同一台手机"。
 */
/**
 * 手机型号（给人看的名字）。
 *
 * ⚠️ **取不到就退回一个中性说法，别退回地址** —— 地址在审批提示里认不出设备，
 * 那正是当初要修的问题。宁可显示"Android 手机"。
 */
actual fun deviceDisplayName(): String {
    val model = runCatching { android.os.Build.MODEL }.getOrNull()
    val brand = runCatching { android.os.Build.MANUFACTURER }.getOrNull()
    val m = model?.trim().orEmpty()
    // ⚠️ 模拟器（以及一些定制 ROM）的 MANUFACTURER 就是字面量 `unknown` ——
    // 那不是品牌，是噪音。实测审批提示里出过 `unknown Android SDK built for arm64` ✗。
    val b = brand?.trim().orEmpty().takeIf { !it.equals("unknown", ignoreCase = true) }.orEmpty()
    // 型号里常常已经含品牌（"Pixel 7"），别重复成 "Google Pixel 7" 那种啰嗦写法
    return when {
        m.isEmpty() && b.isEmpty() -> "Android 手机"
        m.isEmpty() -> b
        b.isEmpty() || m.contains(b, ignoreCase = true) -> m
        else -> "$b $m"
    }
}

actual fun loadOrCreateDeviceId(): String {
    val p = prefs() ?: return ""
    p.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
    val bytes = ByteArray(16)
    java.security.SecureRandom().nextBytes(bytes)
    val id = android.util.Base64.encodeToString(
        bytes,
        android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
    )
    p.edit().putString(KEY_DEVICE_ID, id).apply()
    return id
}

/**
 * 设备令牌的读写。
 *
 * 存在**同一个 MODE_PRIVATE 的 prefs 里**——和 PIN 一样的保护级别
 * （应用沙箱 + `allowBackup="false"`，云备份和别的应用都拿不到）。
 *
 * 它确实比 PIN 更值钱（长期有效），但它也**更长、不可枚举**，
 * 而且撤销只要在Server服务端删掉记录或手机上手工断一次。
 * 要更强的话下一步是把整个 prefs 用 Keystore 加一层——那是独立的活。
 */
actual fun loadDeviceToken(key: String): String {
    val p = prefs() ?: return ""
    return p.getString(TOKEN_PREFIX + key, "").orEmpty()
}

actual fun saveDeviceToken(key: String, token: String) {
    val p = prefs() ?: return
    if (token.isBlank()) p.edit().remove(TOKEN_PREFIX + key).apply()
    else p.edit().putString(TOKEN_PREFIX + key, token).apply()
}

actual fun loadFlag(key: String, default: Boolean): Boolean {
    val context = AirAndroidContext.require() ?: return default
    return runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(key, default)
    }.getOrDefault(default)
}

actual fun loadString(key: String, default: String): String {
    val context = AirAndroidContext.require() ?: return default
    return runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(key, default) ?: default
    }.getOrDefault(default)
}

actual fun saveString(key: String, value: String) {
    val context = AirAndroidContext.require() ?: return
    runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }
}

actual fun saveFlag(key: String, value: Boolean) {
    val context = AirAndroidContext.require() ?: return
    // 写失败就失败：这是个界面偏好，不该拖垮任何东西
    runCatching {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(key, value).apply()
    }
}
