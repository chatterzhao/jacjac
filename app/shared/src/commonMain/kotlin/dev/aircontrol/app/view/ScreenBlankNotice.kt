package dev.aircontrol.app.view

/**
 * ⭐ **「有桌面，但看不到画面」时的说法** ✓✓（2026-10-01 建 ✓）。
 *
 * ## 为什么要有这个文件 ✗✓
 *
 * 原来界面上那句话是**硬编码**的 ✓，而且只有一种：
 * > 「Server服务端**多半跑在服务或 SSH 会话里** —— 那种会话里看不到桌面。」
 *
 * ⚠️⚠️ **实测打脸** ✓（2026-10-01 ✓）：那台机器**根本没跑在 SSH 里** ✗ ——
 * **是屏幕【锁着】** ✓（`ioreg` 里 `IOConsoleLocked=true` ✓）。
 * ⇒ **用户照那句话去查 SSH** ✗ **什么也查不到** ✓；
 * **而真正该做的只有一件事：解锁** ✓。
 *
 * ⇒ **说法必须由【原因】决定** ✓，而**原因由 Server服务端探** ✓
 * （**只有它那台机器知道** ✓，客户端猜不出来 ✗）。
 *
 * ## ⚠️ 三条规矩（都是拿教训换的 ✓）
 *
 * 1. **不知道就说不知道** ✗✓ —— 认不出来时**只报「看不到画面」** ✓，
 *    **绝不编一个像模像样的原因** ✗（这一条正是上面那个教训 ✓）。
 * 2. **要告诉用户【下一步做什么】** ✓ —— 只说"看不到"等于没说 ✓。
 * 3. **别把用户往错的方向带** ✗✓ —— 锁屏就别说 SSH ✓；这两件事的解法完全不同 ✓。
 *
 * 判据：`ScreenBlankNoticeTest` ✓（纯函数 ✓，两端共用 ✓）。
 */
data class ScreenBlankNotice(
    val title: String,
    val body: String,
    val hint: String,
)

/**
 * **线上约定的原因码** ✓（与 daemon 侧 `Capabilities.screenBlankReason` 逐字一致 ✓）。
 *
 * ⚠️ **认不出来的一律落到 [UNKNOWN]** ✓ —— **不硬猜** ✗。
 */
object ScreenBlankReason {
    /** 屏幕锁着 ⇒ **解锁就能看** ✓。 */
    const val LOCKED = "locked"

    /** 没有图形会话（SSH / 服务里跑的 ✓）。 */
    const val NO_SESSION = "no-session"

    /** 采到纯色，但**说不清为什么** ✓。 */
    const val UNKNOWN = "unknown"
}

/**
 * **原因 → 说法** ✓（[kind] 用来区分两处不同的界面 ✓）。
 *
 * ## 为什么两处要分开 ✗
 *
 * 「屏幕」视图和「截图」视图**问的是同一件事** ✓，但**用户此刻想干的不一样** ✓：
 * 一个是"我想看画面" ✓，一个是"我想截一张图" ✓ ——
 * ⇒ **正文和后缀各说各的** ✓（标题也一样 ✓），**但原因和下一步是一致的** ✓。
 */
enum class ScreenBlankPane {
    /** 「屏幕」视图（看实时画面 ✓）。 */
    LIVE,

    /** 「截图」视图（看一张静态图 ✓）。 */
    SHOT,
}

/**
 * 把 [reason] 翻成一句**说得准、还告诉人怎么办**的话 ✓。
 *
 * [reason] 传空串（老 Server服务端 ✓）或认不出来 ⇒ **按"不知道"处理** ✓（**不硬猜** ✗）。
 */
fun screenBlankNotice(kind: ScreenBlankPane, reason: String): ScreenBlankNotice = when (reason) {
    ScreenBlankReason.LOCKED -> ScreenBlankNotice(
        // ⚠️ **"锁屏"两个字要出现** ✗✓ —— 用户一看到就能对上自己眼前那台电脑 ✓。
        title = if (kind == ScreenBlankPane.SHOT) "屏幕锁着，截出来是空的" else "屏幕锁着，看不到画面",
        // ⚠️ **必须点明"跟 SSH / 服务会话无关"** ✗✓ ——
        //   因为**上一版就是这么误导人的** ✓，而那句话可能还在用户脑子里 ✓。
        body = "那台电脑**屏幕锁着** —— 锁屏时采不到桌面（跟 SSH / 服务会话**无关**）。",
        hint = "解锁那台电脑，画面就出来了",
    )
    ScreenBlankReason.NO_SESSION -> ScreenBlankNotice(
        title = if (kind == ScreenBlankPane.SHOT) "看到的会是空白画面" else "有桌面，但看不到画面",
        body = "Server服务端跑在**没有图形会话**的地方（SSH、后台服务）—— 那里看不到桌面。",
        hint = "在那台机器的**桌面上**直接启动Server服务端",
    )
    // ⚠️⚠️ **认不出来就说认不出来** ✗✓（**这条是拿"锁屏被说成 SSH"换来的** ✓）——
    //   老 Server服务端没有这个字段 ✓，也会落到这里 ✓ ⇒ 对它们**行为与从前**不同了 ✓，
    //   而**那是变好** ✓：从前那句是**没根据的断言** ✗，现在这句是**诚实的描述** ✓。
    else -> ScreenBlankNotice(
        title = if (kind == ScreenBlankPane.SHOT) "看到的会是空白画面" else "有桌面，但看不到画面",
        body = "采到的是**一整块纯色** —— 桌面上没有东西可采（具体原因这台Server服务端说不清）。",
        hint = "先看看那台电脑的屏幕是不是锁着；不是的话，在它桌面上重启Server服务端试试",
    )
}
