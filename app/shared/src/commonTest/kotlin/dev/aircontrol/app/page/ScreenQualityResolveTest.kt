package dev.aircontrol.app.page

import dev.aircontrol.app.view.ScreenQualityLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ⚠️⚠️ **"解析档位 ＋ 当场落定"的用例** ✗✓（2026-10-01 加 ✓）。
 *
 * ## 它钉的是一个【用户看得见的** ✗**】bug ✓
 *
 * **顶栏写着「画面 8fps · 标准画质」** ✓ —— **而画质开关里【只有三档** ✓**】：
 * 原画 ／ 省流 ／ 流畅** ✓ ⇒ **「标准画质」不在表里** ✗✓。
 *
 * **证据链硬的那一环在 fps 上** ✓：`ORIGINAL.levers()` 是 `maxFps = 8` ✓
 * ⇒ **它跑的就是原画** ✓ —— **却被报成一个表里没有的名字** ✗。
 *
 * ## ⚠️ 为什么它值得一条单测（而不是"去真机上跑一遍"）✗
 *
 * **我试过真机那条路** ✓：要看到那行字**得先把屏幕流打开** ✓，
 * **而走到"屏幕"那一屏**得靠那套**按归一化坐标点的 UI 测试** ✓ ——
 * **它的坐标本来就随状态漂** ✗✓（**试了两次都没走到** ✓）。
 *
 * **⇒ 一个只能靠"跑到某一屏"来验的修，等于验不了** ✗✓。
 * **⇒ 所以把这段逻辑提出来** ✓（`resolveScreenQuality` ✓，**只认两个入参 ＋ 一个写回口** ✓）。
 *
 * ## 三条判据 ✓
 *
 * 1. **存过就照存的** ✓（别自作主张改用户的档 ✓）；
 * 2. **没存过 ⇒ 落定一个【档位表里存在的** ✓**】** 值 ✓
 *    —— ⚠️ **这才是那个 bug 的要害** ✗✓：**落定的必须是"原画/省流/流畅"之一** ✓，
 *    **不能是"标准画质"那种只在状态栏文案里存在的名字** ✗；
 * 3. **落定** ✓ —— **写回口【一定被调用** ✓**】**（**不落定就会分叉** ✗）。
 */
class ScreenQualityResolveTest {

    @Test
    fun `存过就照存的——不许自作主张改用户的档`() {
        val written = mutableListOf<String>()
        // ⚠️⚠️ **一律用 `wire()` 取值，别手写字符串** ✗✓ ——
        //   我第一版写的是 `"low"` ✗（**那是【服务端那个 q** ✓**】的词 ✓），
        //   而客户端的 wire 值是 `original` / `thrifty` / `smooth` ✓✓ —— **两套词不是一回事** ✓。
        //   写错的后果很隐蔽 ✓：`fromWire` 认不出就**一律退回省流** ✓ ⇒ 用例会"红得莫名其妙" ✓。
        val saved = ScreenQualityLevel.THRIFTY.wire()
        val level = resolveScreenQuality(saved = saved, legacyThrift = false, persist = { written += it })
        assertEquals(ScreenQualityLevel.THRIFTY, level, "存的是省流 ⇒ 就该是省流")
        assertEquals(listOf(saved), written, "写回去的必须是【同一个档】，不能变")
    }

    @Test
    fun `从没存过——落定的必须是【档位表里存在的】那一档`() {
        val written = mutableListOf<String>()
        val level = resolveScreenQuality(saved = "", legacyThrift = false, persist = { written += it })

        // ⚠️⚠️ **这一条就是那个 bug 的要害** ✗✓：
        //   落定的名字必须能在【开关的三档】里找到 ✓ ——
        //   而"标准画质"那种名字【只在状态栏文案里存在** ✗**】** ✓。
        val switchLabels = ScreenQualityLevel.entries.map { it.label() }
        assertTrue(
            level.label() in switchLabels,
            "落定的「${level.label()}」不在开关的档位表里（$switchLabels）—— 那正是顶栏报错名的原因",
        )
        assertEquals(listOf(level.wire()), written, "必须写回去 —— 不落定就会和存档分叉")
    }

    @Test
    fun `老布尔迁移——也要落定，别每次都再迁一遍`() {
        val written = mutableListOf<String>()
        val level = resolveScreenQuality(saved = "", legacyThrift = true, persist = { written += it })
        assertEquals(ScreenQualityLevel.THRIFTY, level, "老布尔是 true（省过流）⇒ 意图就是省流")
        assertEquals(1, written.size, "迁移完要落定 ⇒ 下次不必再迁")
    }

    @Test
    fun `写回口抛异常——也不能把档位搞丢`() {
        // ⚠️ 存档写失败（磁盘满 / 权限）**不该让"当前是哪一档"变成未知** ✗ ——
        //   那会让顶栏又退回猜 ✓（就是这个 bug 的成因 ✓）。
        val level = resolveScreenQuality(
            saved = ScreenQualityLevel.ORIGINAL.wire(),
            legacyThrift = false,
            persist = { error("磁盘满了") },
        )
        assertEquals(ScreenQualityLevel.ORIGINAL, level, "写不进去也要返回正确的档位")
    }

    @Test
    fun `认不出的取值——退回省流（保守方向），而这条本身要钉住`() {
        // ⚠️ 这条不是"功能"，是**把 `fromWire` 的兜底行为钉在这儿** ✓ ——
        // 我第一版就是**拿了服务端那套词**（`low` / `high`）当客户端档位 ✗，
        // **而它们【一个都认不出** ✗**】** ⇒ 全部退回省流 ✓ ⇒ **用例红得莫名其妙** ✓。
        // ⇒ 钉住它 ✓：**以后谁再混用那两套词，这条会立刻告诉他** ✓。
        val written = mutableListOf<String>()
        val level = resolveScreenQuality(saved = "high", legacyThrift = false, persist = { written += it })
        assertEquals(
            ScreenQualityLevel.THRIFTY, level,
            "`high` 是【服务端的 q】不是客户端档位 ⇒ 认不出 ⇒ 退回省流（这是 `fromWire` 的兜底，不是 bug）",
        )
        // ⚠️ **而它写回去的是【规范化的** ✓**】** 值 ✓ —— 所以下次就认得了 ✓。
        assertEquals(listOf(ScreenQualityLevel.THRIFTY.wire()), written)
    }
}
