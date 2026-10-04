package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.desktop.ConnectedDevices
import java.nio.file.Path


internal fun DaemonServer.loadOrCreateHookToken(): String {
    // 走 Path API（defaultHome() 返回的就是 Path），权限用 POSIX 模式，
    // 和 PermCode / DeviceTokens 落盘的做法保持一致。
    val path = defaultHome().resolve("hook-token")
    runCatching {
        if (java.nio.file.Files.isRegularFile(path)) {
            val existing = java.nio.file.Files.readString(path).trim()
            if (existing.length >= 32) return existing
        }
    }
    val fresh = ByteArray(32)
        .also { java.security.SecureRandom().nextBytes(it) }
        .let { java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    runCatching {
        java.nio.file.Files.createDirectories(path.parent)
        java.nio.file.Files.writeString(path, fresh)
        // 只有属主可读——这个文件就是钩子桥的凭据
        runCatching {
            java.nio.file.Files.setPosixFilePermissions(
                path,
                java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"),
            )
        }
    }
    return fresh
}


internal fun DaemonServer.writeLiveDevices() {
    runCatching {
        val home = InstanceHome.path()
        val now = System.currentTimeMillis() / 1000
        val list = sessionDevices.entries.mapNotNull { (sess, dev) ->
            // 只写**这条连接还活着**的 ✓（sessionCred 里没有 ⇒ 还没认证完 ⇒ 不算"连着"✓）
            val cred = sessionCred[sess] ?: return@mapNotNull null
            ConnectedDevices.Entry(
                deviceId = dev,
                cred = cred.name,
                atEpochSec = connectedSince[sess] ?: now,
            )
        }
        ConnectedDevices.writeLive(home, list)
    }
}
