package dev.aircontrol.daemon

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * 实例目录"从外面指"的那两个口子 ✓（2026-10-02 加 ✓）。
 *
 * ## 为什么会有这一族用例（真事 ✓）
 *
 * 2026-10-02 在 Windows 上逮到：两个跑了**一个多小时**的测试 worker 占着 8080 ✗，
 * 而用户真实的 `~/.aircontrol` 里 `service.pid` / `admin.pid` / `connect.txt`
 * **被写成了那两个测试进程的 pid** ✗✓ —— 根因是"只有 `AcpWiringE2ETest` 记得
 * `InstanceHome.set(临时目录)`，其余起 `DaemonServer` 的用例都没设" ✓。
 *
 * ⇒ 修法不是"提醒大家记得调 set()" ✗（二十来个类，逐个加必然漏 ✓），
 * 而是**给一个从外面统一兜住的口子** ✓：`daemon/build.gradle.kts` 的 `tasks.test`
 * 里设 `aircontrol.home` ✓ ⇒ 测试 JVM 默认就落在临时目录 ✓。
 *
 * 下面第三条就是那个"**绕不过**"的守卫 ✓：谁把 Gradle 里那行删了，它立刻红 ✓。
 */
class InstanceHomeTest {

    private val key = "aircontrol.home"

    private fun withProperty(value: String?, block: () -> Unit) {
        val saved = System.getProperty(key)
        try {
            if (value == null) System.clearProperty(key) else System.setProperty(key, value)
            block()
        } finally {
            if (saved == null) System.clearProperty(key) else System.setProperty(key, saved)
        }
    }

    /** ★ 设了系统属性 ⇒ 就用它 ✓（测试/CI 靠这一条落到各自的临时目录 ✓）。 */
    @Test
    fun `系统属性优先于 用户家目录`() {
        val want = Path.of(System.getProperty("java.io.tmpdir"), "ac-home-test-${System.nanoTime()}")
        withProperty(want.toString()) {
            assertEquals(want, defaultInstanceHome(), "设了 aircontrol.home 就该用它 ✓")
        }
    }

    /** ★ 没设 ⇒ **还是 `~/.aircontrol`** ✓ —— 发布版的行为一点没变 ✓。 */
    @Test
    fun `没设就还是用户家目录下的 aircontrol`() {
        withProperty(null) {
            // ⚠️ 只验"属性这条路不生效" ✓：环境变量 AIRCONTROL_HOME 本进程里改不了 ✓，
            //    所以先把"属性为空时不该返回别的玩意"这件事钉住 ✓。
            val p = defaultInstanceHome()
            val real = Path.of(System.getProperty("user.home"), ".aircontrol")
            if (System.getenv("AIRCONTROL_HOME").isNullOrBlank()) {
                assertEquals(real, p, "两个口子都没设 ⇒ 必须还是 ~/.aircontrol ✓（发布版行为不变 ✓）")
            }
        }
    }

    /**
     * ★★ **绕不过的守卫** ✓✓：测试 JVM 里默认的实例目录**绝不能**是用户真实那个 ✗。
     *
     * 谁把 `daemon/build.gradle.kts` 里那行 `systemProperty("aircontrol.home", …)` 删了，
     * 这条立刻红 ✓ —— 不用再指望"下次记得" ✓。
     */
    @Test
    fun `测试 JVM 默认不是用户真实那个实例目录`() {
        val real = Path.of(System.getProperty("user.home"), ".aircontrol")
        assertNotEquals(
            real, defaultInstanceHome(),
            "测试必须被隔离到临时目录 ✗ —— 见 daemon/build.gradle.kts 的 tasks.test " +
                "里那条 systemProperty(\"aircontrol.home\", …) ✓",
        )
    }
}
