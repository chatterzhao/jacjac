package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `terminalPane` —— 终端视图（VT 字节流 + 终端模拟器 ✓，
// 设计见 `docs/terminal-pipe-design.md` ✓）。
//
// ⚠️ 除了下面两条【必要的最小改动】，函数体一个字没动 ✗：
//   ① `private` → `internal` ✓ —— 跨文件要可见 ✓
//      （新文件放在**同一个 package** 里 ✓ ⇒ 类型引用一条都不用改 ✓✓）
//   ② 把它用到的 `import` 原样搬过来 ✓
//
// ⚠️ **不要**把别的函数顺手也挪进来 ✗ —— 一次只搬一个 ✓，一步一提交 ✓，
//    这样任何一步坏了都能单独 `git revert` ✓。
//
// ⚠️ 判据是【截图】✗ 不是「编译过」✓ —— 重构要能说出「界面一个字不变」✓。

import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Text
import dev.aircontrol.app.design.Ds
import dev.aircontrol.app.store.loadDeviceToken
import dev.aircontrol.app.store.loadOrCreateDeviceId
import dev.aircontrol.app.view.AirTerminal


/**
 * 终端视图（VT 字节流 + 终端模拟器，见 docs/terminal-pipe-design.md）。
 *
 * 抽成函数是为了让三个视图在任意布局组合下复用同一份定义——
 * 可见性由外层 `vif` 控制，子树会重建，所以 [gapRight] 这种普通参数在这里是安全的。
 */
internal fun ViewContainer<*, *>.terminalPane(
    ctx: ConsoleCtx,
    gapRight: Boolean = false,
    flex: Float = 1f,
) {
    // 没有 tmux → 没有会话 → 终端必然是空白的。
    // 说清原因，而不是让用户对着空白等。
    //
    // ⚠️ 注意用的词是**会话**不是"终端" —— 因为连接是好的、命令也能发，
    // 缺的只是"会话管理"。说"终端用不了"会把人吓跑。
    // ⚠️⚠️ **没有 tmux 也要把终端给出来** ✓✓（2026-09-25 修，**Windows 真机实测** ✓）：
    // 原来这里在 `!executorHasTmux` 时**只显示一整屏空状态** ✗ ——
    // 但Server服务端**本来就有裸 shell 降级** ✓（`PtySession(bareShellCommand())` ✓；
    // 日志原话「没有 tmux，降级为裸 shell（无断线保持）」✓，那边注释还写着"换成裸登录 shell 就能用" ✓），
    // Client客户端却把这条路**堵死**了 ✗ → Windows 用户看到「没有会话可显示」✓，以为终端不能用 ✗。
    // 现在：**终端照给** ✓（裸 shell 能用 ✓），只在顶上留一句提示说清代价 ✓。
    vif({ !ctx.executorHasTmux }) {
        Text {
            attr {
                text("Server服务端没有 tmux：会话随Server服务端起落，但终端可以正常用")
                fontSize(Ds.Type.caption)
                color(Ds.Color2.textDim)
                marginTop(Ds.Space.xs)
            }
        }
    }
    vif({ true }) {   // 无条件给终端 ✓（裸 shell 也能用 ✓，见上面那段注释 ✓）
    AirTerminal {
        ref { ctx.terminalRef = it }
        attr {
            flex(flex)
            marginTop(8f)
            marginRight(if (gapRight) 6f else 0f)
            // 跟着**当前设备**走：切设备即换一条终端连接
            host(ctx.activeHost)
            port(ctx.activePort)
            pin(ctx.activePin)
            // 通道认证也要带上设备令牌：连接码是一次性的，/ws 已经用掉了它
            deviceId(loadOrCreateDeviceId())
            // ⚠️ 用 ctx.tokenFor（它会订阅"令牌版本号" ✓）—— 直接 loadDeviceToken 的话，
            // 令牌**后来才存下来**时这个 attr 块不会再跑 ✗ → 终端永远拿那个被用掉的码去重试 ✗
            token(ctx.tokenFor(ctx.activeHost, ctx.activePort))
            // 断网重连期间输入硬关掉：页面可以留着看，但别把字打进死 socket。
            inputEnabled(ctx.connected && !ctx.reconnecting)
            overlayOpen(ctx.pendingConfirm != null)
            connected(ctx.connected)      // 连着时 Back 只退后台、不退出（见 AirTerminalAttr.connected ✓）
            autoReconnect(ctx.autoReconnect)   // 主动断开后不再自动重连（见该 prop 的注释 ✓）
        }
        event {
            // 通道自己的状态（「终端已连接/已断开」）单独放，
            // 不覆盖顶栏那个连接状态——两者是两件事：
            // 顶栏说的是「我和Server服务端通不通」，这条说的是「终端字节流通不通」。
            status {
                ctx.terminalStatus = it
                // ⭐⭐ **终端【自己【说"键盘【归【我" ⇒ 焦点【就【改【回【终端** ✓✓（2026-09-28 加 ✓ ÷ 见 §314 ✗）——
                //   **而【这【条【路【【【正【是【"**点【终端【画布 ✗"✗ 【走【的【那【条 ✓**：
                //   点画布 ⇒ 渲染器【弹【输入法 ⇒ **它【会【推【一【句 `键盘输入 → 终端 ✔ ✗`** ✓
                //   ⇒ **而【以前【【【没人【把【这【句【当【回【事 ⇒ `focusedPane ✗` 【还【停【在 `transcript ✗`
                //     ⇒ **表头【就【撒【谎【说【"**键盘【归【转录 ✗"✗ ✓**（**而【字【其实【进【了【终端 ✓**）✗。
                //   ⚠️ **判断【用【前缀【匹配 ✓**（**而【这【句【话【是【我们【自己【写【的 ✓ ÷ 【两【边【都【在【同【一【个【仓库【里 ✓**）。
                if (it.startsWith("键盘输入 → 终端")) ctx.focusedPane = "terminal"
            }

            modifiers {
                ctx.ctrlOn = it.ctrl
                ctx.altOn = it.alt
                ctx.shiftOn = it.shift
            }
        }
    }
    }

}
