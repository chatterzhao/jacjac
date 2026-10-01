package dev.aircontrol.app.image

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ⚠️ **`ImageBridge.hasLauncher()` 的用例** ✗✓（2026-10-01 加 ✓）。
 *
 * ## 它钉的是什么 ✗
 *
 * 一条**会骗人的行为** ✓：
 * ```kotlin
 * // 改之前
 * if (launch == null) {
 *     landed = true   // 宿主没注册：当作"这次没选到"
 *     return
 * }
 * ```
 * **⇒ "宿主没注册"被当成了"用户没选"** ✗✓ ——
 * **两件事在界面上长得一模一样** ✗：用户点「图片」，**什么都没发生** ✓。
 *
 * ⚠️ **而这不是我推出来的** ✗✓：`ScanBridge` **早就为同一件事加过判断** ✓
 *（`hasLauncher()` ✓，注释写着「没注册的话连相机都不会开，用户却只会看到"没反应"」✓）——
 * **图片这条路当时漏了** ✗。这条用例就是把那个补丁钉住 ✓。
 *
 * ⚠️ **所以判据是"能不能分辨"** ✓，不是"返回值对不对"✗：
 * **没接上时 `hasLauncher()` 必须为 false** ✓ ⇒
 * **调用方才有机会说一句人话** ✓（`ConsoleCtx.addAcpImage` 里那句 ✓）。
 */
class ImageBridgeTest {

    @AfterTest
    fun cleanup() {
        // ⚠️ **必须还原** ✗✓：这是个单例 ✓，留着会污染同一次测试运行里的别的用例 ✓。
        ImageBridge.launcher = null
    }

    @Test
    fun `没接上相册时——如实说没接上`() {
        ImageBridge.launcher = null
        assertFalse(
            ImageBridge.hasLauncher(),
            "没注册 launcher 时必须报 false —— 否则调用方会静默空转到超时",
        )
    }

    @Test
    fun `接上了就是接上了`() {
        ImageBridge.launcher = { }
        assertTrue(ImageBridge.hasLauncher(), "注册过 launcher 就该报 true")
    }

    @Test
    fun `没接上时 start 不会调任何人，但会把结果槽置成已落定`() {
        // ⚠️ **`start()` 那句 `landed = true` 【保留】✗✓** ——
        // 它保证"调用方不会一直等" ✓（轮询会立刻看到"结果已到"✓）。
        // **⇒ 但它是【无差别】的** ✗：置成已落定之后，
        // **"没注册"和"用户没选"从结果上看不出区别** ✓
        // ⇒ **要分辨只能在 `start()` 之前问 [ImageBridge.hasLauncher]** ✓。
        ImageBridge.launcher = null
        ImageBridge.start()
        assertTrue(
            ImageBridge.hasResult(),
            "没注册时也要把结果槽落定 —— 否则那个 200ms 轮询会一直转到超时",
        )
        // 而"落定"的东西是空的 ✓ —— 正是这一点让它和"用户取消"分不开 ✓。
        assertTrue(ImageBridge.takeResult() == null, "落定的应该是空结果（等于'没选到'）")
    }
}
