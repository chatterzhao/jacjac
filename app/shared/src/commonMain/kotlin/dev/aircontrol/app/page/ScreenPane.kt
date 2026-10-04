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
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.view.AirScreen
import dev.aircontrol.app.view.ScreenBlankPane
import dev.aircontrol.app.view.screenBlankNotice


/**
 * 屏幕视图（像素通道，ADR-10）：与终端**平行**的另一条通道，控件自持 `/screen` socket。
 * 终端解释不了的东西（GUI 弹窗）看这里。
 */
internal fun ViewContainer<*, *>.screenPane(ctx: ConsoleCtx, gapRight: Boolean = false) {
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
            vif({ ctx.screenQuality == level }) { screenView(ctx, gapRight, level = level) }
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
                actionButton("重试接一次", Ds.Color2.successFill) { ctx.retryScreen() }
            }
        }
    }
}
