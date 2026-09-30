package dev.aircontrol.app.files

/**
 * 把下载下来的文件**存成手机上的一个文件** —— 平台相关的这一半。
 *
 * ## 为什么不存进 App 私有目录了事
 *
 * 私有目录（`/data/data/<pkg>/…`）对用户**几乎等于不存在** ✗：文件管理器看不到、
 * 别的 App 打不开、想发给别人也发不了 —— 那"下载"就白做了。
 * 所以 Android 上优先走 **MediaStore 的「下载」集合**：
 * 存完就出现在系统的「文件/下载」里，任何 App 都能打开 ✓，而且**不需要任何权限**
 *（API 29+ 的 scoped storage ✓）。
 *
 * 老系统（API < 29，本项目 minSdk 24）没有这条路，退回 **App 的外部文件目录**：
 * 至少能被文件管理器看到（`Android/data/<pkg>/files/Download/`），并**如实告诉用户路径** ✓。
 */
expect fun saveDownloadedFile(name: String, bytes: ByteArray): SaveResult

/**
 * 存盘结果。
 *
 * ⚠️ **[SaveResult.Failure] 必须把原因说清**：只说"保存失败"的话，用户既不知道
 * 文件去哪了、也不知道要不要重试 ✗。而 [SaveResult.Ok.location] 是要**显示给用户看**的
 *（"存哪了"是这一步唯一需要他知道的事）。
 */
sealed interface SaveResult {
    data class Ok(val location: String, val bytes: Int) : SaveResult
    data class Failure(val reason: String) : SaveResult
}

/**
 * 给文件挑一个安全的文件名。
 *
 * ⚠️ **必须做**：`name` 来自**Server服务端**（那台机器上的文件名），直接拿去拼路径的话，
 * `../../` 这种名字就能写到我们不希望的地方去 ✗。这里只保留最后一段、
 * 去掉路径分隔符与控制字符 —— 我们**不解析Server服务端的路径语义**，只取它的文件名。
 */
fun safeFileName(raw: String): String {
    val base = raw.substringAfterLast('/').substringAfterLast('\\')
    val cleaned = base.filter { it.code >= 32 && it != '/' && it != '\\' && it != ':' }
    return cleaned.ifBlank { "aircontrol-download" }.take(120)
}
