package dev.aircontrol.daemon

import dev.aircontrol.daemon.dist.ReleaseFeed
import dev.aircontrol.daemon.dist.UpdateProbeCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * `/update` 的结果缓存。
 *
 * 判据都是**"上游被调了几次"** ✓ —— 缓存的意义就是这个 ✓（不是"返回了什么" ✓）：
 * 上游连不上时每次要 6.6 秒 ✗，而手机是周期性轮询的 ✓。
 */
class UpdateProbeCacheTest {

    private val ok = ReleaseFeed.Found(version = "0.1.62", source = "gitee")

    @Test
    fun `命中缓存时不再问上游`() {
        val cache = UpdateProbeCache()
        var calls = 0
        val fetch = { calls++; ok }

        assertEquals(ok, cache.get(0, fetch))
        assertEquals(ok, cache.get(1000, fetch))
        assertEquals(ok, cache.get(60_000, fetch))
        assertEquals(1, calls, "5 分钟内的轮询不该重复问上游 ✗（实际问了 $calls 次）")
    }

    @Test
    fun `过了 TTL 会重新问一次`() {
        val cache = UpdateProbeCache()
        var calls = 0
        val fetch = { calls++; ok }
        cache.get(0, fetch)
        cache.get(UpdateProbeCache.DEFAULT_OK_TTL_MS + 1, fetch)
        assertEquals(2, calls)
    }

    /** ⚠️ 失败只缓存 30 秒 —— 上游刚恢复时不该被挡住 ✗。 */
    @Test
    fun `失败缓存比成功短`() {
        val cache = UpdateProbeCache()
        var calls = 0
        val fetch = { calls++; null as ReleaseFeed.Found? }

        assertNull(cache.get(0, fetch))
        assertNull(cache.get(10_000, fetch))
        assertEquals(1, calls, "30 秒内不重复问 ✓")

        // 过了失败 TTL（30 秒）→ 再问一次；此时上游恢复了
        var calls2 = 0
        val okFetch = { calls2++; ok }
        assertEquals(ok, cache.get(UpdateProbeCache.DEFAULT_FAIL_TTL_MS + 1, okFetch))
        assertEquals(1, calls2, "刚恢复就该能拿到 ✓（失败缓存不能太久 ✗）")
    }

    @Test
    fun `成功之后失败按成功 TTL 算（手里有值就别急着再问）`() {
        val cache = UpdateProbeCache()
        var calls = 0
        val fetch = { calls++; ok }
        cache.get(0, fetch)
        cache.get(1000, fetch)
        assertEquals(1, calls)
    }
}
