package dev.aircontrol.daemon

import dev.aircontrol.daemon.desktop.ServiceStatus
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse

/**
 * 「**端口上那个是不是我们的服务**」这条判据 ✓（2026-10-02 加 ✓）。
 *
 * ## 为什么需要它（真事 ✓）
 *
 * `ServiceStatus.decide` 的第三个参数原来是**裸 TCP 探测**的结果 ✗ ⇒ 它分不出
 *「我们的服务」和「别人的程序占了 8080」✗ ⇒ 所以**不能**把端口判断提到最前面
 *（`ServiceStatusTest` 里那条刻意的用例说的就是这个 ✓）。
 * 而反过来，"记录陈旧 × 端口上是**我们的**活服务"会被判成**再起一个** ✗ ⇒
 * 就是用户点名的「启动无数个 Server服务端」✓✓。
 *
 * ⇒ 解药是让探测**能认出自己** ✓：`/local/code` 要一个**本地令牌**
 *（`<home>/local-token` ✓，别人的程序答不出 ✓）。
 *
 * ⚠️ 这里只钉**不需要真服务**的两条 ✓（要真服务的判据属于端到端那条路 ✓）。
 */
class OurServiceAnswersTest {

    /**
     * ★ **读不到令牌 ⇒ false** ✓ —— 而且**根本不该去发请求** ✓。
     * 这一条同时守住"服务从没起来过"的情形 ✓：那本来也说明没有我们的服务在跑 ✓。
     */
    @Test
    fun `目录里没有本地令牌时 不许当成自己人`() {
        val empty = Files.createTempDirectory("ac-no-token").toFile()
        try {
            assertFalse(
                ServiceStatus.ourServiceAnswers(18080, empty.toPath()),
                "没有 local-token ⇒ 必须 false ✓（不能把一个陌生端口当自己人 ✗）",
            )
        } finally {
            empty.deleteRecursively()
        }
    }

    /**
     * ★ **有令牌、但端口上没人** ⇒ false ✓（失败要**认得出失败** ✗，不能猜成成功 ✓ ——
     * `LocalCode` 的注释就写着"猜出来的'成功'最难查" ✓）。
     *
     * 用一个**确定没人听**的端口 ✓；`LocalCode.call` 自带连接超时（1.5s ✓）⇒ 不会挂住 ✓。
     */
    @Test
    fun `有令牌但端口没人应答时 是 false`() {
        val home = Files.createTempDirectory("ac-token-only").toFile()
        try {
            Files.writeString(home.toPath().resolve("local-token"), "test-token-not-a-real-one")
            assertFalse(
                ServiceStatus.ourServiceAnswers(1, home.toPath()),
                "端口上没我们的服务 ⇒ 必须 false ✓（这条判据宁可漏判、不可误判 ✗）",
            )
        } finally {
            home.deleteRecursively()
        }
    }
}
