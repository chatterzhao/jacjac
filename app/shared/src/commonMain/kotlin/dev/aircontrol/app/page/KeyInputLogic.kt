package dev.aircontrol.app.page

// ⚠️ **这一段是从 `ConsolePage.kt` 里的 `ConsoleCtx` 搬出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬的是 `noteFocus`（17 行 ✓）—— 它是 `ConsoleCtx` 的一个方法 ✓，
// ★ 现在它是【顶层扩展函数】✓：`internal fun ConsoleCtx.noteFocus()` ✓
//
// ★★ **调用点一个字都没改** ✗✓ —— `ctx.xxx()` 照样调得到 ✓（隐式 `this` 仍解析到接收者 ✓）。
// ⚠️ 唯一的改动：它用到的 `ConsoleCtx` 私有成员放开了成 `internal` ✓（跨文件要可见 ✓）。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。



internal fun ConsoleCtx.noteFocus(which: String) {
    // ⚠️⚠️ **键盘一起来就把 ☰ 面板收掉** ✓✓（2026-09-26 实测逼出来的 ✓）：
    // 面板 + 键盘同时占着，纵向会被挤扁到画面区只剩 **258** 高（app 自报几何实测 ✓），
    // **输入框那一行直接看不见** ✗ —— 而"打字"恰恰是键盘已经起来的时刻 ✓，
    // 这时候面板既没用、又碍事 ✓。收掉它，输入行和面板区就都回来了 ✓。
    controlsOpen = false
    if (focusedPane == which) return
    focusedPane = which
    // ⚠️ **三【个【目标【了】✗✓**（2026-09-28 修 ✓ ÷ 见 §312 ✗ 的"**指示器【撒谎 ✗"✗ ✓）——
    //   原来只有两种 ⇒ **往【转录【里【打字【时【【【它还【写【着 `键盘输入 → 终端 ✔ ✗` ✗**（**实测 ✓**）⇒
    //   ⭐ **一个【撒谎【的【指示器【比【没有【指示器【更糟 ✓**（**它【会【让【人【判断【错 ✓**）✗。
    status = when (which) {
        "terminal" -> "键盘输入 → 终端 ✓"
        "screen" -> "键盘输入 → 屏幕区 ✓"
        else -> "键盘输入 → 转录 ✓"
    }
}

internal fun ConsoleCtx.toggleModifier(name: String, lock: Boolean = false) {
    terminalRef?.view?.setModifier(name, if (lock) "lock" else "tap")
}

internal fun ConsoleCtx.showKeyboard() {
    // ⭐ 终端要键盘 ⇒ 记下"键盘归终端" ✓（第 4 条焦点可见性 ✓，见 [noteFocus] ✓）
    noteFocus("terminal")
    runCatching { terminalRef?.view?.showKeyboard() }
}

internal fun ConsoleCtx.onKey(key: String) {
    // ⭐ **按终端的键 = 焦点归终端** ✓✓（2026-09-26 加 ✓，补上"点终端区不切焦点"的缺口 ✓）：
    // 用户的原话是「最后焦点点那边输入在哪边」✓ —— 往终端按键就是最明确的"我在跟终端说话" ✓。
    noteFocus("terminal")
    terminalRef?.view?.sendKey(key)
}
