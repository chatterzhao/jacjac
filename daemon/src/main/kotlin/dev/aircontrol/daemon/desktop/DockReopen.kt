package dev.aircontrol.daemon.desktop

import java.nio.file.Path

/**
 * **点 Dock 图标 ⇒ 打开服务端面板** ✓（2026-10-26 加 ✓，**用户实测点名** ✓✓）。
 *
 * ## 现象（用户原话）
 * > 「**dock栏图标点击不会显示服务端页面**」 / 「**点击应该显示服务端页面，现在点击不起作用**」
 *
 * 实测（我点 Dock 图标三次，窗口数量不变 ✓）：面板进程**已经没了** ✓、
 * 只剩浮窗进程 ✓ —— 而浮窗进程**从来没注册过 macOS 的 "重新打开" 事件** ✗，
 * 所以点 Dock 图标等于**什么都不发生** ✓（macOS 把 reopen 交给 app 自己处理 ✓，没人处理就静默 ✓）。
 *
 * ## 为什么用反射
 *
 * 这件事只有 macOS 的 `com.apple.eawt` 能做 ✓（`ApplicationListener.handleReopen` ✓）。
 * 它**已经废弃** ✓ 而且在非 mac 的 JDK 里**不存在** ✗ ⇒
 * 直接 import 会让 Windows/Linux 编不过 ✗ ⇒ 用反射 ✓ + `runCatching` ✓：
 * 拿不到就**只打一行日志** ✓，绝不因为它把浮窗搞挂 ✗（浮窗是用户唯一的入口 ✓）。
 *
 * ⚠️ **不要**用"轮询窗口是否存在"之类的办法替代 ✗ —— 那是在猜用户点了什么 ✓；
 *   reopen 是系统**明确告诉我们**的信号 ✓。
 *
 * @param onReopen 点图标时干什么 ✓（= 打开/抬起面板 ✓）
 * @return 装上了没有 ✓（自检/日志用 ✓）
 */
internal fun installDockReopenHandler(onReopen: () -> Unit): Boolean = runCatching {
    val appCls = Class.forName("com.apple.eawt.Application")
    val listenerCls = Class.forName("com.apple.eawt.ApplicationListener")
    val app = appCls.getMethod("getApplication").invoke(null)
    val proxy = java.lang.reflect.Proxy.newProxyInstance(
        listenerCls.classLoader,
        arrayOf(listenerCls),
    ) { _, method, _ ->
        // ⚠️ **只认 handleReopen** ✓：这个监听器还会收到 quit/about/preferences 等 ✓，
        //   那些不归我们管 ✓（返回 null = "没处理"，交回系统 ✓）。
        if (method.name == "handleReopen") {
            println("[floater] 点 Dock 图标 ⇒ 打开服务端面板 ✓")
            onReopen()
        }
        null
    }
    appCls.getMethod("addApplicationListener", listenerCls).invoke(app, proxy)
    true
}.onFailure {
    println("[floater] Dock「重新打开」事件装不上（${it.javaClass.simpleName}: ${it.message}）—— 点图标不会开面板 ✗")
}.getOrDefault(false)

/** 方便调用点读：拿 home 装一次 ✓。 */
internal fun installDockReopenFor(home: Path): Boolean =
    installDockReopenHandler { StatusFloater.openDesktop(home) }

/**
 * **把本进程的 App 拉到前台** ✓（2026-10-26 加 ✓，实测逼出来 ✓）。
 *
 * 现象：从浮窗打开面板后，面板**开在终端后面** ✗ —— 用户看不到任何反应 ✓，
 * 以为"点了没用" ✓（实测正是如此 ✓：`window.list` 有那个窗口 ✓，截图那块却是终端 ✓）。
 *
 * `com.apple.eawt.Application.requestForeground(true)` 是 macOS 官方给这种场景的入口 ✓；
 * 非 mac / 缺失 ⇒ 只打一行日志 ✓（`frame.toFront()` 那半边仍然有效 ✓）。
 */
internal fun activateApp() {
    runCatching {
        val appCls = Class.forName("com.apple.eawt.Application")
        val app = appCls.getMethod("getApplication").invoke(null)
        appCls.getMethod("requestForeground", Boolean::class.javaPrimitiveType).invoke(app, true)
    }.onFailure { println("[admin] 拉到前台失败：${it.message}") }
}
