import XCTest

/**
 * iOS Client客户端的 **UI 测试** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么需要它
 *
 * 这台机器上**没有 `Simulator.app`** ✗（Xcode 27 里没有，`DeviceHub` 也不出窗口 ✓），
 * 所以"**用鼠标点一下模拟器**"这条路根本不存在 ✗ —— 而那正是验收 iOS 客户端
 * 唯一缺的一环 ✓（连接要人点「重新连接」✓，系统确认要人点「打开」✓）。
 *
 * **XCUITest 是代码点屏** ✓✓：它在模拟器**内部**发触摸事件 ✓，不需要任何窗口 ✓。
 *
 * ## ⚠️ 必须按【坐标】点，不能按元素 ✗✓
 *
 * 整个界面是 **Kuikly 自绘**的 ✓（一块画布 ＋ 文本/图形指令 ✓）——
 * 元素树里**没有** UIButton / UILabel ✗（实测：`app.buttons.count == 0` ✓）。
 * ⇒ 只能按**归一化坐标**点 ✓（`coordinate(withNormalizedOffset:)` ✓），
 *   坐标从 `xcrun simctl io … screenshot` 量出来 ✓。
 *
 * ⚠️ **坐标是"当前这套布局"的** ✗（屏幕尺寸/字号变了就得重量 ✓）——
 * 所以下面每个坐标旁边都写了它是哪个控件 ✓，并配一张截图当依据 ✓。
 */
final class AirControlUITests: XCTestCase {

    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launch()
        // 等 Kuikly 页面把首帧画出来 ✓（自绘 ⇒ 不能用"等元素出现"✗）
        sleep(6)
    }

    /// **界面确实画出来了** ✓ —— 自绘界面的基本体检（元素树里什么都看不到是正常的 ✓）。
    func testAppLaunchesAndRenders() throws {
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.lifetime = .keepAlways
        add(shot)
        // 自绘 ⇒ 元素树空是**预期** ✓（这条断言本身就是"我们知道自己面对的是什么"✓）
        XCTAssertEqual(app.buttons.count, 0, "Kuikly 自绘 ⇒ 元素树里不该有控件；有的话说明渲染路径变了")
        // 但**一定**有窗口 ✓
        XCTAssertGreaterThan(app.windows.count, 0)
    }

    /// **点「重新连接」之后，界面进入"等 Server服务端同意"** ✓✓ ——
    /// 这是用户第 1 条的正解 ✓，也是 iOS 上一直没验到的那一步 ✓。
    func testTapReconnectShowsWaitingForServer() throws {
        // 「重新连接」按钮：第一行记录右侧 ✓（截图量出来的 ✓）
        tap(dx: 0.53, dy: 0.19)
        sleep(5)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.lifetime = .keepAlways
        add(shot)
        // 这一条的**判据在界面文字上** ✗（自绘 ⇒ 读不到 ✗）⇒ 由外面的脚本读截图 + 执行端日志判 ✓。
        // 测试本身只保证"点下去了、界面还在、没崩" ✓。
        XCTAssertEqual(app.state, .runningForeground, "点完之后应用必须在运行（崩了就是回归 ✗）")
    }

    /// 按**归一化坐标**点一下 ✓（Kuikly 自绘界面唯一的点法 ✓）。
    private func tap(dx: CGFloat, dy: CGFloat) {
        let c = app.coordinate(withNormalizedOffset: CGVector(dx: dx, dy: dy))
        c.tap()
    }
}
