package dev.aircontrol.daemon

import java.nio.file.Path

/**
 * **连接码是"临时码还是永久码"** ✓✓（2026-09-25 加，用户要求 ✓）。
 *
 * ## 用户要的是什么（他的原话 ✓）
 *
 * "Server服务端只有临时码 ✓，没有生成永久码 ✗，而且交互不对 ✓ —— 连接码应该是一个**圆圈那种二选一** ✓，
 *  **默认选中临时码** ✓，显示码 ✓，后面还有给**刷新按钮** ✓，提示**刷新后之前连接将失效** ✓。
 *  勾选永久码 → **临时码也灰色，提示失效** ✓；从永久码勾选临时码 → **永久码也灰色，提示失效** ✓；
 *  **下次再选中就重新生成** ✓。"
 *
 * ## 为什么单独一个类
 *
 * 另一半（`PermCode` 的生成/作废 ✓、`PinCode.refresh()` ✓）**早就有了** ✓ ——
 * 缺的是"**两者互斥**"这条规则 ✗：认证那边现在是
 * `devices.verify(...) || perm.verify(pin)` 再 `pin.verify(...)` ✓，
 * 也就是**两个码各自独立、都能用** ✓，根本没有"二选一"这回事 ✓。
 *
 * 这条规则如果内联在窗口的按钮回调里 ✗ → **测不了** ✓（要起 Swing 才碰得到 ✓），
 * 而它恰恰是"用户以为失效了、其实还能连"✗ 这类安全问题的高发地 ✓。
 * 所以抽出来 ✓：`CodeSource` 注入 ✓ → 状态机**纯逻辑、可单测** ✓。
 */
enum class CodeMode {
    /** 临时码：默认 ✓，3 分钟过期、用一次作废 ✓（`PinCode` ✓）。 */
    TEMP,

    /** 永久码：存哈希、长期有效 ✓（`PermCode` ✓）。 */
    PERM,
}

/**
 * 两个码各自的"**生成一个** / **作废**" ✓ —— 抽成接口只为一件事：**让状态机能测** ✓。
 *
 * ⚠️ 注意"作废临时码"是怎么实现的 ✓：`PinCode` 没有"清空"这个动作 ✓ ——
 * 它是"**换一个新的**，旧的立刻作废" ✓（见 `PinCode.refresh()` 的注释 ✓）。
 * 效果一样 ✓（旧码连不上了 ✓），而且更符合它原本的语义 ✓。
 */
interface CodeSource {
    /** 生成一个新的临时码 ✓（旧的**立刻作废** ✓）。 */
    fun newTemp(): String

    /** 生成一个新的永久码 ✓（旧的**立刻作废** ✓）。 */
    fun newPerm(): String

    /**
     * **只读**当前那个临时码 ✓✓（2026-09-29 §395 加 ✓）。
     *
     * 为什么必须问源头、不能缓存 ✗：`pin` **自己也会转** ✓（3 分钟到期 `refreshIfExpired` ✓、
     * "用过即废" `verify()` ✓）—— 缓存过一份明文就会**漂移** ✗ ⇒ 界面显示的码认证不认 ✗✓
     *（实测：读它自己报的码、6 秒内去连 ⇒ `码不对` ✓）。
     */
    fun peekTemp(): String

    /** 把永久码**删掉** ✓（从此不再接受它 ✓）—— "临时码生效"时用 ✓。 */
    fun dropPerm()
}

/** 接到真东西上 ✓（窗口与Server服务端用这个 ✓）。 */
class DaemonCodeSource(private val pin: PinCode, private val perm: PermCode) : CodeSource {
    override fun newTemp(): String = pin.refresh()
    // ⚠️ **只读**：`pin.code` 不转 ✓（转的那条路是 `newTemp` ✓）
    override fun peekTemp(): String = pin.code
    override fun newPerm(): String = perm.rotate()
    override fun dropPerm() = perm.clear()
}

/**
 * **二选一**这条规则本身 ✓✓。
 *
 * 语义（对着用户那几句话逐条实现 ✓）：
 * - 一开始是 [CodeMode.TEMP] ✓（"默认选中临时码" ✓）
 * - [switchTo]：**生成新的那个** ✓ + **作废另一个** ✓（两个方向都真的作废 ✓，不只是置灰 ✓）
 * - [refresh]：重新生成**当前**选中的那个 ✓（"刷新后之前连接将失效" ✓）
 * - 每次切换**都重新生成** ✓（"下次再选中就重新生成" ✓）—— 不是提前备好一个放着 ✓
 *
 * ⚠️ **"失效"必须是真失效** ✓：用户看到的是"灰色 + 提示失效" ✓，但如果旧码其实还能连 ✗，
 * 那就是**安全问题** ✓，不是 UI 问题 ✓ —— 所以测试里专门有一条用**真的** `PinCode`/`PermCode`
 * 去 `verify()` 旧码，断言它连不上 ✓✓。
 */
class ConnectCode(
    private val source: CodeSource,
    initialMode: CodeMode = CodeMode.TEMP,
) {

    // ⚠️⚠️ **初值不能无脑写 `TEMP`** ✗✗（2026-09-26 修 ✓）：
    // `DaemonCodeSource.newTemp()` 取的是 **`pin.refresh()`** ✓ ——
    // 也就是说：**用 `--pin` 启动时，"临时码"就是这个固定码本身** ✗。
    // 而鉴权层看的是 `PinCode.isFixed`（`--pin` 在 ⇒ 永久 ✓、直接放行 ✓、永不过期 ✓）。
    // 两处不一致的后果是**用户会被界面误导** ✗：明明给的是永久码 ✓，
    // 界面却写着「临时码：3 分钟过期、用一次就作废」✗（我为此追了十几轮 ✓）。
    // ⇒ 初值跟着 `pin.isFixed` 走 ✓（见 `Main.kt` 的装配处 ✓）。
    var mode: CodeMode = initialMode
        private set

    /**
     * 当前该显示的那个码 ✓ —— **每次读都问源头** ✓✓（2026-09-29 §395 修 ✓）。
     *
     * ⚠️ 以前是**缓存字段** ✗：`pin` 自己转（到期/用过即废 ✓）时没人通知它 ✗ ⇒ 界面显示旧码 ✗
     * ⇒ 用户照着抄、怎么都连不上 ✓✓。永久码那一支仍然用 `permPlain` ✓
     *（`PermCode` 只存哈希、读不回明文 ✓，而它的轮换**只经过本类** ✓，不会漂移 ✓）。
     */
    val current: String
        get() = when (mode) {
            CodeMode.TEMP -> source.peekTemp()
            CodeMode.PERM -> permPlain ?: source.peekTemp()
        }

    /** **临时码的明文** ✓ —— 同上，**实时问源头** ✓（界面上两个码都要显示 ✓）。 */
    val tempPlain: String get() = source.peekTemp()

    /**
     * **永久码的明文** —— 只在**刚生成那一刻**有 ✓✓（`PermCode` 只存哈希 ✓，
     * 重启之后明文就找不回来了 ✓）。null = 现在没有明文可显示 ✓
     *（界面要**如实说"已设置"** ✓，绝不编一个出来 ✗）。
     */
    var permPlain: String? = null
        private set

    /** 有没有设过永久码 ✓（决定界面上写"已设置"还是"未设置" ✓）。 */
    var permSet: Boolean = false
        private set

    init {
        // 启动就换一个新临时码（行为与从前一致 ✓）；明文不缓存 ✓ —— 要显示时现问 ✓
        source.newTemp()
    }

    /** 切到某个模式 ✓：**生成新的 + 作废另一个** ✓（同一个模式再切一次也会重新生成 ✓）。 */
    fun switchTo(next: CodeMode): String {
        mode = next
        when (next) {
            CodeMode.TEMP -> {
                // 永久码**删掉** ✓（不是留着不用 ✓ —— 留着就是个"以为失效了其实还能连"的坑 ✗）
                source.dropPerm()
                permPlain = null
                permSet = false
                source.newTemp()
            }
            CodeMode.PERM -> {
                // 临时码：换一个新的 ✓（旧的立刻作废 ✓，见 CodeSource 的注释 ✓）
                permPlain = source.newPerm()
                permSet = true
                source.newTemp()
            }
        }
        return current
    }

    /** 「刷新」按钮 ✓：只重新生成**当前**这个 ✓，不动另一个 ✓。 */
    fun refresh(): String {
        when (mode) {
            CodeMode.TEMP -> source.newTemp()
            CodeMode.PERM -> source.newPerm().also { permPlain = it; permSet = true }
        }
        return current
    }

    /** 给界面用的一句话 ✓（"现在用的是哪种码 ✓、刷新会怎样 ✓"）。 */
    fun hint(): String = when (mode) {
        CodeMode.TEMP -> "临时码：3 分钟过期、用一次就作废 ✓（刷新会立刻作废现在这个 ✓）"
        CodeMode.PERM -> "永久码：长期有效、存的是哈希 ✓（勾回临时码会**删除**它 ✓）"
    }

    companion object {
        /** 按 home 建一个真实的 ✓（窗口与Server服务端用这个 ✓）。 */
        fun real(home: Path, pin: PinCode): ConnectCode =
            ConnectCode(DaemonCodeSource(pin, PermCode(home)))
    }
}
