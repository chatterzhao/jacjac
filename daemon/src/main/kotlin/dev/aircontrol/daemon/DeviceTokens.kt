package dev.aircontrol.daemon

import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * 已授权设备的令牌。
 *
 * ## 为什么需要它（而不是每次都输连接码）
 *
 * 4 位连接码只有 1 万种可能——**它只适合"首次配对"这一次**，
 * 当长期凭证等于没设防。而现实中手机会因为网络抖动反复重连，
 * 每次都让用户跑回电脑前看一眼新码，那是没法用的。
 *
 * 行业里都是这个结构（Chrome 远程桌面「配对」、SSH 的密钥认证、
 * AnyDesk/TeamViewer 的授权设备）：**首次用短码换一个长令牌，之后用令牌**。
 *   - 连接码：短、限时、一次性 → 只用来配对
 *   - 令牌：长随机（不可枚举）、可撤销 → 用来日常重连
 *
 * ## 令牌是**绑定设备**的
 *
 * 每条记录是 `deviceId → token`。令牌不能跨设备用——换台手机就得重新配对。
 *
 * ## 明文存还是哈希存
 *
 * 存**哈希**。令牌等价于密码，而这个文件就在用户机器上；
 * 存明文的话，任何能读到文件的东西（备份、同步、别的程序）都拿到了长期通行证。
 * 校验时对候选值求同样的哈希再比——反正令牌是我们自己生成的高熵随机串，
 * 不需要加盐抗彩虹表（那套是防"人选的低熵密码"的）。
 */
class DeviceTokens(
    private val file: File = defaultFile(),
) {
    companion object {
        fun defaultFile(): File =
            File(System.getProperty("user.home"), ".aircontrol/devices.tsv")

        private val random = SecureRandom()

        /** 生成一个 32 字节的令牌（Base64 URL 安全，无 `+/=` 便于放 URL 和日志）。 */
        fun newToken(): String {
            val bytes = ByteArray(32)
            random.nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        private fun hash(token: String): String {
            val d = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())
            return Base64.getUrlEncoder().withoutPadding().encodeToString(d)
        }
    }

    data class Device(
        val deviceId: String,
        /** 存的是哈希，不是令牌本身。 */
        val tokenHash: String,
        val name: String,
        val pairedAt: Long,
    )

    private val devices = LinkedHashMap<String, Device>()

    init {
        load()
    }

    private fun load() {
        if (!file.isFile) return
        runCatching {
            file.readLines().forEach { line ->
                val parts = line.split('\t')
                if (parts.size < 4) return@forEach // 脏行跳过，不因为一条坏数据丢掉整份
                devices[parts[0]] = Device(parts[0], parts[1], parts[2], parts[3].toLongOrNull() ?: 0L)
            }
        }
    }

    private fun persist() {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(
                devices.values.joinToString("\n") {
                    listOf(it.deviceId, it.tokenHash, it.name, it.pairedAt.toString()).joinToString("\t")
                },
            )
            // 只有本人能读——它是长期通行证的哈希
            file.setReadable(false, false)
            file.setReadable(true, true)
        }
    }

    val all: List<Device> get() = devices.values.toList()

    fun find(deviceId: String): Device? = devices[deviceId]

    /**
     * 校验「这台设备 + 这个令牌」。
     *
     * 定长比较：普通的 `==` 在第一个不同的字节处短路，理论上能被逐位试出来。
     */
    fun verify(deviceId: String, token: String): Boolean {
        if (deviceId.isBlank() || token.isBlank()) return false
        val dev = devices[deviceId] ?: return false
        val a = dev.tokenHash.toByteArray()
        val b = hash(token).toByteArray()
        return a.size == b.size && MessageDigest.isEqual(a, b)
    }

    /**
     * 配对一台设备（首次用连接码成功后调用）。
     *
     * **同一台设备重复配对会换一个新令牌**——旧的自然失效。
     * 这正好也是"撤销并重新授权"的语义。
     */
    fun pair(deviceId: String, name: String, now: Long = System.currentTimeMillis()): String {
        val token = newToken()
        devices[deviceId] = Device(deviceId, hash(token), name, now)
        persist()
        return token
    }

    /** 撤销一台设备（手工断开时调用）。返回是否确实撤销了。 */
    fun revoke(deviceId: String): Boolean {
        val removed = devices.remove(deviceId) != null
        if (removed) persist()
        return removed
    }

    fun revokeAll() {
        devices.clear()
        persist()
    }
}
