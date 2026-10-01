package dev.aircontrol.daemon

import dev.aircontrol.daemon.screen.Capturer
import dev.aircontrol.daemon.screen.CaptureFailedException
import dev.aircontrol.daemon.screen.Capturers
import dev.aircontrol.daemon.screen.SCREEN_RECORDING_SETTINGS_URL
import dev.aircontrol.daemon.screen.explainCaptureCode
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * **"兜底"不能只是嘴上说说** ✓✓（2026-09-25 加）。
 *
 * 起因（本机 macOS 实测 ✓）：`ScreenCaptureKit` 初始化失败时，Server服务端会打印
 * 「降级 AWT Robot（原生不可用：…）」✓ —— 听起来"还能用，只是慢一点" ✓，
 * 而那条路**一帧都出不来** ✗（两次连接、各 10 秒，0 帧 0 字节 ✓）。
 * 原因：macOS 上 `Robot` 抓屏**同样要「屏幕录制」权限** ✗ —— 缺的从来不是"哪个后端" ✓。
 *
 * 这里把两件事钉住 ✓：① 兜底**抓不到就不许被选中** ✓（而且理由里要指向真正的原因 ✓）；
 * ② 抓得到但**整屏同色**时，理由要如实说 ✓（那是权限缺失的典型表现 ✓）。
 */
class CapturerFallbackTest {

    /** 抓帧就抛的假后端 ✓，用来模拟"没有屏幕录制权限"的 macOS ✓。 */
    private class ThrowingCapturer : Capturer {
        override val backend = "fake-throw"
        override val width = 640
        override val height = 360
        override fun capture(): IntArray = throw IOException("createScreenCapture 拿不到画面（缺屏幕录制权限）")
    }

    /** 能抓，但整屏一个颜色 ✓。 */
    private class UniformCapturer(private val color: Int = 0xFF000000.toInt()) : Capturer {
        override val backend = "fake-uniform"
        override val width = 4
        override val height = 2
        override fun capture(): IntArray = IntArray(width * height) { color }
    }

    private fun brokenNative(): Capturer = throw IOException("原生不可用（假装 ScreenCaptureKit 初始化失败）")

    @Test
    fun `兜底抓不到帧时，不许声称可用，而且要说清真正的原因`() {
        val e = assertFailsWith<IOException> {
            Capturers.select(640, nativeFactory = { brokenNative() }, awtFactory = { ThrowingCapturer() })
        }
        val msg = e.message.orEmpty()
        assertTrue(msg.contains("抓不到画面"), "要说清是「抓不到画面」，不能只说「降级了」✓：$msg")
        assertTrue(msg.contains("屏幕录制"), "要指向**真正的原因**（权限）✓：$msg")
    }

    @Test
    fun `兜底能抓就选它，理由里注明已经试抓过`() {
        val sel = Capturers.select(640, nativeFactory = { brokenNative() }, awtFactory = { UniformCapturer() })
        assertEquals("fake-uniform", sel.capturer.backend, "能抓就该用它 ✓")
        assertTrue(sel.reason.contains("已试抓") || sel.reason.contains("整屏同色"), "理由里要有试抓的结论 ✓：${sel.reason}")
    }

    @Test
    fun `整屏同色时要如实说（权限缺失的典型表现）`() {
        val sel = Capturers.select(640, nativeFactory = { brokenNative() }, awtFactory = { UniformCapturer() })
        assertTrue(sel.reason.contains("整屏同色"), "同色就该说出来 ✓：${sel.reason}")
        assertTrue(sel.reason.contains("屏幕录制"), "并且提示多半是权限 ✓：${sel.reason}")
    }

    @Test
    fun `不是整屏同色时，理由里不要吓唬人`() {
        val colorful = object : Capturer {
            override val backend = "fake-color"; override val width = 2; override val height = 2
            override fun capture() = intArrayOf(1, 2, 3, 4)
        }
        val sel = Capturers.select(640, nativeFactory = { brokenNative() }, awtFactory = { colorful })
        assertFalse(sel.reason.contains("整屏同色"), "有内容就别提同色 ✓：${sel.reason}")
        assertTrue(sel.reason.contains("已试抓"), "但还是该说明试抓过了 ✓：${sel.reason}")
    }

    @Test
    fun `isUniform 本身认得出同色与不同色`() {
        assertTrue(Capturers.isUniform(intArrayOf(7, 7, 7)), "全一样 = 同色 ✓")
        assertTrue(Capturers.isUniform(intArrayOf()), "空帧也算同色（没内容）✓")
        assertFalse(Capturers.isUniform(intArrayOf(7, 7, 8)), "有一个不一样就不是 ✓")
    }
}

/**
 * 原生采集错误码 → 人话 ✓✓（2026-09-25 加）。
 *
 * 起因：真机日志里只有一句 `采集失败 rc=5` ✗ —— 谁都看不懂 ✓，而它指向一个**用户自己能解决**的原因
 *（屏幕录制权限 ✓）。码是我们自己在 `.m` 里定的 ✓，所以这张翻译表可以钉死 ✓。
 */
class CaptureCodeExplainTest {

    @Test
    fun `rc=5 要说清是等画面超时，并指向屏幕录制权限`() {
        val msg = explainCaptureCode(5)
        assertTrue(msg.contains("超时"), "要说清是超时 ✓：$msg")
        assertTrue(msg.contains("屏幕录制"), "要指向真正的原因（权限）✓：$msg")
    }

    @Test
    fun `授权开着但拿不到画面时，要说清"对不上"，而不是干等`() {
        // 🔴 **真机实测补的第三种情况** ✓✓（2026-09-25）：preflight 回**真** ✓，
        // 而连续 **54 次**采集全失败 ✗（降级到 AWT 也一样 ✗）。
        // 这时候说"权限是好的、正在重试"**也是误导** ✗ —— 用户会一直等一个不会来的画面 ✓。
        val m = explainCaptureCode(5, permissionGranted = true)
        assertTrue(m.contains("对不上") || m.contains("没把画面给出来"),
            "要说清「授权开着但实际拿不到」这回事 ✓：$m")
        assertTrue(m.contains("退出再启动") || m.contains("重启"), "给一条能走的路 ✓：$m")
        assertTrue(m.contains("删掉") || m.contains("拨"), "再不行要给下一步（重加授权）✓：$m")
    }

    @Test
    fun `权限是好的时候，绝不许再叫用户去开权限`() {
        // 🔴 **这条是用户反馈换来的** ✓✓：他原话"安装过开启过还是提醒，比如屏幕录制等" ✓ ——
        // 真机实测：**权限明明是好的一样会 rc=5**（同一个二进制十几分钟前还在出帧 ✓）✗。
        // 所以才要**先问系统** ✓：权限在，就只说"画面没来、正在重试" ✓。
        val m = explainCaptureCode(5, permissionGranted = true)
        // ⚠️ 措辞在 2026-09-25 又改过一层 ✓：真机实测发现 **preflight 回真、实际照样拿不到画面** ✗
        //（连续 54 次全失败 ✓）→ 所以现在说的是"**授权显示是开着的**，但系统没把画面给出来" ✓。
        // 这条测试的**意图**没变 ✓：**不许**把人支去系统设置白跑一趟 ✗，而且要给一条能走的路 ✓。
        assertTrue(
            m.contains("授权显示是开着的") || m.contains("权限是好的"),
            "要说清「授权那边看着没问题」✓：$m",
        )
        assertFalse(m.contains("没有「屏幕录制」权限"), "**不许**说人家没权限 ✗：$m")
        assertTrue(
            m.contains("退出再启动") || m.contains("重启") || m.contains("删掉"),
            "要给一条真能走的路（重启 / 重加授权）✓：$m",
        )
    }

    @Test
    fun `权限真缺的时候才给那条路`() {
        val m = explainCaptureCode(5, permissionGranted = false)
        assertTrue(m.contains("没有「屏幕录制」权限"), "该说就得说 ✓：$m")
        assertTrue(m.contains("屏幕录制"), "带上路径 ✓：$m")
        assertTrue(m.contains("重启"), "macOS 的规矩也要说 ✓：$m")
    }

    @Test
    fun `问不出来的时候两条都说，但不指错路`() {
        val m = explainCaptureCode(5, permissionGranted = null)
        assertTrue(m.contains("屏幕录制"), "可能缺权限，要提 ✓：$m")
        assertTrue(m.contains("卡住") || m.contains("重试"), "也可能只是卡住，也要提 ✓：$m")
    }

    @Test
    fun `挂住也算软失败 —— 而且 AWT 挂过一次之后就不再选它`() {
        // 🔴 真机实测 ✓：AWT 兜底那条在授权对不上时会**挂住** ✗（不报错、不返回 ✓）→
        // 采集循环永远停在那一帧上 ✓（"没有画面、也没有任何错误" ✓，最难查的一类 ✓）。
        assertTrue(CaptureFailedException(8, "采集调用挂住了").isSoftTimeout, "rc=8（挂住）也是软的 ✓")

        // 挂了就记住 ✓：重建时 allowAwt=false → **绝不碰 AWT** ✓（用一个会记账的假工厂验 ✓）
        var awtTried = false
        val e = assertFailsWith<IOException> {
            Capturers.select(
                320,
                nativeFactory = { throw IOException("原生不可用（假装 ✗）") },
                awtFactory = { awtTried = true; throw IOException("不该走到这里 ✗") },
                allowAwt = false,
            )
        }
        assertTrue(e.message.orEmpty().contains("挂住"), "要说清为什么跳过它 ✓：${e.message}")
        assertFalse(awtTried, "**说了不用就一次都别碰** ✗（再挂一次就再漏一个线程 ✓）")
    }

    @Test
    fun `超时算软失败，别的码不算`() {
        assertTrue(CaptureFailedException(5, "等画面超时").isSoftTimeout, "rc=5 是软的 ✓")
        assertFalse(CaptureFailedException(2, "拿不到图像").isSoftTimeout, "拿不到图像不是超时 ✓")
        assertFalse(CaptureFailedException(3, "初始化失败").isSoftTimeout, "初始化失败更不是 ✓")
    }

    @Test
    fun `要说清"给完权限要重启Server服务端"`() {
        // 用户实测问出来的 ✓：系统设置里明明是开的 ✓，App 还提醒去开权限 ✗ ——
        // 一半是代码的错（状态不清零 ✓），另一半是 macOS 的规矩：已跑着的进程拿不到新权限 ✓。
        for (rc in listOf(3, 4, 5)) {
            val m = explainCaptureCode(rc)
            assertTrue(m.contains("重启"), "rc=$rc 必须告诉用户要重启Server服务端 ✓：$m")
        }
        assertFalse(explainCaptureCode(1).contains("重启"), "参数错就别扯重启 ✓")
    }

    @Test
    fun `初始化那两类也指向权限`() {
        assertTrue(explainCaptureCode(3).contains("屏幕录制"), "初始化失败多半也是权限 ✓")
        assertTrue(explainCaptureCode(4).contains("屏幕录制"), "初始化超时同理 ✓")
    }

    @Test
    fun `每个码都有话说，未知码也要带上数字`() {
        for (rc in 1..7) {
            val m = explainCaptureCode(rc)
            assertTrue(m.contains("rc=$rc"), "每个码都要带数字，好让人能搜 ✓：$m")
            assertTrue(m.length > 12, "不能是空话 ✓：$m")
        }
        assertTrue(explainCaptureCode(99).contains("rc=99"), "未知码也要带数字 ✓")
        assertFalse(explainCaptureCode(1).contains("屏幕录制"), "参数错就别赖权限 ✓")
    }
}

/**
 * 屏幕录制那一页的深链 ✓（2026-09-25 加）。
 *
 * 这类常量的风险不是逻辑 ✗，而是**打错一个字**：pane 名字写错 → `open` 照样返回 0 ✓、
 * 系统设置也可能起来 ✓，但**停在首页、不是那一页** ✗ —— 又是一种"看起来成功了" ✓。
 * 所以把关键片段钉住 ✓（真机那一步由"System Settings 进程出现"来验 ✓）。
 */
class ScreenSettingsUrlTest {

    @Test
    fun `屏幕录制那一页的深链要是对的`() {
        assertTrue(
            SCREEN_RECORDING_SETTINGS_URL.contains("Privacy_ScreenCapture"),
            "pane 名字必须精确 ✓：$SCREEN_RECORDING_SETTINGS_URL",
        )
        assertTrue(
            SCREEN_RECORDING_SETTINGS_URL.startsWith("x-apple.systempreferences:"),
            "要是系统设置能认的 scheme ✓：$SCREEN_RECORDING_SETTINGS_URL",
        )
        assertTrue(
            SCREEN_RECORDING_SETTINGS_URL != "x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility",
            "**不能抄成辅助功能那一页** ✗（那是输入用的，屏幕采集用不上）",
        )
    }
}
