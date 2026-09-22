package dev.aircontrol.daemon

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * **永久连接码**：6 位**混合字符**，除非用户主动删除，否则一直有效。
 *
 * ## 为什么要它
 *
 * 临时码（[PinCode]：4 位、3 分钟、用一次就换）对**陌生的一次性连接**是对的，
 * 但对**你自己的手机**太折腾——实测这轮开发里，我因为"码过期了"来回跑了五六趟。
 *
 * 永久码解决的是这个：你的手机存一次，以后一直能用。
 *
 * ## 为什么是混合字符，不是纯数字
 *
 * 第一版做成了 **6 位纯数字 = 10^6 = 100 万种**——这个空间太小，
 * 局域网里每秒能试几千次，**几小时就撞开**。当时我的应对是加限速，
 * 但那是**把成本抬上去，不是把空间做大** ✗
 *
 * 正确的做法是**两边都做**：
 *
 * | 字母表 | 空间 | 相对纯数字 |
 * |---|---|---|
 * | 10 位数字 | 10^6 = 100 万 | 1× |
 * | 60 个字符（大小写+数字+符号） | 60^6 ≈ **466 亿** | **4.6 万倍** |
 *
 * 现在用的是 60 个字符：大小写字母 + 数字 + 少量符号，
 * **去掉了容易看错的**（`0`/`O`、`1`/`l`/`I`）——码是要**肉眼抄**的，
 * 认错一个字符等于连不上。
 *
 * 熵做大之后，[AuthThrottle] 从"唯一防线"退化成**纵深防御** ✓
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
        // ⚠️ **必须校验形状**，不能"文件里有东西就当哈希用"。
        //
        // 以前只判非空：一次写坏（进程被杀、磁盘满）留下的半截内容也会被当成哈希，
        // 而 verify() 要求长度一致 —— 于是**存着一个永远对不上的码**，
        // `exists` 仍是 true，横幅显示"已生成过"而不是重新生成，
        // 用户被卡在一个没有出口的状态里。
        if (!existing.isNullOrBlank() && looksLikeHash(existing)) {
            hash = existing
            // 明文不可恢复（这正是哈希的意义）——所以重启后**不再显示**永久码，
            // 只告诉用户"已有一个，忘了就删掉重生成"。
            display = ""
            return
        }
        if (!existing.isNullOrBlank()) {
            System.err.println("[daemon] 永久码文件内容不完整，已重新生成一个（用新横幅上那个）")
        }
        generate()
    }

    /** SHA-256 的 Base64URL（无 padding）= 32 字节 -> 43 字符。 */
    private fun looksLikeHash(s: String): Boolean =
        s.length == 43 && s.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    /** 生成一个新的永久码，覆盖旧的。 */
    fun generate(): String {
        val code = buildString {
            repeat(LENGTH) { append(ALPHABET[rng.nextInt(ALPHABET.length)]) }
        }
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

    /**
     * 用一个**指定的**码，而不是随机生成。
     *
     * 为什么需要它：随机生成时只有控制台那一瞬间会显示明文，
     * 之后只剩下哈希 —— **想给多台机器配同一个已知的码，或者把它记进密码管理器，
     * 就必须能自己指定**。
     */
    fun set(code: String): String {
        val normalized = code.trim()
        require(normalized.length == LENGTH) {
            "永久码必须是 $LENGTH 位（你给了 ${normalized.length} 位）"
        }
        require(normalized.all { it in ALPHABET }) {
            "永久码只允许这些字符：$ALPHABET"
        }
        hash = sha256(normalized)
        display = normalized
        writeSecurely(hash)
        return normalized
    }

    /** 删掉永久码（从此不再接受它）。**已配对的设备不受影响**——它们用设备令牌。 */
    fun clear() {
        hash = ""
        display = ""
        runCatching { file.toFile().delete() }
    }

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
            // ⚠️ **先写临时文件再原子替换**，不要就地截断重写。
            //
            // 就地写在进程被杀/磁盘满时会留下**半截文件**，而它是永久码的唯一副本：
            // 下次启动读到残缺内容，要么当成有效哈希（永远对不上），要么重新生成
            // （用户手里的旧码悄悄失效）。原子替换保证磁盘上要么是旧的、要么是新的。
            val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
            Files.writeString(tmp, content + "\n")
            runCatching {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"))
            }
            Files.move(
                tmp,
                file,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        }.onFailure {
            // 以前这里是**完全静默**的：写失败了，横幅照样显示新码，而磁盘上什么都没有。
            System.err.println("[daemon] 永久码落盘失败：$it")
        }
    }

    companion object {
        /** 码长。6 位足够——只要字母表够大。 */
        const val LENGTH = 6

        /**
         * 字母表：**60 个字符**（去掉了 0/O、1/l/I 这类看着像的）。
         *
         * - 大小写字母 + 数字 + 少量符号（用户明确要的"数字字母符号大小写"）
         * - **去掉 `0`/`O`/`o` 和 `1`/`l`/`I`**：码是要肉眼抄到手机上的，
         *   认错一个字符就等于连不上，而这类错误在等宽/非等宽字体下都常见
         * - **符号只留 `-_.@`**：这三个在 URL 和 shell 里都是安全的。
         *
         *   ⚠️ 一开始放了 `!` 和 `#`，**实测生成的第一个码就是 `y#vj!!`** ——
         *   而 `#` 是 URL 的片段分隔符、`!` 在 shell 里是历史展开：
         *   这种码**根本没法通过连接串传过去**（`...#pin=y#vj!!` 会被截断）。
         *   密码学上没问题，工程上直接不能用。
         *
         * ⚠️ 由此得到一个必须传达给用户的约束：**码区分大小写**。
         * 手机输入法默认首字母大写、还可能自动纠正——所以界面上必须写明。
         */
        const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789-_.@"

        /** 空间大小，由字母表长度算出（60^6 ≈ 466 亿）。 */
        val SPACE: Long = run {
            var v = 1L
            repeat(LENGTH) { v *= ALPHABET.length }
            v
        }
    }
}
