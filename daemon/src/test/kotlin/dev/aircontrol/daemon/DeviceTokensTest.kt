package dev.aircontrol.daemon

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 设备令牌（配对后免连接码重连的凭证）。
 *
 * 这几条都是**安全属性**：4 位连接码只有 1 万种可能，只能用来**首次配对**；
 * 日常重连靠的是这里的 32 字节随机令牌。所以"令牌不能被猜、不能跨设备用、
 * 撤销后立刻失效"这三条必须有明确断言——它们决定了隔壁工位的人能不能长期潜伏。
 */
class DeviceTokensTest {

    private fun fresh(): DeviceTokens =
        DeviceTokens(File.createTempFile("aircontrol-devices", ".tsv").apply { deleteOnExit() })

    @Test
    fun `a paired device verifies with its token`() {
        val d = fresh()
        val token = d.pair("phone-1", "我的手机")
        assertTrue(d.verify("phone-1", token), "刚配对完应该能验证通过")
    }

    /** 撤销后重新配对：旧令牌必须失效，新令牌必须可用（手工断开的语义）。 */
    @Test
    fun `revoke then pair issues a fresh valid token`() {
        val d = fresh()
        val old = d.pair("phone-1", "我的手机")
        assertTrue(d.verify("phone-1", old))
        assertTrue(d.revoke("phone-1"))
        val fresh = d.pair("phone-1", "我的手机")
        assertNotEquals(old, fresh)
        assertFalse(d.verify("phone-1", old), "撤销后的旧令牌不能再通过")
        assertTrue(d.verify("phone-1", fresh), "重新配对的新令牌必须有效")
    }

    /** 同一台设备重复配对**不能**轮换令牌（否则两条 WS 会各存一枚）。 */
    @Test
    fun `pairIfNew does not rotate an existing device`() {
        val d = fresh()
        val first = d.pairIfNew("phone-1", "我的手机")
        assertNotNull(first)
        assertNull(d.pairIfNew("phone-1", "我的手机"))
        assertTrue(d.verify("phone-1", first!!), "第一枚令牌必须仍然有效")
    }

    /** 令牌是**不可猜**的：拿别的值来必须失败。 */
    @Test
    fun `a wrong token fails`() {
        val d = fresh()
        d.pair("phone-1", "我的手机")
        assertFalse(d.verify("phone-1", "wrong"))
        assertFalse(d.verify("phone-1", ""))
    }

    /**
     * **令牌绑定设备**：A 的令牌不能在 B 上用。
     *
     * 这是"换台手机就得重新配对"的依据。少了它，一台设备泄露就等于全部泄露。
     */
    @Test
    fun `a token cannot be used from another device`() {
        val d = fresh()
        val a = d.pair("phone-A", "A")
        d.pair("phone-B", "B")
        assertFalse(d.verify("phone-B", a), "A 的令牌不该能在 B 上通过")
        assertFalse(d.verify("phone-C", a), "没配对的设备更不该通过")
    }

    /** **撤销后立刻失效**——这是"手工断开"安全性的全部依据。 */
    @Test
    fun `revoke immediately invalidates the token`() {
        val d = fresh()
        val token = d.pair("phone-1", "我的手机")
        assertTrue(d.verify("phone-1", token))
        assertTrue(d.revoke("phone-1"), "撤销应该返回 true")
        assertFalse(d.verify("phone-1", token), "撤销之后必须验不过")
    }

    @Test
    fun `revoking an unknown device is a no-op`() {
        val d = fresh()
        assertFalse(d.revoke("nobody"))
    }

    /**
     * 同一台设备**重新配对会换新令牌**，旧的立刻失效。
     *
     * 这正好是"撤销并重新授权"的语义——用户不需要先撤销再配对。
     */
    @Test
    fun `pairing the same device again rotates the token`() {
        val d = fresh()
        val first = d.pair("phone-1", "我的手机")
        val second = d.pair("phone-1", "我的手机")
        assertNotEquals(first, second, "重新配对应该换一个令牌")
        assertFalse(d.verify("phone-1", first), "旧令牌该失效")
        assertTrue(d.verify("phone-1", second))
        assertEquals(1, d.all.size, "同一台设备只该有一条记录")
    }

    /** 存的是**哈希**不是明文——文件就在用户机器上，明文等于长期通行证被抄走一份。 */
    @Test
    fun `the token is not stored in plaintext`() {
        val file = File.createTempFile("aircontrol-devices-plain", ".tsv").apply { deleteOnExit() }
        val d = DeviceTokens(file)
        val token = d.pair("phone-1", "我的手机")
        val raw = file.readText()
        assertFalse(raw.contains(token), "文件里不该出现令牌明文")
        assertTrue(raw.contains("phone-1"), "但设备 id 要留着（不然认不出是哪台）")
    }

    @Test
    fun `tokens are long and unpredictable`() {
        val seen = (1..100).map { DeviceTokens.newToken() }.toSet()
        assertEquals(100, seen.size, "100 次该有 100 个不同的令牌")
        seen.forEach {
            assertTrue(it.length >= 40, "32 字节 Base64 应该 40+ 字符，实际 ${it.length}")
            // URL 安全：不含 + / =，才能安全地放进 URL、日志、文件名
            assertFalse(it.contains('+') || it.contains('/') || it.contains('='), "不该含 +/=：$it")
        }
    }

    /** 重启后仍认得已授权的设备——不然每次重启都要重新配对。 */
    @Test
    fun `pairings survive a reload`() {
        val file = File.createTempFile("aircontrol-devices-reload", ".tsv").apply { deleteOnExit() }
        val token = DeviceTokens(file).pair("phone-1", "我的手机")
        val reopened = DeviceTokens(file)
        assertTrue(reopened.verify("phone-1", token), "重启后应该还记得这台设备")
    }

    /** 一条脏行不该毁掉整份授权表。 */
    @Test
    fun `a corrupt line does not wipe the rest`() {
        val file = File.createTempFile("aircontrol-devices-corrupt", ".tsv").apply { deleteOnExit() }
        val d = DeviceTokens(file)
        val token = d.pair("phone-1", "我的手机")
        file.appendText("\n这条是坏的\n只有两个\t字段\n")
        val reopened = DeviceTokens(file)
        assertTrue(reopened.verify("phone-1", token), "脏行不该影响已有记录")
    }
    /**
     * 并发配对：**磁盘上只能留下最后那枚令牌**，且重启后它仍然有效。
     *
     * 现场（2026-10-23）：`devices.tsv` 是 `J4acc…`、App prefs 是 `kD-eh…`、
     * daemon 的 `pending-approval` 里还躺着这台设备。根因是 `pair()` 既改内存映射
     * 又写文件，两条 WS（主控 + 终端/屏幕）同时配对时，文件可能落到上一枚哈希。
     * ⇒ 重启后 App 拿新令牌来，daemon 只认旧哈希 ⇒ 重连被当成新设备、又弹审批。
     */
    @Test
    fun `concurrent pairings leave exactly one token that survives reload`() {
        val file = File.createTempFile("aircontrol-devices-race", ".tsv").apply { deleteOnExit() }
        val d = DeviceTokens(file)
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val futures = (1..32).map {
            pool.submit<String> {
                start.await()
                d.pair("phone-1", "我的手机")
            }
        }
        start.countDown()
        val tokens = futures.map { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()

        val reopened = DeviceTokens(file)
        val validOnDisk = tokens.filter { reopened.verify("phone-1", it) }
        assertEquals(1, validOnDisk.size, "磁盘上只能有一枚令牌有效，实际：${validOnDisk.size}")
        assertTrue(
            d.verify("phone-1", validOnDisk.single()),
            "内存和磁盘必须是同一枚令牌；否则重启后又会弹一次审批",
        )
    }

}
