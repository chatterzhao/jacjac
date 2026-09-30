package dev.aircontrol.app.update

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 版本号比较与"挑最新" —— **预发布不能顶替正式版** ✓。
 *
 * ## 为什么补这一组（2026-09-29 线上实测抓到的真 bug ✓）
 *
 * 本机Server服务端的 `/update` 当时回的是 `{"version":"0.2.0-rc1","source":"gitee",…}` ✗ ——
 * 而正式版 `0.2.0` **早就发出去了** ✓。
 *
 * 两层根因（两边都在这组用例里钉住 ✓）：
 *  ① Gitee 的 releases 数组按「最旧在前」⇒ `v0.1.83, v0.2.0-rc1, v0.2.0` ✓；
 *  ② 旧的 [compareVersions] 把 `0.2.0-rc1` 与 `0.2.0` 判成**相等** ✓
 *     （第 4 段 `rc1` 转不成数字 ⇒ 按 0 算 ⇒ 两边都是 0 ✓），
 *     而 `maxWith` 遇到相等**保留先出现的那个** ✓ ⇒ rc1 胜出 ✗。
 *
 * 用户视角的后果：**0.1.83 的用户点「检查更新」，被告知最新版是个 rc** ✗ ——
 * 而项目自己的规矩（`docs/release-formal.md` §4-A）是「**预发布不能变成 Latest**」✓，
 * 只是那条规矩当时只覆盖了 `latest.json` 那条路 ✗，**API 这条路没覆盖** ✗。
 */
class UpdateVersionTest {

    // ── ① 正式版 vs 它的预发布 ────────────────────────────────────────────────

    @Test
    fun `正式版比同号的预发布新`() {
        assertTrue(compareVersions("0.2.0", "0.2.0-rc1") > 0, "0.2.0 该比 0.2.0-rc1 新")
        assertTrue(compareVersions("0.2.0-rc1", "0.2.0") < 0, "0.2.0-rc1 该比 0.2.0 旧")
    }

    @Test
    fun `同号的预发布之间按 semver 排`() {
        assertTrue(compareVersions("0.2.0-rc2", "0.2.0-rc1") > 0, "rc2 比 rc1 新")
        assertTrue(compareVersions("0.2.0-beta.1", "0.2.0-rc1") < 0, "beta 该比 rc 旧")
        assertTrue(compareVersions("0.2.0-alpha", "0.2.0-alpha.1") < 0, "短的标识符更小")
    }

    // ── ② 原有的规矩不能丢（这些是它以前就有的本事 ✓）──────────────────────────

    @Test
    fun `逐段比数值而不是比字符串`() {
        assertTrue(compareVersions("0.10.0", "0.9.0") > 0, "字符串比会把 0.10.0 判成旧 ✗")
        assertTrue(compareVersions("1.0.0", "0.99.99") > 0)
        assertTrue(compareVersions("0.1.2", "0.1.10") < 0)
    }

    @Test
    fun `带不带 v 前缀是同一个版本`() {
        assertEquals(0, compareVersions("v0.2.0", "0.2.0"))
        assertEquals(0, compareVersions("0.2.0", "0.2.0"))
    }

    @Test
    fun `段数不同也能比（0_2 与 0_2_0 视为一样）`() {
        assertEquals(0, compareVersions("0.2", "0.2.0"))
        assertTrue(compareVersions("0.2.1", "0.2") > 0)
    }

    // ── ③ 「挑最新」：整体跳过预发布 ──────────────────────────────────────────

    /**
     * ★ 这条就是线上那个 bug 的最小复现 ✓ —— 数组顺序照 Gitee 的实际顺序抄的 ✓
     * （`v0.1.83, v0.2.0-rc1, v0.2.0` ✓）。
     */
    @Test
    fun `rc 与正式版同在时挑正式版（线上 bug 的最小复现）`() {
        assertEquals("0.2.0", pickLatestTag(listOf("v0.1.83", "v0.2.0-rc1", "v0.2.0")))
    }

    @Test
    fun `rc 排最后也不能当最新（不是靠顺序碰运气）`() {
        assertEquals("0.2.0", pickLatestTag(listOf("v0.2.0", "v0.1.83", "v0.2.0-rc1")))
    }

    /**
     * 只剩预发布 ⇒ **返回 null，不拿 rc 顶替** ✓ ——
     * 这样调用方会接着试下一个源，而另外两条路的口径本来就是"不含预发布" ✓
     * （GitHub 的 `/releases/latest` 不含 ✓；`latest.json` 发布脚本对预发布**不写** ✓）。
     */
    @Test
    fun `只剩预发布时返回 null`() {
        assertNull(pickLatestTag(listOf("v0.2.0-rc1", "v0.2.0-rc2")))
    }

    @Test
    fun `空清单与空串都返回 null`() {
        assertNull(pickLatestTag(emptyList()))
        assertNull(pickLatestTag(listOf("", "  ")))
    }
}
