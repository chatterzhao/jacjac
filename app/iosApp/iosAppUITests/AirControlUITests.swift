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
        // ⚠️⚠️ **这个测试【不点任何东西】** ✗✓（2026-09-30 重写 ✓）—— 理由是查出来的事实 ✓：
        //
        // 1. **连接行本身不可点** ✗ —— 我先前以为"点行就进控制台"✓，
        //    实测（探针 ✓）那一下**没触发任何逻辑**（`addDevice` 一次没打 ✓、
        //    `DeviceSession.connect` 只打了启动时那一次 ✓）。那个 `event{click{}}`
        //    是行**右边三个按钮**的，不是整行 ✗。
        // 2. **进控制台是【自动的】** ✓ —— 一旦会话 READY ✓，页面**自己切过去** ✓。
        //    ⇒ 第 84 轮那张控制台截图**根本没点过行** ✓，是等来的 ✓。
        //
        // ⇒ 所以这个测试改成"**只等**"✓：等界面**自己变成控制台** ✓。
        //   ⚠️ 判据用**截图字节的"变化幅度"** ✗✓：自绘界面读不到文字 ✗，
        //   而**慢连接提示自己刷新**也会让字节变 ✗（第 97 轮就因此误判过 ✓）。
        //   实测两张图的量级差别很大 ✓：连接列表 ≈ **117 KB**、控制台 ≈ **173 KB**（差 ~48% ✓）
        //   ⇒ 用"变化超过 25%"当"**换屏了**"的判据 ✓，比"有任何变化"稳得多 ✓。
        let first = app.screenshot().pngRepresentation
        let baseline = first.count
        var consoleBytes = 0
        for _ in 0..<15 {
            sleep(4)
            let now = app.screenshot().pngRepresentation
            // 变化幅度够大 ⇒ 认为"换屏了"（连接列表 → 控制台 ✓）
            if abs(now.count - baseline) > baseline / 4 {
                consoleBytes = now.count
                let shot = XCTAttachment(screenshot: app.screenshot())
                shot.name = "进了控制台"
                shot.lifetime = .keepAlways
                add(shot)
                break
            }
        }
        // ⚠️⚠️ **无论成败，最后都留一张** ✗✓（2026-09-30 加 ✓）
        //
        // **为什么** ✓：原来只在"检测到变化"时才存图 ✗ ⇒ **失败时一张图都不留** ✗✓
        // ⇒ 我上一次只能靠"手动把应用再起来拍一张"才还原现场 ✓（费了一整轮 ✓）。
        // **失败时的现场比成功时更值钱** ✓ —— 它带着"为什么没进去"的全部信息 ✓。
        let final = XCTAttachment(screenshot: app.screenshot())
        final.name = "9-结束时的界面（无论成败都留 ✓）"
        final.lifetime = .keepAlways
        add(final)

        XCTAssertGreaterThan(
            consoleBytes, 0,
            "等了 60 秒，界面**始终没有明显变化** ⇒ 没进控制台 ✗。"
            + "排查顺序（都有现成证据可看 ✓）：① 执行端日志有没有「已授权设备」✗；"
            + "② 有没有「已连接」但界面没跟上 ✗（那是第 1 条那一族 ✓）。"
            + "⚠️ 别去点连接行 —— **它不可点** ✗（这条测试重写的原因 ✓）。",
        )
        XCTAssertEqual(app.state, .runningForeground, "进控制台之后不许崩 ✗")
    }

    /// **点「+ 新建连接」，把配对面板拍下来** ✓（2026-09-30 加 ✓）。
    ///
    /// ## 为什么单开这一条 ✗✓
    ///
    /// iOS 上那三个 hook 界面（**扫码 / 选图 / 上传**）一直**没验到** ✗ ——
    /// 而**扫码的入口就在这一屏** ✓（本仓注释：「第一次配（没有任何历史）→ **默认走扫码**」✓）。
    /// 先把面板拍下来 ✓，才知道下一步该点哪 ✓（**不猜坐标** ✗）。
    ///
    /// ## 坐标怎么来的 ✓
    ///
    /// 从**上一轮那张全新启动的截图**上量的 ✓：「+ 新建连接」按钮中心
    /// **y ≈ 505/1904 ≈ 0.265**、x ≈ 0.5 ✓。
    /// ⚠️ **量的时候界面没有"慢连接提示"** ✗✓ —— 而这一屏**本来就不该有** ✓
    ///（提示只在"正在连某台设备"时出现 ✓；这一条测试**不连任何设备** ✓）。
    func testOpenPairingSheet() throws {
        // ⚠️⚠️ **点之前先拍一张** ✗✓（2026-09-30 加 ✓，**这条是被坑出来的** ✓）
        //
        // **为什么必须有它** ✓：我量的那张截图（全新启动 ✓）和**点击时**的界面**不一样** ✗ ——
        // 因为测试会**重新拉起 App** ✓，而它**可能已经自动连上** ✓ ⇒ 布局整个变了 ✓。
        // 结果：我点 (0.5, 0.265) 想点「+ 新建连接」✓，**实际打开了「设置」** ✗✓（第四次栽在这上面 ✗）。
        //
        // ⇒ 规矩：**坐标必须在"和点击时同一状态"的截图上量** ✓，
        //   而**保证这一点的唯一办法**就是**让测试自己把点击前的画面拍下来** ✓✓ ——
        //   拍下来的那张，就是**该量的那张** ✓。
        let beforeTap = XCTAttachment(screenshot: app.screenshot())
        beforeTap.name = "0-点击前的真实界面（量坐标就看这张 ✓）"
        beforeTap.lifetime = .keepAlways
        add(beforeTap)

        // ⚠️⚠️ **坐标按"全新安装那一屏"给** ✗✓（2026-09-30 又重量了一次 ✓，教训见下 ✓）
        //
        // **踩过的坑** ✗：我先量的是一张**有历史**的截图 ⇒ 那一屏有「+ 新建连接」（y≈0.265 ✓）；
        // 而**全新安装**（`simctl erase` 之后 ✓）根本没有那一行 ✗ ——
        // 它显示的是**空态**：「还没有任何连接配置」＋ 一个蓝色按钮「**去设置连接 →**」✓，
        // 位置在 **y ≈ 1110/1904 ≈ 0.583** ✓✓。
        // ⇒ 点在 0.265 上**什么都没有** ✗（三张截图字节完全相同 ✓ —— 那一下确实没作用 ✓）。
        //
        // ⇒ **两种状态的坐标不一样** ✗✓，而这个测试跑的是**全新安装** ✓ ⇒ 用 0.583 ✓。
        tap(dx: 0.5, dy: 0.583)          // 「去设置连接 →」（全新安装的空态 ✓）
        sleep(3)
        let sheet = XCTAttachment(screenshot: app.screenshot())
        sheet.name = "1-新建连接面板"
        sheet.lifetime = .keepAlways
        add(sheet)
        // ⚠️ 再等一会 —— 面板里若有异步内容（历史/能力探测 ✓）也让它铺开 ✓
        sleep(4)
        let settled = XCTAttachment(screenshot: app.screenshot())
        settled.name = "2-面板稳定后"
        settled.lifetime = .keepAlways
        add(settled)

        // ⚠️⚠️ **点「打开相机扫码」—— 这是 iOS 那三个 hook 里最久没验到的那个** ✗✓
        //
        // 坐标从「1-新建连接面板」那张量的 ✓：绿色大按钮 **y≈556/1904 ≈ 0.292** ✓
        //（面板里「扫码连接」是**默认页签** ✓ —— 印证了本仓那句"第一次配 ⇒ 默认走扫码"✓）。
        //
        // **期望看到什么** ✓（模拟器**没有摄像头** ✓）：
        // `ScanHost` 该**弹出一个全屏取景界面** ✓，并且**把话说清楚**
        //（"这台设备没有可用的相机（模拟器就是这样；真机上正常）"✓）**并立刻 `deliver(nil)`** ✓
        // —— 而不是**静默无反应** ✗（那是接上之前的老毛病 ✓）。
        tap(dx: 0.5, dy: 0.292)
        sleep(4)
        let scan = XCTAttachment(screenshot: app.screenshot())
        scan.name = "3-点扫码之后"
        scan.lifetime = .keepAlways
        add(scan)
        sleep(3)
        let scan2 = XCTAttachment(screenshot: app.screenshot())
        scan2.name = "4-扫码界面稳定后"
        scan2.lifetime = .keepAlways
        add(scan2)
        XCTAssertEqual(app.state, .runningForeground, "点扫码之后不许崩 ✗")
    }

    /// **把"点的映射关系"测出来** ✓（2026-09-30 加 ✓，一次性的诊断用 ✗）。
    ///
    /// ## 为什么要它 ✗✓
    ///
    /// "点击前"那张截图量得清清楚楚 ✓：「+ 新建连接」在 **x≈0.5, y≈0.265**（跨整宽 ✓），
    /// 而「设置」在 **x≈0.906, y≈0.109**（右上角 ✓）—— **两者差着 x≈0.4** ✓。
    /// **可实际点 `(0.5, 0.265)` 打开的是「设置」** ✗✓ ⇒ **量没错，是"点"这一侧有偏差** ✓。
    ///
    /// ⇒ **不再推理，直接测** ✓：同一个 x，**扫几个 y**，每个都拍一张 ✓，
    /// 看哪个 y 能命中按钮 ✓；命中不了就把关系测出来 ✓。
    ///
    /// ⚠️ **每次点之前都重启应用** ✗✓ —— 否则上一下的副作用（打开的页面）会污染下一次 ✓。
    func testTapMappingProbe() throws {
        for dy in [0.24, 0.265, 0.29, 0.32] {
            app.terminate()
            app.launch()
            sleep(6)                       // 等它起来、停在连接列表（**不跑守护** ⇒ 连不上 ✓）
            let pre = XCTAttachment(screenshot: app.screenshot())
            pre.name = "y=\(dy)-点击前"
            pre.lifetime = .keepAlways
            add(pre)
            tap(dx: 0.5, dy: CGFloat(dy))
            sleep(3)
            let post = XCTAttachment(screenshot: app.screenshot())
            post.name = "y=\(dy)-点击后"
            post.lifetime = .keepAlways
            add(post)
        }
        XCTAssertEqual(app.state, .runningForeground, "扫完不许崩 ✗")
    }
}
