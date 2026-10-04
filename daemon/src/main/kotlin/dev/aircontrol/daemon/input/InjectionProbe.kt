package dev.aircontrol.daemon.input

import dev.aircontrol.daemon.input.MacHostInput.CGPoint

// ⚠️ **从 `MacHostInput.kt` 的 `MacHostInput` 里搬出来的** ✗✓。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`MacHostInput.xxx()` 照样调 ✓）。



    internal fun MacHostInput.injectionProbe(): String {
    val lib = cg ?: return "注入自二分：加载 CoreGraphics 失败 ✗"
    val (w, h) = screen ?: return "注入自二分：拿不到屏幕尺寸 ✗"
    fun cur(): CGPoint? = runCatching { lib.CGEventGetLocation(lib.CGEventCreate(null)) }.getOrNull()
    fun at(): String = cur()?.let { "(${it.x.toInt()},${it.y.toInt()})" } ?: "(读不到 ✗)"
    fun moved(tx: Double, ty: Double): String = cur()?.let {
        if (kotlin.math.abs(it.x - tx) <= 2 && kotlin.math.abs(it.y - ty) <= 2) "✓ 动了" else "✗ 没动"
    } ?: "✗ 读不到"
    val sb = StringBuilder()
    sb.append("── macOS 注入自二分 ──\n")
    sb.append("屏幕 ${w}x$h；trusted=${isTrusted()}\n")
    sb.append("起点：").append(at()).append("\n")

    // ── 先验证【结构体内存到底写对没有】✓✓ —— 这条能把两种成因彻底分开 ✓
    val chk = CGPoint.ByValue().also { it.x = 12.5; it.y = 34.5 }
    chk.write()
    val bx = chk.pointer.getDouble(0L); val by = chk.pointer.getDouble(8L)
    sb.append("V0 结构体内存：x=$bx y=$by → ")
        .append(if (bx == 12.5 && by == 34.5) "写对了 ✓ ⇒ 若事件仍为 null，锅在 ABI ✗\n"
                else "**没写对** ✗ ⇒ 锅在 write/映射 ✗\n")

    // ── V1 对照：warp（两个 double ✓，已知可用 ✓）
    lib.CGWarpMouseCursorPosition(300.0, 300.0); Thread.sleep(120)
    val rc1 = lib.CGWarpMouseCursorPosition(320.0, 320.0); Thread.sleep(120)
    sb.append("V1 CGWarpMouseCursorPosition(320,320) rc=$rc1 → ").append(at()).append(' ').append(moved(320.0, 320.0)).append("\n")

    // ── V2 结构体造事件（当前产品用的写法 ✗）
    val pt = CGPoint().also { it.x = 340.0; it.y = 340.0 }
    val v2 = runCatching { mouseEvent(lib, kCGEventMouseMoved, pt, 0) }.getOrNull()
    sb.append("V2 CGEventCreateMouseEvent(结构体) → ").append(if (v2 == null) "**null** ✗" else "非 null ✓").append('\n')
    if (v2 != null) { post(lib, v2); Thread.sleep(150); sb.append("     post 后 ").append(at()).append(' ').append(moved(340.0, 340.0)).append("\n") }

    // ── V3 CGEventCreate(null)（无参 ✓ 已知可用 ✓）
    val v3 = runCatching { lib.CGEventCreate(null) }.getOrNull()
    sb.append("V3 CGEventCreate(null) → ").append(if (v3 == null) "null ✗" else "非 null ✓").append('\n')

    // ── V4 键盘事件（全标量 ✓ 已知可用 ✓）
    val v4 = runCatching { lib.CGEventCreateKeyboardEvent(null, 0x30.toShort(), true) }.getOrNull()
    sb.append("V4 CGEventCreateKeyboardEvent(标量) → ").append(if (v4 == null) "null ✗" else "非 null ✓").append('\n')
    if (v4 != null) { post(lib, v4); val d = runCatching { lib.CGEventCreateKeyboardEvent(null, 0x30.toShort(), false) }.getOrNull(); if (d != null) post(lib, d) }

    // ── V5 滚轮（全标量 ✓ 产品在用的另一条 ✓）
    val v5 = runCatching { lib.CGEventCreateScrollWheelEvent2(null, 1, 1, 3, 0, 0) }.getOrNull()
    sb.append("V5 CGEventCreateScrollWheelEvent2(标量) → ").append(if (v5 == null) "null ✗" else "非 null ✓").append('\n')

    // ── V6 ⭐ 用 V3 造出来的事件，标量设类型 + 结构体设坐标（绕开 CreateMouseEvent ✗）
    if (v3 != null) {
        val setType = runCatching { lib.CGEventSetType(v3, kCGEventMouseMoved); "调用了 ✓" }
            .getOrElse { "**这个符号不存在** ✗（${it::class.simpleName}）" }
        sb.append("V6a CGEventSetType → ").append(setType).append('\n')
        val loc = CGPoint.ByValue().also { it.x = 360.0; it.y = 360.0 }
        val setLoc = runCatching { loc.write(); lib.CGEventSetLocation(v3, loc); "调用了 ✓" }
            .getOrElse { "抛了 ✗（${it::class.simpleName}）" }
        sb.append("V6b CGEventSetLocation → ").append(setLoc).append('\n')
        post(lib, v3); Thread.sleep(150)
        sb.append("     post 后 ").append(at()).append(' ').append(moved(360.0, 360.0)).append("\n")
    }

    // ── V7 换一个 tap 发 V2 那个事件（若 V2 造出来了 ✓）
    if (v2 != null) {
        val p2 = CGPoint().also { it.x = 380.0; it.y = 380.0 }
        val e2 = runCatching { mouseEvent(lib, kCGEventMouseMoved, p2, 0) }.getOrNull()
        if (e2 != null) { runCatching { lib.CGEventPost(kCGSessionEventTap, e2); lib.CFRelease(e2) }; Thread.sleep(150) }
        sb.append("V7 用 kCGSessionEventTap 发 → ").append(at()).append(' ').append(moved(380.0, 380.0)).append("\n")
    }
    // ── V8 ⭐ **线程假设** ✓✓：启动时那次自检跑在"状态快照线程"上 ✗、拿到的却是 null ✗，
    //         而同一个进程里主线程的 V2 是好的 ✓ —— 所以把同一段代码**放到别的线程**再跑一次 ✓。
    //         通了 ⇒ 锅在"哪条线程"✓；一样好 ⇒ 线程无关 ✓（那再看时序 ✓）。
    val fromOther = java.util.concurrent.atomic.AtomicReference<String>("(没跑)")
    val t = Thread {
        val pt2 = CGPoint().also { it.x = 420.0; it.y = 420.0 }
        val e = runCatching { mouseEvent(lib, kCGEventMouseMoved, pt2, 0) }.getOrNull()
        fromOther.set(if (e == null) "**null** ✗（这条线程上造不出来 ✓）" else {
            post(lib, e); Thread.sleep(150)
            "非 null ✓ → " + at() + " " + moved(420.0, 420.0)
        })
    }
    t.isDaemon = true; t.start(); t.join(2000)
    sb.append("V8 在另一条线程上造同样的事件 → ").append(fromOther.get()).append('\n')

    // 收尾：挪回去一点 ✓
    lib.CGWarpMouseCursorPosition(600.0, 400.0)
    return sb.toString()
}


    internal fun MacHostInput.probeInjection(): Boolean? =
    runCatching {
        val lib = cg ?: return@runCatching null
        val bounds = screen ?: return@runCatching null
        if (!isTrusted()) return@runCatching false
        val current = lib.CGEventGetLocation(lib.CGEventCreate(null))
        if (current.x <= 0.0 && current.y <= 0.0) return@runCatching null
        // ⚠️ **位移要够大、判定要拿"起点"比** ✗✓（2026-09-25 修，第一版在这儿栽了 ✓）：
        // 第一版挪 **1 像素**、判定写成"和**目标**差 < 2" ✓ → `|473-474| = 1 < 2` ✓ →
        // **明明没动也判成"真能注入"** ✗✓（假阳性 ✓，而且日志把实测坐标打出来了 ✓，
        // 是那句"真能注入"和实测数字自相矛盾才露的馅 ✓）。
        // 现在：**挪 5 像素** ✓（够判定 ✓、肉眼几乎看不出 ✓），判定用**离起点走了多远** ✓。
        val delta = 5.0
        val target = CGPoint().apply {
            x = if (current.x + delta < bounds.first) current.x + delta else current.x - delta
            y = current.y
        }
        // ⭐⭐ **逐段自白** ✓✓（2026-09-26 加）：光标到底动没动，前面已经排除了权限、
        // 启动身份、常量、tap、签名 ✓（同一条启动路径里 Swift 能注入 ✓）——
        // 剩下的可能就是"**JNA 究竟把什么递给了系统**" ✗，所以把中间量全打出来 ✓。
        val ev = mouseEvent(lib, kCGEventMouseMoved, target, 0)
        val evPoint = if (ev != null) lib.CGEventGetLocation(ev) else null
        println(
            "[daemon] 注入自白：事件=${if (ev == null) "**null（根本没造出来）**" else "非 null ✓"}" +
                "；事件里的坐标=(${evPoint?.x?.toInt()},${evPoint?.y?.toInt()})" +
                "；期望=(${target.x.toInt()},${target.y.toInt()})",
        )
        post(lib, ev)
        Thread.sleep(40)
        val after = lib.CGEventGetLocation(lib.CGEventCreate(null))
        // 对照路径 ✓：`CGWarpMouseCursorPosition`（不经过事件队列 ✓）
        val warpRc = lib.CGWarpMouseCursorPosition(target.x, target.y)
        Thread.sleep(40)
        val afterWarp = lib.CGEventGetLocation(lib.CGEventCreate(null))
        val warpMoved = HostInput.injectionMoved(current.x, current.y, afterWarp.x, afterWarp.y, delta)
        println(
            "[daemon] 注入对照：CGWarpMouseCursorPosition 返回=$warpRc" +
                "（0=成功 ✓）→ 实测 (${afterWarp.x.toInt()},${afterWarp.y.toInt()}) → " +
                if (warpMoved) "**它动了 ✓ → 所以锅在「发事件」那一步** ✗" else "它也没动 ✗ → 锅在更底层 ✗",
        )
        if (warpMoved) {
            // 挪回去 ✓（用同一条路径 ✓）
            lib.CGWarpMouseCursorPosition(current.x, current.y)
            Thread.sleep(30)
        }
        // 挪回去 ✓（不管成没成，都试着恢复原样 ✓）
        post(lib, mouseEvent(lib, kCGEventMouseMoved, current, 0))
        // ⚠️⚠️ **判定改成"离目标多近"** ✓✓（2026-09-26 改，实测逼出来的 ✓）：
        // 原来的 `injectionMoved` 是拿"**离起点走没走开**"判的 ✓ —— 实测出现过
        // 实测 `(559,810)`、目标 `(560,809)`（**只差 1 像素** ✓✓）却被判成"没动" ✗
        // （因为离起点才 ~4 像素 ✓）。**判据写歪了，就会把"能用"说成"不能用"** ✗✓。
        // 现在：**落在目标 ±3 像素内就算成功** ✓（这才直接对应"事件到没到它该到的地方" ✓）。
        val moved = kotlin.math.abs(after.x - target.x) <= 3.0 &&
            kotlin.math.abs(after.y - target.y) <= 3.0
        println(
            "[daemon] 注入自检：光标 (${current.x.toInt()},${current.y.toInt()}) → " +
                "期望 (${target.x.toInt()},${target.y.toInt()}) → 实测 (${after.x.toInt()},${after.y.toInt()})" +
                " → ${if (moved) "真能注入 ✓" else "投不进去 ✗（系统说已授权，但事件不生效 ✓）"}",
        )
        moved
    }.getOrNull()


    internal fun MacHostInput.cursorSelfTest(): String {
    return try {
        val lib = cg ?: return ""
        val bounds = screen ?: return ""
        if (!isTrusted()) return "光标自检：**没有辅助功能权限** ✗ ⇒ 点不动也打不了字 ✓"
        val before = lib.CGEventGetLocation(lib.CGEventCreate(null))
        if (before.x <= 0.0 && before.y <= 0.0) return ""
        val delta = 5.0
        val target = CGPoint().apply {
            x = if (before.x + delta < bounds.first) before.x + delta else before.x - delta
            y = before.y
        }
        val rc = lib.CGWarpMouseCursorPosition(target.x, target.y)
        Thread.sleep(40)
        val after = lib.CGEventGetLocation(lib.CGEventCreate(null))
        // ⚠️ 挪回去 ✓ —— 自检不该在用户屏幕上留痕 ✓。
        lib.CGWarpMouseCursorPosition(before.x, before.y)
        val moved = HostInput.injectionMoved(before.x, before.y, after.x, after.y, delta)
        "光标自检：(${before.x.toInt()},${before.y.toInt()})" +
            " → 期望 (${target.x.toInt()},${target.y.toInt()})" +
            " → 实测 (${after.x.toInt()},${after.y.toInt()})" +
            "（rc=$rc）→ " +
            if (moved) "**真能注入** ✓" else "**没动** ✗（点了也不会有反应）"
    } catch (e: Exception) {
        "" // 拿不到就别冒充 ✓
    }
}


    internal fun MacHostInput.queryForeground(): String {
    return try {
        val p = ProcessBuilder(
            "osascript", "-e",
            "tell application \"System Events\" to get name of first " +
                "application process whose frontmost is true",
        ).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
        p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
        if (out.isEmpty()) {
            ""
        } else {
            // ⚠️⚠️ **这段字是【给用户看的** ✗✓**】** —— `Main.kt:2198` 把它塞进状态帧 ✓，
            //   App 那一行**原样显示** ✓（`ConsolePage.kt` 的 `screenForeground` ✓）
            //   ⇒ **不许带 markdown 的 `**`** ✗：它不会被渲染 ✓，会**原样露出星号** ✓
            //   （2026-10-02 在 iOS 的 App Store 截图上就是这么露的 ✗✓）；
            //   `✓`／`✗` 那套是**文档**的记号 ✗，同样别带到这儿 ✓。
            "前台窗口：$out —— 键盘会注进这里，" +
                "不是你在 AirControl 里看到的那个终端"
        }
    } catch (e: Exception) {
        "" // 拿不到就别冒充 ✓（调用方会跳过这一行 ✓）
    }
}
