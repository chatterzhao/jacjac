package dev.aircontrol.daemon

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 采集状态：**失败过要说，好了也要能自己好** ✓✓（2026-09-25 加，为一次真事故）。
 *
 * 事故 ✓（用户原话）："**安装过开启过还是提醒**（去开权限）" ✓ ——
 * 因为这里原来只是**一个只写不清零的字段** ✗：失败过一次（当时还没授权 ✓），
 * 之后**每次连接**都报"画面出不来" ✗，哪怕权限早给了、画面早就好了 ✓。
 *
 * 这三条规矩以前只能靠真机撞 ✓，现在一条单测一条 ✓。
 */
class CaptureStateTest {

    @Test
    fun `事故回归：失败过一次之后，新连接不该再报出不来`() {
        val st = CaptureState()
        st.onFailure("采集失败：等画面超时（rc=5）")
        assertEquals("采集失败：等画面超时（rc=5）", st.failure, "这一次确实要报 ✓")

        st.reset() // ← 新连接：重新给一次机会 ✓
        assertNull(st.failure, "**新连接必须重新给机会** ✓ —— 事故就是这里没清零 ✗")
    }

    @Test
    fun `这一帧成了，之前的毛病一笔勾销`() {
        val st = CaptureState()
        st.onFailure("等画面超时")
        assertTrue(st.onFrameOk(), "从「有毛病」变「好了」要返回 true（好推给手机 ✓）")
        assertNull(st.failure, "好了就不能再报 ✓（界面上的提醒要自己消失 ✓）")
        assertFalse(st.onFrameOk(), "本来就好 → 返回 false（别刷屏 ✓）")
    }

    @Test
    fun `同一个失败不重复推`() {
        val st = CaptureState()
        assertTrue(st.onFailure("同样的话"), "第一次要推 ✓")
        assertFalse(st.onFailure("同样的话"), "一模一样的话别推第二次 ✓")
        assertTrue(st.onFailure("换了原因"), "原因变了要推 ✓")
    }

    @Test
    fun `没失败过的时候 onFrameOk 不该乱说好了`() {
        val st = CaptureState()
        assertFalse(st.onFrameOk(), "本来就没毛病 → 不是「治好了」✓")
        assertNull(st.failure, "而且不能因为这一下反而写上什么 ✓")
    }
}
