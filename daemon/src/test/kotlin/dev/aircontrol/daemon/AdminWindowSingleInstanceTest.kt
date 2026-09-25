package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.AdminWindow
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **"已经开着就直接打开之前那个"** ✓✓（2026-09-25 加，用户实测反馈逼出来的 ✓）。
 *
 * 用户原话 ✓："服务端启动的时候应该会检查是否有应用已经启动 ✓，已经启动直接打开之前的 ✓ ——
 * 这是所有应用的逻辑吧 ✓，现在我看会打开**多个服务端，并行运行着**，这很迷惑" ✓。
 *
 * 这里钉住三件事 ✓（都是"下次别再退化"的那种 ✓）：
 * ① 没人在 → 返回 false ✓ **并且把自己记下** ✓（不记的话下次就不知道有人在 ✓）
 * ② 记的是**活 pid** → 返回 true ✓（调用方据此**不再开新窗口** ✓）
 * ③ 记的是**死 pid** → 返回 false ✓（不然一个崩溃残留会把程序永远锁在"已经开着" ✗）
 *
 * ⚠️ 测试环境里 `java.launcher.path` 是空的 ✓ → 抬窗口那一步会**安静地不做** ✓
 *（`bundlePath()` 返回 null ✓）—— 所以这些用例不会真的去 `open -a` 别的东西 ✓✓。
 */
class AdminWindowSingleInstanceTest {

    @Test
    fun `没有别人在跑时返回 false 并把自己记下`() {
        val home = Files.createTempDirectory("ac-admin-lock")
        assertFalse(AdminWindow.raiseExistingIfAny(home), "第一次进来不该说「已经有人」✗")
        val lock = home.resolve(AdminWindow.WINDOW_LOCK).toFile()
        assertTrue(lock.isFile, "必须把自己记下 ✗（不然下次就不知道有人在 ✓）")
        assertTrue(
            lock.readText().trim() == ProcessHandle.current().pid().toString(),
            "记的应该是自己的 pid ✓，实际是：${lock.readText().trim()}",
        )
    }

    @Test
    fun `记着活 pid 时返回 true`() {
        val home = Files.createTempDirectory("ac-admin-lock2")
        home.resolve(AdminWindow.WINDOW_LOCK).toFile()
            .writeText(ProcessHandle.current().pid().toString())
        assertTrue(AdminWindow.raiseExistingIfAny(home), "有人活着就该说「有人在」✓（调用方别再开窗口 ✓）")
    }

    @Test
    fun `记着死 pid 时返回 false`() {
        val home = Files.createTempDirectory("ac-admin-lock3")
        // 挑一个几乎不可能存在的 pid ✓（Linux/macOS 的 pid 上限远小于它 ✓）
        home.resolve(AdminWindow.WINDOW_LOCK).toFile().writeText("999999999")
        assertFalse(
            AdminWindow.raiseExistingIfAny(home),
            "崩过一次留下的死 pid 不该把程序永远锁住 ✗",
        )
    }
}
