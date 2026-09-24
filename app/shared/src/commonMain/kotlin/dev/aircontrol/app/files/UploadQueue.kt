package dev.aircontrol.app.files

/**
 * 上传队列：**一次选多个，一个一个传** ✓。
 *
 * ## 为什么不做并发
 *
 * 全部并发会把同一条 WebSocket 占满 ✗ —— 而心跳、屏幕帧、审批都挤在那条连接上 ✓
 *（项目里反复强调的"长帧阻塞" ✓）。所以串行 ✓，而且顺序就是用户选的顺序 ✓。
 *
 * ## 为什么抽成纯类
 *
 * "第几个 / 一共几个"和"传完一个接着下一个"是**用户看得见的承诺** ✓：
 * 少传一个而界面上说"都传好了" ✗，比传失败还糟 ✓。抽出来就能单测 ✓（见 `UploadQueueTest` ✓）。
 *
 * ⚠️ **一个失败不该把后面几个全丢掉** ✗ —— 用户选了 5 张，第 2 张读不到（权限/太大 ✓），
 * 另外 4 张照样该传 ✓。
 */
class UploadQueue(files: List<Pair<String, ByteArray>>) {

    private val items = files.toList()
    private var index = 0

    /** 一共几个（0 = 用户取消了 ✓）。 */
    val total: Int get() = items.size

    /** 已经交出去几个。 */
    val done: Int get() = index

    /** 还有没有下一个 ✓。 */
    val hasNext: Boolean get() = index < items.size

    /** 一次多选时才需要显示"第几个" ✓（只选一个就别啰嗦 ✗）。 */
    val showsProgress: Boolean get() = items.size > 1

    /** 取下一个 ✓（没有就返回 null ✓）；序号从 1 开始 ✓（"第 1/3 个" ✓）。 */
    fun next(): Item? {
        if (!hasNext) return null
        val f = items[index]
        index++
        return Item(name = f.first, bytes = f.second, seq = index, total = items.size)
    }

    data class Item(val name: String, val bytes: ByteArray, val seq: Int, val total: Int) {
        /** 提示里那句"（第 2/3 个）" ✓（单选时是空串 ✓）。 */
        val progressLabel: String get() = if (total > 1) "（第 $seq/$total 个）" else ""

        // data class + ByteArray：equals/hashCode 要自己写 ✓（否则比的是引用 ✓，测试会莫名其妙地过/不过）
        override fun equals(other: Any?): Boolean =
            other is Item && name == other.name && seq == other.seq && total == other.total &&
                bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = name.hashCode() * 31 + seq * 31 + total + bytes.contentHashCode()
    }
}
