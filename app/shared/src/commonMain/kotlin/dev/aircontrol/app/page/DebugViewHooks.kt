package dev.aircontrol.app.page

/**
 * **只给 debug 构建的 UI 测试入口**（release 不会设置它）。
 *
 * 为什么需要：模拟器上点顶栏「控制」/「屏幕」时，命中区在键盘、终端视图和
 * 面板状态之间来回变，自动化坐标经常点空；验「屏幕键盘 → 宿主」就会卡在
 * 打开视图这一步。这里用 Intent extra 一次性把页面置到目标视图/面板，
 * 之后的输入仍然走真实的 UI 与 WebSocket，不绕过被测链路。
 *
 * 设置方见 `KuiklyRenderActivity`（只在 `BuildConfig.DEBUG` 时读 extra）。
 */
object DebugViewHooks {
    /** `"screen"` / `"transcript"`；null = 不干预。 */
    var initialView: String? = null

    /** 启动时直接展开控制面板。 */
    var openControls: Boolean = false
}
