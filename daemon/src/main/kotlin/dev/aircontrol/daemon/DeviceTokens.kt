package dev.aircontrol.daemon

import java.io.File
import java.io.FileOutputStream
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
            InstanceHome.file("devices.tsv")

        private val random = SecureRandom()

        /** SHA-256 的 Base64URL（无 padding）长度：32 字节 -> 43 字符。 */
        const val TOKEN_HASH_LENGTH = 43

        /** 设备名/标识的长度上限：超出的一律截断，避免有人拿超长字段撑爆文件。 */
        const val MAX_FIELD_LENGTH = 128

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
                if (parts.size != 4) return@forEach // 脏行跳过，不因为一条坏数据丢掉整份
                val id = parts[0]
                val tokenHash = parts[1]
                // ⚠️ **必须校验字段形状，不能只看分了几段。**
                //
                // 以前只判 `size < 4`：`clientName` 里带一个换行，落盘时就多出一整条
                // 记录（persist 不转义），刷新后这条**凭空出现的设备**会被当成正常记录，
                // 而 tokenHash 是无盐 SHA-256、攻击者可以自己算 —— 于是走 byToken 那条
                // 路**直接跳过配对审批门**，而且 revoke() 只重写内存映射，重启就复活。
                // 这就是绕过审批门的第二条路（第一条是空 deviceId，已修）。
                if (id.isBlank() || tokenHash.length != TOKEN_HASH_LENGTH) return@forEach
                if (!tokenHash.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return@forEach
                val pairedAt = parts[3].toLongOrNull() ?: return@forEach
                devices[id] = Device(id, tokenHash, parts[2], pairedAt)
            }
        }
    }

    /**
     * 落盘必须**原子**：写临时文件 → fsync → rename。
     *
     * 为什么不能 `file.writeText`：`pair()` 可能被两条 WS 同时调用（主控 + 终端/屏幕），
     * 而它既改内存映射又写文件。两个线程交错时，文件里可能留下**上一枚**令牌的哈希，
     * 内存里却是新的 ⇒ 下次启动加载到旧令牌，App 手里是新令牌 ⇒
     * 重连被当成新设备、又弹一次审批。现场实测正是：
     * `devices.tsv` 是 `J4acc…`、App prefs 是 `kD-eh…`、`pending-approval` 里还躺着这台机器。
     *
     * 调用方已经用 `@Synchronized` 串行化了；这里再保证"要么旧文件、要么完整新文件"，
     * 不会出现写了一半被 kill 的情况。
     */
    private fun persist() {
        runCatching {
            file.parentFile?.mkdirs()
            val text = devices.values.joinToString("\n") {
                listOf(
                    sanitize(it.deviceId),
                    it.tokenHash,
                    sanitize(it.name),
                    it.pairedAt.toString(),
                ).joinToString("\t")
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray())
                out.fd.sync()
            }
            tmp.setReadable(false, false)
            tmp.setReadable(true, true)
            if (!tmp.renameTo(file)) {
                // 少数文件系统 rename 会失败；退回直接写，但至少内容完整
                file.writeText(text)
                tmp.delete()
            }
            // 只有本人能读——它是长期通行证的哈希
            file.setReadable(false, false)
            file.setReadable(true, true)
        }
    }

    /**
     * 去掉会破坏行/列结构、或能污染终端显示的字符。
     *
     * 这两类字符都有实际后果，不是洁癖：
     *   - `\t`/`\n`/`\r` 会伪造出额外记录（见 [load]）；
     *   - ESC 等控制字符会让 `clientName` 在**审批提示**里重绘那一行，
     *     而那一行正是操作员按下 y 的唯一依据。
     *
     * ⚠️ 不只用于落盘：调用方在把Client客户端提供的文本**打印到终端**之前
     * 也必须过一遍（否则审批提示可以被 ESC 序列重画）。
     */
    fun sanitizeClientText(raw: String): String =
        raw.filterNot { it == '\t' || it == '\n' || it == '\r' || it.isISOControl() }
            .take(MAX_FIELD_LENGTH)

    private fun sanitize(raw: String): String = sanitizeClientText(raw)

    val all: List<Device>
        @Synchronized get() = devices.values.toList()

    @Synchronized fun find(deviceId: String): Device? = devices[deviceId]

    /**
     * 校验「这台设备 + 这个令牌」。
     *
     * 定长比较：普通的 `==` 在第一个不同的字节处短路，理论上能被逐位试出来。
     */
    @Synchronized fun verify(deviceId: String, token: String): Boolean {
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
    @Synchronized fun pair(deviceId: String, name: String, now: Long = System.currentTimeMillis()): String {
        val token = newToken()
        devices[deviceId] = Device(deviceId, hash(token), name, now)
        persist()
        return token
    }

    /**
     * **只在设备还没配对时发令牌**（用于 `/ws` 的首次配对）。
     *
     * 为什么不能每次都 `pair()`：App 首次连接可能同时开两条 `/ws`
     *（页面重建 / 重复 addDevice），两条都带连接码、都获批 ⇒ 两次 `pair()`
     * 各发一枚新令牌，App 只保存其中一条，服务端保留最后一条 ⇒
     * **重启后 App 的令牌和 devices.tsv 对不上，又弹一次审批**。
     *
     * 已有记录 ⇒ 返回 null（不轮换、不再发 Paired）；App 手里应当已有
     * 第一枚令牌。真正要换令牌时走显式撤销/重新授权。
     */
    @Synchronized fun pairIfNew(deviceId: String, name: String, now: Long = System.currentTimeMillis()): String? {
        if (deviceId.isBlank()) return null
        if (devices.containsKey(deviceId)) return null
        return pair(deviceId, name, now)
    }

    /** 撤销一台设备（手工断开时调用）。返回是否确实撤销了。 */
    @Synchronized fun revoke(deviceId: String): Boolean {
        val removed = devices.remove(deviceId) != null
        if (removed) persist()
        return removed
    }

    @Synchronized fun revokeAll() {
        devices.clear()
        persist()
    }
}
