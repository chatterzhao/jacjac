package dev.aircontrol.app.view

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.views.View

/**
 * 会话状态点。
 *
 * 设计参考 DeepSeek Harness web 的侧边栏状态点（`ui-primitives/StateDot`），
 * 因为它把「一眼看出哪条在等人」这件事解决得很好。照抄的是**状态模型**，
 * 实现是按我们自己的代码写的——纯 Kuikly DSL，跨平台一份。
 *
 * | 状态 | 颜色 | 含义 |
 * |---|---|---|
 * | [WARNING] | 黄 | **有人在等你**（待批准 / 待回答） |
 * | [ONGOING] | 蓝 | 正在跑 |
 * | [DONE] | 绿 | 跑完了，你还没看过 |
 * | [ERROR] | 红 | 出错了 |
 * | [IDLE] | 灰 | 没有活动 |
 *
 * 两条刻意保留的设计：
 *
 * 1. **待交互的优先级高于运行中**——「在跑」不稀奇，「卡住等你」才要紧。
 *    见 [statusOf] 的判定顺序。
 * 2. **同色双层**：外层 15% 透明度的光晕 + 内层 60% 大小的实心核。
 *    比单色圆点更容易在密集列表里被扫到。参考实现用 CSS `::before` 做，
 *    Kuikly 没有伪元素，这里改用**嵌套 View + 带 alpha 的颜色**——
 *    注意**不能用 `opacity()` 包外层**，那会把内层一起变淡（透明度会继承）。
 */
enum class DotState { IDLE, ONGOING, DONE, WARNING, ERROR }

/** 状态对应的实心色。 */
private fun DotState.solid(): Long = when (this) {
    DotState.DONE -> 0xFF4CAF50 // 绿：跑完了
    DotState.ONGOING -> 0xFF5B8DEF // 蓝：正在跑
    DotState.WARNING -> 0xFFE0A030 // 黄：在等你
    DotState.ERROR -> 0xFFE05A4F // 红：出错了
    DotState.IDLE -> 0xFF4A5560 // 灰：没活动——**刻意退到后面**，不跟结果色抢眼
}

/** 外圈光晕：同一个色，alpha 压到 15%（0x26）。 */
private fun DotState.halo(): Long = (solid() and 0x00FFFFFFL) or 0x26000000L

/** 状态点的中文名，给无障碍与悬停提示用。 */
fun DotState.label(): String = when (this) {
    DotState.DONE -> "已完成"
    DotState.ONGOING -> "运行中"
    DotState.WARNING -> "等待你处理"
    DotState.ERROR -> "出错"
    DotState.IDLE -> "空闲"
}

/**
 * 画一个状态点。纯布局实现（两个同心圆），没有任何平台 API——iOS / 鸿蒙端同一份代码。
 */
fun ViewContainer<*, *>.StatusDot(state: DotState, size: Float = 10f) {
    View {
        attr {
            size(size, size)
            borderRadius(size / 2f)
            backgroundColor(Color(state.halo()))
            alignItemsCenter()
            justifyContentCenter()
        }
        View {
            attr {
                size(size * 0.6f, size * 0.6f)
                borderRadius(size * 0.3f)
                backgroundColor(Color(state.solid()))
            }
        }
    }
}

/**
 * 一条会话/设备的当前状态。
 *
 * **判定顺序就是优先级**，别调换：
 * 1. 有审批在等 → 黄（最要紧：不点它，那边一直卡着）
 * 2. 没连上 → 灰
 * 3. 智能体在跑 → 蓝
 * 4. 其余 → 灰
 *
 * 参考实现里还有个「跑完了但你没看过」的绿点。我们没有「已读」概念，
 * 所以绿点先不启用——**没有对应语义的状态不该硬造**（造了就是永远绿着，反而没信息量）。
 */
fun statusOf(pendingApproval: Boolean, running: Boolean, connected: Boolean): DotState = when {
    pendingApproval -> DotState.WARNING
    !connected -> DotState.IDLE
    running -> DotState.ONGOING
    else -> DotState.IDLE
}
