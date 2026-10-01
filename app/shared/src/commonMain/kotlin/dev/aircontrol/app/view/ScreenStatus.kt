package dev.aircontrol.app.view

/**
 * 屏幕流状态那一行字（心跳带回来的 ✓）。
 *
 * ## 为什么要给用户看这行
 *
 * 自适应帧率是**Server服务端自己**做的决定 ✓ —— 不做声的话，用户只会觉得"画面怎么变卡了" ✗，
 * 甚至以为 App 坏了 ✗。**"我们做了什么"必须让用户看得见** ✓。
 *
 * 返回空串 = 没在看屏幕 ✓（界面据此不显示这一行，而不是显示"0fps" ✗）。
 *
 * 判据：`ScreenStatusTextTest` ✓（纯函数 ✓）。
 */
fun screenStatusText(
    fps: Int,
    quality: String,
    sendMs: Int,
    /**
     * **用户选的那一档叫什么** ✓✓（2026-10-01 加 ✓ —— 修一个真 bug ✓）。
     *
     * ⚠️ **为什么不能只看 [quality]** ✗✓：`quality` 是**服务端实际在用的 q** ✓，
     * 而**「省流」和「流畅」发的都是 `q=low`** ✓ ⇒ 两档在那一行里**长得一模一样** ✗✓ ——
     * **实测**：切到「流畅」，顶栏却写「省流…」✓ ⇒ **用户会以为点错了** ✗。
     *
     * ⇒ **档位名从这一侧来** ✓（只有客户端知道用户点了哪个 ✓），
     * **[quality] 留着判"是不是被服务端自动降了"** ✓（**那件事只有服务端知道** ✓）。
     *
     * 传 `null` = 不知道档位 ✓（老调用方 ✓）⇒ 退回按 [quality] 猜 ✓（**行为与加它之前一致** ✓）。
     */
    levelLabel: String? = null,
): String {
    if (fps <= 0) return ""
    val q = levelLabel ?: when (quality) {
        "low" -> "省流量画质"
        "high" -> "高画质"
        else -> "标准画质"
    }
    // 什么时候说"网慢"：发包耗时占掉一帧预算的一大半（与Server服务端判"慢"同一口径 ✓，
    // 也是 60% ✓）—— 不按时说，免得用户以为是网络问题 ✗
    val budget = if (fps > 0) 1000 / fps else 0
    val slow = budget in 1..Int.MAX_VALUE && sendMs * 100 >= budget * 60
    return if (slow) {
        "画面 ${fps}fps · $q（网慢，Server服务端自动降的）"
    } else {
        "画面 ${fps}fps · $q"
    }
}
