package dev.aircontrol.app.update

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import dev.aircontrol.app.notify.AirAndroidContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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

/**
 * 下载 APK 到 `cache/updates/`，再交给系统安装器。
 *
 * 为什么不用 `DownloadManager`：它要等广播、还要处理通知栏那一套；
 * 这里只有几 MB，直接拉完就拉起安装器，路径可控、失败也能立刻回退到浏览器。
 *
 * ⚠️ `FileProvider` 是必须的：Android 7+ 直接 `file://` 会抛
 * `FileUriExposedException`。manifest 里已声明 `${applicationId}.fileprovider`
 * 和 `cache/updates/` 这一条路径（见 `res/xml/file_paths.xml`）。
 *
 * 返回 true 只代表**安装器已打开**；用户还要在系统界面点「更新/安装」。
 */
actual suspend fun installApkFromUrl(
    url: String,
    expectedSha256: String,
    onProgress: (Int) -> Unit,
): ApkInstallResult = withContext(Dispatchers.IO) {
        val context = AirAndroidContext.require() ?: return@withContext ApkInstallResult.FAILED
        try {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, "aircontrol-update.apk")
            val part = File(dir, "aircontrol-update.apk.part")

            var current = url
            var conn: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 4) {
                val c = (URL(current).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "AirControl-Android")
                }
                val code = c.responseCode
                if (code in 300..399) {
                    val location = c.getHeaderField("Location")
                    c.disconnect()
                    if (location.isNullOrBlank()) error("重定向没有 Location")
                    current = location
                    redirects++
                    continue
                }
                if (code !in 200..299) error("HTTP $code")
                conn = c
                break
            }
            val c = conn ?: error("重定向次数过多")

            val total = c.contentLengthLong
            var read = 0L
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        read += n
                        if (total > 0) onProgress(((read * 100) / total).toInt().coerceIn(0, 99))
                    }
                    out.flush()
                }
            }
            c.disconnect()

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha256.isNotBlank() && !actualSha.equals(expectedSha256, ignoreCase = true)) {
                part.delete()
                return@withContext ApkInstallResult.CHECKSUM_MISMATCH
            }

            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }

            // ⚠️ 哈希只证明"传输没坏"；**签名**才证明"还是同一个发布者"。
            // 系统安装器最终也会拒绝不同签名的更新，但我们先自己拒绝并说清楚原因。
            val currentSigner = signerDigest(context, context.packageName)
            val archiveSigner = signerDigest(context, target.absolutePath)
            if (currentSigner.isNullOrBlank() || archiveSigner.isNullOrBlank() ||
                !currentSigner.equals(archiveSigner, ignoreCase = true)
            ) {
                target.delete()
                return@withContext ApkInstallResult.SIGNATURE_MISMATCH
            }
            onProgress(100)

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                target,
            )
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            ApkInstallResult.OPENED
        } catch (e: Throwable) {
            android.util.Log.w("AirControl", "更新 APK 下载/安装失败", e)
            ApkInstallResult.FAILED
        }
    }


/** 取已安装包 / APK 文件的第一个签名证书的 SHA-256（小写十六进制）。 */
private fun signerDigest(context: android.content.Context, packageNameOrPath: String): String? {
    val pm = context.packageManager
    return runCatching {
        val signatures: List<android.content.pm.Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = if (packageNameOrPath.endsWith(".apk")) {
                pm.getPackageArchiveInfo(packageNameOrPath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                pm.getPackageInfo(packageNameOrPath, PackageManager.GET_SIGNING_CERTIFICATES)
            } ?: return null
            info.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            val info = if (packageNameOrPath.endsWith(".apk")) {
                pm.getPackageArchiveInfo(packageNameOrPath, PackageManager.GET_SIGNATURES)
            } else {
                pm.getPackageInfo(packageNameOrPath, PackageManager.GET_SIGNATURES)
            } ?: return null
            @Suppress("DEPRECATION")
            info.signatures?.toList().orEmpty()
        }
        val sig = signatures.firstOrNull() ?: return null
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
        d.joinToString("") { "%02x".format(it) }
    }.getOrNull()
}


/** Android 8+ 的"未知应用"开关；低版本没有这个概念，视为允许。 */
actual fun canInstallApk(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
    val context = AirAndroidContext.require() ?: return false
    return runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
}

actual fun openUnknownSourcesSettings() {
    val context = AirAndroidContext.require() ?: return
    UpdateRetry.begin()
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
