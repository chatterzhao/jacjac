package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `screenPane` ✓。
//
// ⚠️ 除了下面两条【必要的最小改动】，函数体一个字没动 ✗：
//   ① `private` → `internal` ✓ —— 跨文件要可见 ✓
//      （新文件放在**同一个 package** 里 ✓ ⇒ 类型引用一条都不用改 ✓✓）
//   ② 把它用到的 `import` 搬过来 ✓（剪过的 ✓ —— 不用的不留 ✗）
//
// ⚠️ **不要**把别的函数顺手也挪进来 ✗ —— 一次只搬一个 ✓，一步一提交 ✓，
//    这样任何一步坏了都能单独 `git revert` ✓。
//
// ⚠️ 判据是【截图】✗ 不是「编译过」✓ —— 重构要能说出「界面一个字不变」✓。

import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Image
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.store.loadOrCreateDeviceId
import dev.aircontrol.app.view.AirScreen
import dev.aircontrol.app.view.ScreenBlankPane
import dev.aircontrol.app.view.ScreenFit
import dev.aircontrol.app.view.clampScreenOffset
import dev.aircontrol.app.view.screenBlankNotice


/**
 * 屏幕视图（像素通道，ADR-10）：与终端**平行**的另一条通道，控件自持 `/screen` socket。
 * 终端解释不了的东西（GUI 弹窗）看这里。
 */
internal fun ViewContainer<*, *>.screenPane(
    ctx: ConsoleCtx,
    gapRight: Boolean = false,
    flex: Float = 1f,
) {
    // Server服务端没有桌面 → **不要挂 AirScreen**（那会白开一条通道然后一直空着），
    // 直接画一块说明。
    //
    // 为什么不画"一块灰"了事：用户看到的会是"这个功能坏了"，
    // 而真相是"这台机器没有这个功能" —— **两者该给的反馈完全不同**：
    // 前者让人去修，后者让人换用别的视图。
    vif({ !ctx.executorHasDesktop }) {
        noScreenPane(
            ctx,
            gapRight,
            title = "没有图形界面",
            body = "当前Server服务端是服务器，没有图形界面，看不到桌面。",
            hint = "想看桌面：给它装个图形界面",
        )
    }
    // **有桌面，但对面采不到画面。**
    //
    // 实测（2026-09-22，连一台真 Windows）：屏幕视图就是一块**纯黑**，
    // Client客户端一句解释都没有 —— 用户只会以为连坏了 ✗。
    // 真相是那台机器上的Server服务端跑在**会话 0**（从 SSH / 服务启动时就在那儿），
    // 那里 `Robot` 能创建成功，但采到的桌面是空的。
    vif({ ctx.executorHasDesktop && ctx.executorScreenBlank }) {
        // ⚠️⚠️ **说法由【原因】决定** ✗✓（2026-10-01 改 ✓ —— 原来这里是**硬编码**的 ✓，
        //   而它**猜错了** ✓：实测那台机器**是屏幕锁着** ✓，不是 SSH ✓）。
        //   ⇒ 表在共有层 ✓（`screenBlankNotice` ✓），**两端同一套说法** ✓。
        val notice = screenBlankNotice(ScreenBlankPane.LIVE, ctx.executorScreenBlankReason)
        // ⚠️ 这里**不能**说"给它装个图形界面" —— 这台机器**有**桌面 ✗。
        noScreenPane(ctx, gapRight, notice.title, notice.body, notice.hint)
    }
    // ── ⭐⭐ **画面视图与「为什么没画面」那块说明：二选一** ✓✓ ──
    //
    // 用户原话（2026-09-29）：「为什么终端连上的，但是**屏幕视图没有画面**，是权限不对，
    //  能否在**视图页面中央显示原因**，比如没有"录屏和系统录音"权限。
    //  当然**不同系统提示不一样**。」
    //
    // ⚠️⚠️ **为什么必须"二选一"、而不能各画各的** ✗✓（2026-09-29 实测踩到 ✓）：
    //   第一版我把说明写成**又一个 `vif` 块** ✓（和画面并排 ✓）—— 结果说明**一个字都看不见** ✗✓。
    //   原因这条**本项目早就记过**（§386 那次"提示浮层被原生终端视图挡住" ✓）：
    //   **`AirScreen` 是原生 Android View** ✓，而 Kuikly 画的内容在它**下面** ✗
    //   ⇒ 只要画面视图还在树里，Kuikly 画的任何说明都会被它**整个盖住** ✗✓。
    //   ⇒ 所以：**要么画画面、要么画说明** ✓ —— 这一条是画面这块的硬约束 ✓。
    //
    // ⚠️ 那"画面还能自己好"的情况怎么办 ✗（第三档：通道通着、可就是没帧 ✓）：
    //   说明块里给一个**「重试接一次」** ✓（[ScreenCenter.retry] ✓）——
    //   点了就把计时与"见过帧"归零 ⇒ 说明消失 ⇒ `AirScreen` 重新进树 ⇒ 重新 attach ✓✓。
    //   前两档（采不到 / 通道断了）不给：那时该去**那台电脑**上处理 ✓。
    vif({ ctx.executorHasDesktop && !ctx.executorScreenBlank && screenCenterOf(ctx) == null }) {
        // ⚠️ `maxWidth` / `maxFps` **只在 attach 那一刻读一次**，之后改属性不会重新协商。
        // 所以切换省流量模式必须**重新 attach** —— 这里按模式分成两棵子树：
        // 换模式 = 换树 = 旧的拆掉、新的重新 attach。看着笨，但这是唯一能让新参数生效的办法。
        //
        // 没有把 AirScreen 那段抄两遍：抽成 screenView()，两处只是参数不同。
        // （这个项目已经因为"两处渲染各写一遍"吃过大亏，不再造第二个。）
        // ⚠️ **三档 = 三棵树** ✗✓（原来两档两棵 ✓）——
        //   原因不变：`maxWidth` / `maxFps` **只在 attach 那一刻读一次** ✓，
        //   换档必须重新 attach ✓ ⇒ **换档 = 换树** ✓。
        //   ⚠️ 三棵树**不是把 AirScreen 抄三遍** ✗ —— 还是那一个 `screenView()` ✓，只是档位不同 ✓。
        for (level in dev.aircontrol.app.view.ScreenQualityLevel.entries) {
            vif({ ctx.screenQuality == level }) { screenView(ctx, gapRight, level = level, flex = flex) }
        }

    }
    vif({ ctx.executorHasDesktop && !ctx.executorScreenBlank && screenCenterOf(ctx) != null }) {
        // 判据全部来自**Server服务端**与**通道自己** ✓（[ScreenCenterHint.forScreen] 有单测 ✓）——
        // App 不自己编原因 ✗（编了就会跟Server服务端说的不一样 ✓）。
        val center = screenCenterOf(ctx)!!
        noScreenPane(
            ctx,
            gapRight,
            title = center.title,
            body = center.body,
            hint = center.hint,
        )
        if (center.retry) {
            View {
                attr { marginTop(Ds.Space.sm) }
                actionButton("重试接一次", Ds.Color2.action) { ctx.retryScreen() }
            }
        }
    }
}


// ══════════════════════════════════════════════════════════
// ★ 同簇的另外几个也搬过来了 ✓（2026-10-04 ✓）
//
// 为什么是【一簇】而不是一个一个搬 ✗✓：
//   `screenPane` 单独搬不走 ✗ —— 它依赖这几个 ✓。
//   而它们**本来就属于同一个功能**（屏幕 ✓）⇒ 一起搬才叫【高内聚】✓✓；
//   硬拆开只会得到「两个文件互相依赖」✗，比不拆更糟 ✓。
//
// ⚠️ 同样只改了 `private` → `internal` ✓，函数体一个字没动 ✗。
// ══════════════════════════════════════════════════════════

/**
 * 屏幕这块**现在该说什么** ✓ —— 抽成一个函数，好让上面两个 `vif` 用**同一份判据** ✓。
 *
 * ⚠️ 它读的都是 `observable` ✓ ⇒ 两个 `vif` 都会跟着变 ✓（这正是"二选一"能工作的前提 ✓）。
 */
internal fun screenCenterOf(ctx: ConsoleCtx): ScreenCenter? = ScreenCenterHint.forScreen(
    canCapture = ctx.screenCanCapture,
    captureReason = ctx.screenCaptureReason,
    channelNote = ctx.screenNote,
    waitedLongEnough = ctx.screenWaited && !ctx.screenHasFrame,
)

/**
 * 屏幕视图本体。[thrift] = 省流量模式（降分辨率与帧率）。
 *
 * 参数见 [AirScreenAttr]；这里只说为什么默认是 1280 宽 5fps：
 * 手机屏不需要全分辨率，而"只发变化块"已经把静止画面的开销压到近零了。
 */
internal fun ViewContainer<*, *>.screenView(
    ctx: ConsoleCtx,
    gapRight: Boolean,
    level: dev.aircontrol.app.view.ScreenQualityLevel,
    flex: Float = 1f,
) {
    AirScreen {
        attr {
            flex(flex)
            marginTop(8f)
            marginRight(if (gapRight) 6f else 0f)
            // ⚠️⚠️ **画质三根杠杆必须排在连接参数【前面】** ✗✓（2026-10-01 实测抓到 ✓）
            //
            // ## 为什么（这不是洁癖，是真 bug ✓）
            //
            // 原生那一侧是**按属性到达的顺序建通道**的 ✓：`host`/`port`/`pin`/`deviceId`/`token`
            // 一到齐就 `p_maybeConnect()` ✓ —— 而建通道那一刻**读的就是这三根杠杆的当前值** ✓。
            // ⇒ 原来它们排在 `token` **后面** ✗ ⇒ **建通道时读到的还是默认值** ✗
            //   ⇒ **iOS 上三档全都不生效** ✓（实测日志：`maxWidth=1280 maxFps=5 quality=normal` ✓
            //   —— 那是硬编码的默认值，不是任何一档 ✓）。
            // ⚠️ Android 那侧恰好是在建通道**之后**才读 ✓ ⇒ **只有 iOS 中招** ✗✓
            //   （**同一份共有层、两端表现不同** ✓ —— 这种最难查 ✓）。
            // ⇒ **把顺序摆正，两端一起对** ✓✓（**这就是"能共用就共用"的价值** ✓）。
            //
            // ⭐ 顺带一条：**三个杠杆全从共有层那张表来** ✓✓（`ScreenQualityLevel.levers` ✓）——
            //   ⚠️ **这里不许写字面量** ✗：写歪一个数字的表现是"某一档静默失效" ✓
            //   （服务端会夹 ✓，而界面还写着那一档的名字 ✗），且**单测钉不住** ✓。
            //   ⇒ 单测里那条"三档的杠杆都落在服务端认的范围内"测的正是这张表 ✓。
            val levers = level.levers()
            maxWidth(levers.maxWidth)
            maxFps(levers.maxFps)
            quality(levers.quality)
            host(ctx.activeHost)
            port(ctx.activePort)
            pin(ctx.activePin)
            deviceId(loadOrCreateDeviceId())
            // 同终端那处：必须走 ctx.tokenFor（订阅"令牌版本号" ✓）——
            // 否则令牌**后来才到**时这条通道不会改用令牌重连 ✗（屏幕一片空白 ✓）。
            token(ctx.tokenFor(ctx.activeHost, ctx.activePort))
            // 断网重连时页面留着看，但触摸/打字/按键一律不进死 socket。
            inputEnabled(ctx.connected && !ctx.reconnecting)
            // ⭐ **画面怎么放** ✓✓（治"点不动" ✓，见 `screenFill` 的注释 ✓）。
            //   ⚠️ 走**既有的属性链** ✓（和 maxWidth/maxFps 一样 ✓），不另开通道 ✗。
            // ⭐ **三档互斥** ✓（各自见 `screenFill` / `screenOriginal` 的注释 ✓）。
            fit(
                when {
                    ctx.screenOriginal -> ScreenFit.ORIGINAL
                    ctx.screenFill -> ScreenFit.FILL
                    else -> ScreenFit.FIT
                },
            )
            // 画面滚到哪儿了 ✓（**只有 ORIGINAL 那一档会非 0** ✓；
            // ⚠️ **滚动手势还没做** ✗ ⇒ 现在恒为 0 ✓，见 `screenOffX` 的注释 ✓）。
            offX(ctx.screenOffX)
            offY(ctx.screenOffY)
        }
        // 拿住控件引用：缺「辅助功能」时要请它去**Server服务端**打开那一页设置
        // （开关在那台电脑上，手机这边做什么都没用）。做法同 `terminalRef`。
        ref {
            ctx.screenRef = it
            // ⭐ 进屏幕视图时**把记住的模式应用上** ✓（不然"上次选了光标，这次进来还是触摸" ✗）
            it.view?.setInputMode(ctx.screenCursor)
            // ⭐⭐ **进屏幕视图就开始"等第一帧"的计时** ✓✓（2026-09-29 加 ✓）——
            // 为什么必须在**这里**起：用户报的那个洞正是"**连上了、画面空白、一句解释都没有**" ✗✓，
            // 而Server服务端那边的看门狗**只在见过帧之后**才会开火 ✗（`lastFrameAtMs > 0` ✓）
            // ⇒ 一帧都没来过的情况**没有任何人会说话** ✗。
            // 判据（[ScreenCenterHint.FIRST_FRAME_MS] ✓）：等够时间还没见到帧 ⇒ 正中那块自会盖上 ✓。
            ctx.awaitFirstFrame()
        }
        event {

            // ⭐ **画面被拖动了** ✓✓（2026-09-30 加 ✓ —— 滚动那条路的最后一段 ✓）。
            //   ⚠️ **位移存和钳都在【这一侧】** ✗✓ —— 原生只报"拖了多少 ＋ 控件多大" ✓，
            //   **边界由共有的 `clampScreenOffset` 算** ✓（判据：边界是纯数学 ✓，不含平台类型 ✓）。
            screenPan { pan ->
            // 累积之后再钳 ✓ —— 钳的是"结果落在哪儿" ✓，不是"这一下能不能拖" ✓
            //（**那样手感会是"拖到头就完全不动"** ✗，而正常的手感是**拖到头就停住** ✓）。
            val (nx, ny) = clampScreenOffset(
            viewW = pan.viewW,
            viewH = pan.viewH,
            frameW = pan.frameW,
            frameH = pan.frameH,
            fit = if (ctx.screenOriginal) ScreenFit.ORIGINAL else if (ctx.screenFill) ScreenFit.FILL else ScreenFit.FIT,
            offX = ctx.screenOffX + pan.dx,
            offY = ctx.screenOffY + pan.dy,
            )
            ctx.screenOffX = nx
            ctx.screenOffY = ny
            }
            // ⭐ **屏幕视图自己的状态消息** ✓✓（2026-09-26 加 ✓，修一个真洞 ✓）：
            // 原来屏幕视图**没人接** `status` ✗ ⇒ 视图侧发出来的话（例如看门狗的
            // 「画面卡住了，正在重连…」✓）**发出去就丢了** ✗ —— 只有 device 推来的
            // `screenStatus` 能显示 ✓。现在两条都落到 `screenNote`（它有现成的显示位 ✓）。
            // ⚠️ 必须放在 `event { }` 里 ✓：`status` 声明在 `AirScreenEvent` 上 ✗（放块开头会 Unresolved ✓）。
            status {
                // ⭐ **第一帧到了** ✓✓（2026-09-29 加）—— 这条**不是给用户看的字** ✗，
                // 而是一个**信号** ✓：它一置上，正中那块「画面还没来」就自己消失 ✓。
                // 为什么不直接显示它 ✗：用户要的是画面 ✓，不是"画面已到"这四个字 ✓
                //（真显示出来反而会把顶栏那格占了、把要看的话挤掉 ✓）。
                if (it == dev.aircontrol.app.view.AirScreenEvent.FRAME_ARRIVED) {
                    ctx.screenHasFrame = true
                } else {
                    // ⭐ **屏幕视图自己的状态消息** ✓✓（2026-09-26 加 ✓，修一个真洞 ✓）：
                    // 原来屏幕视图**没人接** `status` ✗ ⇒ 视图侧发出来的话（例如看门狗的
                    // 「画面卡住了，正在重连…」✓）**发出去就丢了** ✗ —— 只有 device 推来的
                    // `screenStatus` 能显示 ✓。现在两条都落到 `screenNote` ✓。
                    // 屏幕被点中/拿到输入焦点 ⇒ 键条归屏幕（终端那排收起）✓
                    // 判据用**我们自己写的那句**（两端同一个串 ✓），与终端那侧对称。
                    if (it.startsWith("键盘输入 → 屏幕区")) ctx.focusedPane = "screen"
                    ctx.screenNote = it
                    // 通道刚连上 ⇒ 这一条连接从头算起 ✓（等帧的计时与"见到过帧"都要归零 ✓）
                    //
                    // ⚠️ **判据走共有层的词表** ✗✓（2026-09-30 改 ✓）——
                    // 原来这里写的是字面量 `"屏幕已连接"` ✗，而 **iOS 那边发的是
                    // 「通道状态：CONNECTED」** ✗ ⇒ **这段归零在 iOS 上一次都没生效过** ✓✓
                    // ⇒ `screenWaited` 一直背着"进视图起 8 秒"那笔账 ⇒ 说明块准时上位 ✗
                    // ⇒ **用户第 7 条**（"点了能看到画面，过一会又断开"✓）。
                    // 现在两端都调 `ScreenStatusText` ✓，**再漂移也漂不出去了** ✓。
                    if (dev.aircontrol.app.view.ScreenStatusText.isChannelConnected(it)) {
                        ctx.screenHasFrame = false
                        ctx.screenWaited = false
                    }
                }
            }

            // 能不能点、能不能打字、缺什么 —— Server服务端 attach 时推过来的。
            input {
                ctx.screenCanClick = it.canClick
                ctx.screenClickReason = it.clickReason
                ctx.screenCanCapture = it.canCapture
                ctx.screenCaptureReason = it.captureReason
                ctx.screenCanOpenScreenSettings = it.canOpenScreenSettings
                ctx.screenCanOpenSettings = it.canOpenSettings
                ctx.screenCanType = it.canType
                ctx.screenForeground = it.foreground
                ctx.screenTypeReason = it.typeReason
            }
        }
    }
}

/**
 * 「这个Server服务端没有桌面」的说明面板。
 *
 * 三件事说清：**为什么没有**、**什么还能用**、**想看得见该怎么办**。
 * 只写"不可用"是没用的 —— 用户需要知道往哪走。
 */
/**
 * 「看不到画面」通用说明板。
 *
 * ⚠️ **文案必须由调用方给**。
 *
 * 这里原来是**写死**的「没有图形界面…想看桌面：给它装个图形界面」，
 * 而且那个 `why` 参数**从头到尾没被用过**（是个死参数）✗。
 * 后果（2026-09-22 真机撞到）：Windows 那台**有**桌面的机器上，
 * 屏幕视图给出的解释是"给它装个图形界面" —— **让用户去修一个并不存在的问题** ✗。
 * 两种情况的说法完全不同：一种是"没有桌面"，另一种是"有桌面但采不到"。
 */
internal fun ViewContainer<*, *>.noScreenPane(
    ctx: ConsoleCtx,
    gapRight: Boolean,
    title: String,
    body: String,
    hint: String,
) {
    View {
        attr {
            flex(1f)
            marginTop(Ds.Space.sm)
            marginRight(if (gapRight) 6f else 0f)
            borderRadius(Ds.Radius.control)
            backgroundColor(Ds.Color2.surface)
            justifyContentCenter()
            padding(Ds.Space.md)
        }
        // ⚠️ **句子要短**。
        //
        // 这块面板在"左右布局"下只占半屏宽，而中文字又宽——
        // 第一版我写了三句完整的话，实测**左右两头都被切掉** ✗
        // （截图里看到的是"是 Linux 服务器，没有图形界面，看…"，
        //   开头和结尾都没了）。
        //
        // 现在拆成**一行一个短句**，每行都能在窄栏里放下。
        Text {
            attr {
                text(title)
                fontSize(Ds.Type.body)
                color(Ds.Color2.text)
            }
        }
        Text {
            attr {
                text(if (ctx.executorHostName.isNotEmpty()) ctx.executorHostName else "Server服务端")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textFaint)
                marginTop(Ds.Space.xs)
            }
        }
        Text {
            attr {
                text(body)
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(Ds.Space.md)
            }
        }
        Text {
            attr {
                text("终端、命令、会话照常能用")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(Ds.Space.xs)
            }
        }
        Text {
            attr {
                text(hint)
                fontSize(Ds.Type.micro)
                color(Ds.Color2.link)
                marginTop(Ds.Space.md)
            }
        }
    }
}


// ══════════════════════════════════════════════════════════
// ★ 同簇的另外几个也搬过来了 ✓（2026-10-04 ✓）
//
// 为什么是【一簇】而不是一个一个搬 ✗✓：
//   `screenPane` 单独搬不走 ✗ —— 它依赖这几个 ✓。
//   而它们**本来就属于同一个功能**（屏幕 ✓）⇒ 一起搬才叫【高内聚】✓✓；
//   硬拆开只会得到「两个文件互相依赖」✗，比不拆更糟 ✓。
//
// ⚠️ 同样只改了 `private` → `internal` ✓，函数体一个字没动 ✗。
// ══════════════════════════════════════════════════════════

/**
 * 截图视图：一张静态画面，**点击放大成全屏弹层**。
 *
 * 做成可点开而不是直接铺满布局：截图是用来看细节的，塞在三分之一格子里什么都看不清，
 * 而它又不该长期占着屏幕——所以平时按布局占位，要看清时点开，看完关掉。
 */
internal fun ViewContainer<*, *>.shotPane(ctx: ConsoleCtx) {
    // 没有桌面 → 一块说明，而且**不可点**（点了也没东西可放大）。
    // 只画一块空白的话，用户会以为"还没加载出来"，然后反复点 ✗
    vif({ !ctx.executorHasDesktop }) {
        noScreenPane(
            ctx, gapRight = false,
            title = "没有图形界面",
            body = "当前Server服务端是服务器，没有图形界面，截不了屏。",
            hint = "想看桌面：给它装个图形界面",
        )
    }
    // 有桌面但采不到（跑在服务/SSH 会话里）→ 截出来的会是**空白画面**。
    // 与其让用户对着一张白图纳闷，不如把原因说在前面。
    vif({ ctx.executorHasDesktop && ctx.executorScreenBlank }) {
        // 同「屏幕」那处 ✓：**说法跟着原因走** ✓（2026-10-01 ✓）。
        val notice = screenBlankNotice(ScreenBlankPane.SHOT, ctx.executorScreenBlankReason)
        noScreenPane(ctx, gapRight = false, notice.title, notice.body, notice.hint)
    }
    vif({ ctx.executorHasDesktop }) {
        // 视图开着但还没截过图：**给一句话**，别留一块空白。
        //
        // 之前 tab 亮着、内容区却因为 `screenshotUri` 为空而什么都不画，
        // 用户只能猜是坏了还是没截到。空状态要把"接下来该点哪儿"说清楚。
        vif({ ctx.screenshotUri.isEmpty() }) {
            View {
                attr {
                    flex(1f)
                    marginTop(Ds.Space.sm)
                    borderRadius(Ds.Radius.control)
                    backgroundColor(Ds.Color2.bg)
                    alignItemsCenter()
                    justifyContentCenter()
                }
                Text {
                    attr {
                        // 短句 + 手动换行：分栏后半屏只有 ~170dp 宽，
                        // 一整句会被裁成半截（实测："截图。点上面的…" 两头都没了）。
                        // 窄容器里靠自动换行不可靠，宁可自己断行。
                        // ⚠️ **路径要说全** ✓✓（2026-09-26 修 ✓）：原先写的是
                        // 「点**上面**「现在截屏」」✗ —— 可那个按钮在 **☰ 面板【里面】** ✓，
                        // 面板默认关着时**"上面"什么都没有** ✗（实测裁图确认 ✓）。
                        // 用户照着提示找不到东西，是本项目最忌的那种"指了个到不了的地方" ✗。
                        // ⚠️⚠️ **别用 `☰` 这个字符** ✗✓（2026-09-26 实测 ✓）：写成「点 ☰ 里的…」，
                        // 屏幕上渲染出来是「点**三**里的…」✗ —— 那个符号**字体里没有字形** ✓
                        // （app 左上角那个是**画出来的图标** ✓，不是文字 ✓）。
                        // ⇒ 文案里**只用汉字** ✓，别依赖符号字形 ✓。
                        // ⚠️⚠️ **别【再【写【"**去哪儿点 ✗"✗】✗✓**（2026-09-28 第三次修 ✓ ÷ 见 §347 ✗）——
                        //   这段提示**已经因为"位置变了"坏过两次**（上面那两段注释 ✓）：
                        //     ① 「点**上面**」✗ ⇒ 面板默认关着时上面什么都没有 ✗
                        //     ② 「点**左上角菜单**」✗ ⇒ 而 §306 把 ☰ 挪到**键行**上去了 ✗
                        //   ⇒ ⭐ **只要还写位置 ÷ 就一定会再过时 ✓**（而改布局的人不会想到来搜它 ✗）。
                        //   ⇒ **改成：说清"还没有"，再给一个【能直接点的按钮】** ✓
                        //     （= "别让用户去找 ÷ 让他点" ✓ —— 而这也是本项目一贯的做法 ✓）
                        text("还没有截图")
                        fontSize(12f)
                        color(Ds.Color2.textDim)
                        textAlignCenter()
                        lineHeight(18f)
                    }
                }
                // ⭐ **能直接点的那个按钮** ✓（点一下就把控制面板打开 ÷ 而「现在截屏」就在里面 ✓）
                View {
                    attr {
                        marginTop(10f)
                        flexDirectionRow()
                        justifyContentCenter()
                    }
                    actionButton("打开控制面板", Ds.Color2.neutralAction) {
                        ctx.controlsOpen = true
                    }
                }
            }
        }
        vif({ ctx.screenshotUri.isNotEmpty() }) {
            View {
                attr {
                    flex(1f)
                    marginTop(Ds.Space.sm)
                    borderRadius(Ds.Radius.control)
                    backgroundColor(Ds.Color2.bg)
                }
                Image {
                    attr {
                        src(ctx.screenshotUri)
                        flex(1f)
                    }
                }
                // 整块可点：点哪儿都能放大
                event { click { ctx.shotFullscreen = true } }
            }
        }
    }
}
