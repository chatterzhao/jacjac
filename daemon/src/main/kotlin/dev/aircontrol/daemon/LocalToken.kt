package dev.aircontrol.daemon

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom

/**
 * **本地控制令牌** ✓✓（2026-09-25 加）。
 *
 * ## 它防什么
 *
 * Server服务端要开一个"改连接码"的本地入口 ✓（给同机的Server服务端窗口用 ✓，见 `Main.handleLocalCode` ✓）。
 * 但Server服务端本身是**监听局域网**的 ✓（手机要连 ✓）—— 光靠"只认环回地址"不够 ✗：
 * **本机上别的用户**也能连 `127.0.0.1` ✓。所以再加一道**只有同一用户读得到**的令牌 ✓。
 *
 * ## 怎么发
 *
 * 生成一串随机十六进制 ✓，写到实例目录下的 `local-token` ✓，权限 **600** ✓
 *（和 `connect.txt` 一个路子 ✓ —— 见 `ConnectCardFile` ✓）。
 * 窗口读它 ✓，请求时放在 `X-AirControl-Local` 头里 ✓。
 *
 * ⚠️ **不落日志** ✓：这东西等于一把钥匙 ✓，打印出来就没意义了 ✓。
 */
object LocalToken {

    const val FILE_NAME: String = "local-token"

    private val rng = SecureRandom()

    /** 读已存的 ✓；没有就生成一个并**按 600 落盘** ✓。 */
    fun ensure(home: Path): String {
        val file = home.resolve(FILE_NAME)
        val existing = runCatching { Files.readString(file).trim() }.getOrNull()
        if (!existing.isNullOrBlank()) return existing
        val fresh = buildString { repeat(32) { append("0123456789abcdef"[rng.nextInt(16)]) } }
        runCatching {
            Files.createDirectories(home)
            Files.writeString(file, fresh)
            // 600 ✓：只有自己能读 ✓（Windows 上拿不到 POSIX 权限会抛 ✓ → 那一层包住 ✓）
            runCatching {
                Files.setPosixFilePermissions(
                    file,
                    PosixFilePermissions.fromString("rw-------"),
                )
            }
        }
        return fresh
    }
}
