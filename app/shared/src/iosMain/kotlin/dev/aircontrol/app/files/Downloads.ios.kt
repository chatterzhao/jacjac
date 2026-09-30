package dev.aircontrol.app.files

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask

/**
 * iOS 这一侧：写进 App 的 **`Documents`** 目录 ✓。
 *
 * ⚠️ **用户在「文件」App 里看不看得见，取决于 Info.plist** ✗✓（这一条必须知道 ✓）：
 * `Documents` 只有配上 **`UIFileSharingEnabled`**（"iTunes 文件共享" ✓）
 * 与 **`LSSupportsOpeningDocumentsInPlace`** ✓ 才会出现在「文件 → 我的 iPhone → AirControl」下 ✓。
 * 不配的话文件**确实写成功了** ✓，但用户**找不到** ✗ —— 那正是 Android 那边
 * 反复强调的"写成功了却看不见"同类问题 ✓（那边靠 MediaStore 的「下载」集合 ✓，
 * 这边靠这两个 key ✓）。**这条要在宿主 App 的 Info.plist 里落实** ✓。
 *
 * ⚠️ 与 Android 那份的措辞差别（如实记 ✓）：Android 回的是 `"下载/<名字>"` ✓（它在系统的
 * 「下载」集合里 ✓）；iOS 回的是**绝对路径** ✓ —— 它没有"系统级下载目录"这种东西 ✗
 *（沙箱决定了每个 App 各写各的 ✓）。**位置文案不一样，是因为平台事实不一样** ✓，不是偷懒 ✓。
 */
@OptIn(ExperimentalForeignApi::class)
actual fun saveDownloadedFile(name: String, bytes: ByteArray): SaveResult {
    val fileName = safeFileName(name)
    return runCatching {
        val base = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String
            ?: return SaveResult.Failure("找不到 App 的 Documents 目录")
        val path = "$base/$fileName"
        // ⚠️ **用 `NSFileManager.createFileAtPath`，不用 `NSData.writeToFile`** ✗✓（2026-09-30 实测 ✓）：
        //   `writeToFile:atomically:` 是 NSData 的**分类方法** ✓ ⇒ Kotlin/Native 把它变成
        //   **扩展函数** ✓，得配对地 `import platform.Foundation.writeToFile` ✓ ——
        //   而那个 import 在**同时有 NSString 的同名方法**时解析得不清不楚 ✓
        //   （实测报的就是 `Unresolved reference 'writeToFile'` ✓）。
        //   `createFileAtPath` 是 NSFileManager 的**正牌实例方法** ✓，没有这层导入戏法 ✓ ——
        //   **能用正牌方法就别用分类** ✓，这条在 Kotlin/Native 里省事。
        val ok = NSFileManager.defaultManager.createFileAtPath(
            path,
            contents = bytes.toNSData(),
            attributes = null,
        )
        if (!ok) return SaveResult.Failure("写文件失败（磁盘满 / 权限）")
        SaveResult.Ok(location = path, bytes = bytes.size)
    }.getOrElse { SaveResult.Failure("存不下：${it::class.simpleName}: ${it.message}") }
}
