package dev.aircontrol.daemon

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * **永久连接码**：6 位数字，除非用户主动删除，否则一直有效。
 *
 * ## 为什么要它
 *
 * 临时码（[PinCode]：4 位、3 分钟、用一次就换）对**陌生的一次性连接**是对的，
 * 但对**你自己的手机**太折腾——实测这轮开发里，我因为"码过期了"来回跑了五六趟。
 *
 * 永久码解决的是这个：你的手机存一次，以后一直能用。
 *
 * ## ⚠️ 它为什么危险，以及怎么防
 *
 * **6 位 = 100 万种组合。局域网里每秒能试几千次——不限速的话，
 * 几分钟到几小时就撞开了。** 一个不限速的永久码等于没锁。
 *
 * 所以它**必须**配合 [AuthThrottle]（见那个文件）：连续失败就锁一段时间。
 * 临时码靠"3 分钟换一次 + 用一次即废"自保，永久码没有这个自保能力，
 * 只能靠限速。**两者缺一不可，不要单独使用这个类。**
 *
 * 另外：**设备令牌本来就更好**（32 字节随机、哈希存储、可撤销）。
 * 永久码是给"手输比扫码方便"这个场景的补充，不是替代。
 *
 * ## 存储
 *
 * 只存 **SHA-256 的哈希**（`~/.aircontrol/perm-code.tsv`），不存明文。
 * 文件权限 0600，只有本人能读。
 *
 * 说清楚它的边界：**哈希存储防的是"文件被别的程序读到"，
 * 不防"6 位空间太小被暴力枚举"**——后者只能靠限速。
 * 不要因为看到"SHA-256"就以为它很安全。
 */
class PermCode(private val home: Path) {

    private val file: Path = home.resolve("perm-code.tsv")
    private val rng = SecureRandom()

    /** 当前码的哈希（Base64）。改动只在主线程/单线程路径上，用 @Volatile 足够。 */
    @Volatile
    private var hash: String = ""

    /** 当前明文码，仅用于**启动时打印一次**。不落盘。 */
    @Volatile
    var display: String = ""
        private set

    init {
        load()
    }

    /** 读已存的哈希；没有就生成一个。 */
    private fun load() {
        val existing = runCatching { Files.readString(file).trim() }.getOrNull()
        if (!existing.isNullOrBlank()) {
            hash = existing
            // 明文不可恢复（这正是哈希的意义）——所以重启后**不再显示**永久码，
            // 只告诉用户"已有一个，忘了就删掉重生成"。
            display = ""
            return
        }
        generate()
    }

    /** 生成一个新的永久码，覆盖旧的。 */
    fun generate(): String {
        val code = buildString { repeat(LENGTH) { append(rng.nextInt(10)) } }
        hash = sha256(code)
        display = code
        writeSecurely(hash)
        return code
    }

    /**
     * 删掉永久码并换一个新的——这就是用户说的"除非用户删除"。
     *
     * 换新的而不是留空：留空的话"永久码"这个功能就消失了，
     * 用户还得再找一次开关。**删除的语义是"旧的作废"，不是"功能关掉"。**
     */
    fun rotate(): String = generate()

    /** 有没有配过永久码。 */
    val exists: Boolean get() = hash.isNotBlank()

    /**
     * 校验。常数时间比较，避免按位试探的时序侧信道。
     *
     * 长度先判：不同长度直接返回 false（这点长度信息不算泄漏——
     * 码长本来就是公开的 6 位）。
     */
    fun verify(candidate: String): Boolean {
        if (candidate.length != LENGTH) return false
        val a = sha256(candidate).toByteArray()
        val b = hash.toByteArray()
        return a.size == b.size && MessageDigest.isEqual(a, b)
    }

    private fun sha256(s: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(d)
    }

    private fun writeSecurely(content: String) {
        runCatching {
            Files.createDirectories(home)
            Files.writeString(file, content + "\n")
            runCatching {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
            }
        }
    }

    companion object {
        /** 6 位——用户明确要求的长度。 */
        const val LENGTH = 6
    }
}
