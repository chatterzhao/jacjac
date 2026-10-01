package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.AdminWindow
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * **"已经开着就直接打开之前那个"** ✓✓（2026-09-25 加，用户实测反馈逼出来的 ✓）。
 *
 * 用户原话 ✓："Server服务端启动的时候应该会检查是否有应用已经启动 ✓，已经启动直接打开之前的 ✓ ——
 * 这是所有应用的逻辑吧 ✓，现在我看会打开**多个Server服务端，并行运行着**，这很迷惑" ✓。
 *
 * 这里钉住四件事 ✓（都是"下次别再退化"的那种 ✓）：
 * ① 没人在 → `NONE` ✓ **并且把自己记下** ✓（不记的话下次就不知道有人在 ✓）
 * ② 记的是**活 pid** → **不是 `NONE`** ✓（调用方据此**不再开新窗口** ✓）
 * ③ 记的是**死 pid** → `NONE` ✓（不然一个崩溃残留会把程序永远锁在"已经开着" ✗）
 * ④ ⚠️ **"抬起来了"和"有人在"要分得开** ✗✓（2026-09-26 改 ✓）：
 *    测试环境里**没有真窗口** ✓ → 只能是 `RUNNING` ✓，**绝不能是 `RAISED`** ✗
 *   （以前是 `Boolean` ✓，Windows 上照样打印"已经抬到前面了" ✓，而屏幕上什么都没发生 ✗ ——
 *     "看起来成功了"是这项目最忌讳的一类 ✓）。
 *
 * ⚠️ 测试环境里 `java.launcher.path` 是空的 ✓ → macOS 那步 `open -a` 会**安静地不做** ✓✓。
 */
class AdminWindowSingleInstanceTest {

    @Test
    fun `没有别人在跑时返回 NONE`() {
        val home = Files.createTempDirectory("ac-admin-lock")
        assertEquals(AdminWindow.Existing.NONE, AdminWindow.raiseExistingIfAny(home), "第一次进来不该说「已经有人」✗")
        // ⚠️ **这里不再断言"顺手把自己记下了"** ✗✓（2026-09-26 改 ✓）：
        // 登记已经**从"看"里拆出去**了 ✓（见 `AdminWindow.register` ✓）——
        // 因为服务进程也会调 `raiseExistingIfAny`（终端里按 `a` ✓），
        // 让它顺手登记就会把**服务的 pid** 记成"窗口在跑" ✗ →
        // 窗口关掉之后用户**再也打不开**面板 ✗（真机踩到 ✓）。
        assertEquals(
            false,
            home.resolve(AdminWindow.WINDOW_LOCK).toFile().isFile,
            "「看」这一步不该写锁 ✗ —— 登记是Server服务端窗口自己的事 ✓",
        )
    }

    /** 登记那一步（只有**Server服务端窗口自己**该调 ✓）：写出自己的 pid ✓，而且退出时会清掉 ✓。 */
    @Test
    fun `register 写出自己的 pid`() {
        val home = Files.createTempDirectory("ac-admin-lock-reg")
        AdminWindow.register(home)
        val lock = home.resolve(AdminWindow.WINDOW_LOCK).toFile()
        assertEquals(true, lock.isFile, "register 必须把自己记下 ✗（不然下次就不知道有人在 ✓）")
        assertEquals(
            ProcessHandle.current().pid().toString(),
            lock.readText().trim(),
            "记的应该是**自己**的 pid ✓",
        )
    }

    @Test
    fun `记着活 pid 时不是 NONE，但也不能谎报抬起来了`() {
        val home = Files.createTempDirectory("ac-admin-lock2")
        home.resolve(AdminWindow.WINDOW_LOCK).toFile()
            .writeText(ProcessHandle.current().pid().toString())
        val r = AdminWindow.raiseExistingIfAny(home)
        assertEquals(
            true,
            r != AdminWindow.Existing.NONE,
            "有人活着就该说「有人在」✓（调用方别再开窗口 ✓）",
        )
        // 这条是新的判据 ✓：没有真窗口可抬时**必须**是 RUNNING ✓ ——
        // 说 RAISED 就是谎报 ✓（Windows 上那句假话就是这么来的 ✓）。
        assertEquals(AdminWindow.Existing.RUNNING, r, "测试环境里没有真窗口，不能报「已抬到前台」✗")
    }

    @Test
    fun `记着死 pid 时返回 NONE`() {
        val home = Files.createTempDirectory("ac-admin-lock3")
        // 挑一个几乎不可能存在的 pid ✓（Linux/macOS 的 pid 上限远小于它 ✓）
        home.resolve(AdminWindow.WINDOW_LOCK).toFile().writeText("999999999")
        assertEquals(
            AdminWindow.Existing.NONE,
            AdminWindow.raiseExistingIfAny(home),
            "崩过一次留下的死 pid 不该把程序永远锁住 ✗",
        )
    }
}
