package dev.aircontrol.daemon

/**
 * 这个进程**总共**搬了多少字节。
 *
 * ## 为什么要有它（"看不见"这条主线的另一半）
 *
 * 这个产品最痛的是"看不见"。成本那条已经在结构化会话里做了（`usage_update`）；
 * 而**流量**是完全另一回事：屏幕通道每分钟能推几兆，用户在外面用流量时
 * **根本不知道自己在花多少** —— 而这恰恰是他最需要知道、也最容易失控的一件事。
 *
 * ## 口径说清楚（免得数字被误读）
 *
 * - [upBytes]：手机 → Server服务端（按键、控制指令、提示词）
 * - [downBytes]：Server服务端 → 手机（终端输出、状态推送、**屏幕帧**）
 * - [screenBytes]：上面 down 里**屏幕帧**占的部分 —— 通常是大头，
 *   所以单独列出来。这样"流量为什么这么大"这个问题有答案（多半是屏幕流）。
 *
 * 只统计 **WebSocket 帧的载荷**，不含 TLS/HTTP 头 —— 所以它是"搬了多少内容"，
 * 不是"网卡上跑了多少"。这个差别要说清楚，否则用户拿去对运营商账单会对不上。
 */
object TrafficMeter {

    @Volatile
    var upBytes: Long = 0L
        private set

    @Volatile
    var downBytes: Long = 0L
        private set

    @Volatile
    var screenBytes: Long = 0L
        private set

    fun addUp(n: Int) {
        if (n > 0) upBytes += n
    }

    fun addDown(n: Int) {
        if (n > 0) downBytes += n
    }

    /** 屏幕帧：**同时计入** down，因为它确实占了带宽。 */
    fun addScreen(n: Int) {
        if (n > 0) {
            screenBytes += n
            downBytes += n
        }
    }
}

/** 给人看的大小：`1.2M` / `345K` / `78`。 */
fun humanBytes(n: Long): String = when {
    n >= 1024L * 1024 * 1024 -> "%.1fG".format(n / 1024.0 / 1024 / 1024)
    n >= 1024L * 1024 -> "%.1fM".format(n / 1024.0 / 1024)
    n >= 1024 -> "%.0fK".format(n / 1024.0)
    else -> "$n"
}
