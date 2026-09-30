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
fun screenStatusText(fps: Int, quality: String, sendMs: Int): String {
    if (fps <= 0) return ""
    val q = when (quality) {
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
