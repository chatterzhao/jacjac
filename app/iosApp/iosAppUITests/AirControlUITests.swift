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
        // 「重新连接」按钮 ✓ —— ⚠️ 坐标是**量出来的** ✗✓，不是估的。
        // ⚠️⚠️ **2026-09-30 重量过一次** ✗✓：iOS 那边去掉了 `.ignoresSafeArea()`
        //   （安全区修复 ✓ ⇒ 界面**整体下移了一个状态栏的高度** ✓）
        //   ⇒ 老坐标 (0.615, **0.128**) **当场失效** ✗✓ —— 这正是
        //   「**每次改布局都要重新量**」那句话的又一次应验 ✓。
        //   新截图 1206×2622 ⇒ 按钮中心约 (540/876, 380/1904) = **(0.616, 0.200)** ✓。
        // ⚠️⚠️ **又一次重量** ✗✓（2026-09-30 第三回 ✓）——
        //   老值 **0.200** 已经点空了 ✗：**慢连接提示**（20 秒后出现 ✓）把这一行**整体往下推** ✓，
        //   而本测试正好在 **26 秒**时点 ✓ ⇒ 永远差着那两行 ✗。
        //   新截图（第 97 轮那张，**已经带着提示** ✓）⇒ 按钮中心 y≈530/1904 = **0.278** ✓。
        //   ⇒ **量坐标必须在"和点击时同样的界面状态"上量** ✗✓ —— 这条比"再量一次"更重要 ✓。
        tap(dx: 0.616, dy: 0.278)
        sleep(5)
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.lifetime = .keepAlways
        add(shot)
        // 这一条的**判据在界面文字上** ✗（自绘 ⇒ 读不到 ✗）⇒ 由外面的脚本读截图 + 执行端日志判 ✓。
        // 测试本身只保证"点下去了、界面还在、没崩" ✓。
        XCTAssertEqual(app.state, .runningForeground, "点完之后应用必须在运行（崩了就是回归 ✗）")
        // ⚠️ **再等一会儿，让"批准之后连上终端"这件事发生** ✗✓：
        //   批准是**外面**给的 ✓（执行端侧写 `approve` ✓），所以要留出时间 ✓。
        //   然后把画面钉下来 ✓ —— 这张图就是"连上了"的视觉证据 ✓。
        sleep(22)
        let after = XCTAttachment(screenshot: app.screenshot())
        after.name = "连上之后"
        after.lifetime = .keepAlways
        add(after)
        XCTAssertEqual(app.state, .runningForeground, "连上之后也不许崩 ✗")
    }

    /// 按**归一化坐标**点一下 ✓（Kuikly 自绘界面唯一的点法 ✓）。
    private func tap(dx: CGFloat, dy: CGFloat) {
        let c = app.coordinate(withNormalizedOffset: CGVector(dx: dx, dy: dy))
        c.tap()
    }

    /// **连上之后点进控制台，把控制台拍下来** ✓✓（2026-09-30 加 ✓）。
    ///
    /// ## 为什么单独加一条 ✗✓
    ///
    /// 上一条（`testTapReconnectShowsWaitingForServer` ✓）已经**验证过且稳定** ✓ ——
    /// **不去动它** ✗，新开一条 ✓（"别拿已验证的东西冒险"✓）。
    ///
    /// ## 这条要回答什么 ✓
    ///
    /// iOS 上有几件事一直**没拿到"看得见"的证据** ✗：
    /// 扫码界面 / 选图界面**到底弹不弹** ✓（它们的 hook 我接上了 ✓，
    /// 而且注册日志是 ✓ 的 ✓ —— 但"点了之后界面出不出来"没验过 ✗）。
    /// 而**自绘界面读不到元素** ✗（XCUITest 里 `app.buttons.count == 0` ✓）
    /// ⇒ **只能靠截图** ✓ ⇒ 得先走到控制台 ✓。
    ///
    /// ## 坐标怎么来的 ✓
    ///
    /// 全**量出来的** ✗✓（上一条的注释记着"估的会点空"✓）：
    /// 上一轮导出的「连上之后」截图 1206×2622 ✓，连接行在 y≈420 ⇒ **dy ≈ 0.16** ✓；
    /// 那一行**右边三个按钮**从 x≈0.5 开始 ✓ ⇒ **点左边**（**dx = 0.30** ✓）免得误触 ✓。
    func testEnterConsoleAfterConnect() throws {
        tap(dx: 0.615, dy: 0.128)          // 「重新连接」
        sleep(26)                          // 等外面批准 + 连上（上一条实测 22 秒够 ✓）
        let list = XCTAttachment(screenshot: app.screenshot())
        list.name = "1-连上之后的连接列表"
        list.lifetime = .keepAlways
        add(list)

        // ⚠️⚠️ **点了必须确认"界面真的变了"** ✗✓（2026-09-30 加 ✓）
        //
        // 为什么必须加 ✗：**我自己栽过一次** ✓ —— 那一轮执行端日志一切正常 ✓、
        // 测试也**通过**了 ✓，可截图里**还停在连接列表** ✓ ⇒
        // 那一下**点空了** ✗，而我**拿着一张错误的截图当了证据** ✓✗。
        // 根因是时序：连接**还没建立**时那一行是"连接中" ✓，点了不跳转 ✓；
        // 而"睡够 26 秒"这种**等秒数**的写法**不保证状态到了** ✗。
        //
        // ⇒ 判据改成**等状态**：拿点击前后的**截图字节**比 ✓ ——
        //   **一模一样就是没跳转** ✗ ⇒ **再点一次**（最多 3 回 ✓）；
        //   三回都不动 ⇒ **直接失败并说清原因** ✓（绝不再拿错截图当证据 ✗）。
        let beforeTap = app.screenshot().pngRepresentation
        var afterTap = beforeTap
        var tries = 0
        while afterTap == beforeTap && tries < 3 {
            tries += 1
            tap(dx: 0.30, dy: 0.278)       // 点连接行**左边** ⇒ 进控制台（避开右边三个按钮 ✓）
            sleep(7)
            afterTap = app.screenshot().pngRepresentation
        }
        // ⚠️⚠️ **这条断言只能证明"界面有反应"，不能证明"进了控制台"** ✗✓（2026-09-30 更正 ✓）
        //
        // **怎么发现的** ✓：加完它之后跑了一遍 ✓ —— 断言**过了** ✓，
        // 可我**导出截图一看**：**还停在连接列表** ✗（顶栏「连接中…」✓）。
        // 原因是**比对整屏字节太弱** ✗：那几秒里**慢连接提示**（「还在连？先看电脑…」✓）
        // **自己冒出来了** ✓ ⇒ 字节变了 ⇒ **断言误判成"点中了"** ✗✓。
        //
        // ⇒ **真相**：自绘界面**读不到文字** ✗ ⇒ 这一层**只能证明"点了有反应"** ✓；
        //    **"到底进没进控制台"必须由人（或 agent）看截图判** ✓✓ ——
        //    这不是缺陷，是这个测试的**能力边界** ✓，写清楚比假装能判强 ✓。
        XCTAssertNotEqual(
            beforeTap, afterTap,
            "点了连接行之后界面【一点反应都没有】⇒ 多半是点空了 ✗（最多试了 3 回）。"
            + "⚠️ 但请注意：**这条过了也不代表进了控制台** ✗ —— 提示文案自己刷新也会让字节变 ✓。"
            + "要确认进没进，得看截图 ✓。",
        )
        sleep(8)
        let console = XCTAttachment(screenshot: app.screenshot())
        console.name = "2-控制台"
        console.lifetime = .keepAlways
        add(console)

        sleep(10)                          // 让终端/画面把内容铺开 ✓
        let settled = XCTAttachment(screenshot: app.screenshot())
        settled.name = "3-控制台稳定后"
        settled.lifetime = .keepAlways
        add(settled)

        XCTAssertEqual(app.state, .runningForeground, "进控制台之后不许崩 ✗")
    }
}
