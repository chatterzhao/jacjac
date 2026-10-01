package dev.aircontrol.daemon.dist

/**
 * `/update` 的**结果缓存**。
 *
 * ## 为什么需要（2026-09-23 实测）
 *
 * `/update` 每次都去够上游（两个源 × 直连/代理 ✓）。上游正常时很快 ✓；
 * **上游连不上时实测每次 6.6~6.9 秒** ✗ —— 而手机是会**周期性轮询**这个端点的 ✓，
 * 于是每一次轮询都要重新等一遍 ✗。
 *
 * 更要紧的是Server服务端自己的注释里写着：这个端点**不需要认证** ✗ ——
 * 谁都能反复打它，每次占住一个工作线程最多 ~24 秒 ✓（`/hook/permission` 那种
 * "本地 CLI 正阻塞等着"的请求会被一起拖住 ✗）。
 *
 * ## 两条取值上的讲究
 *
 * | 规矩 | 为什么 |
 * |---|---|
 * | **成功缓存久一点**（5 分钟） | 版本号不会一秒一变 ✓；手机轮询再频繁也只够一次上游 ✓ |
 * | **失败缓存短一点**（30 秒） | 失败很可能是**上游临时抽风** ✗ —— 缓存 5 分钟会把"刚恢复"也一起挡住 ✗ |
 *
 * 纯类 + 注入时钟 ✓，所以能单测（见 `UpdateProbeCacheTest`）。
 */
class UpdateProbeCache(
    private val okTtlMs: Long = DEFAULT_OK_TTL_MS,
    private val failTtlMs: Long = DEFAULT_FAIL_TTL_MS,
) {
    private var atMs: Long = Long.MIN_VALUE
    private var value: ReleaseFeed.Found? = null

    /**
     * 取一次结果：命中缓存就直接给 ✓，否则调 [fetch] 并把结果记下来。
     *
     * [nowMs] 由调用方给（注入时钟 ✓，测试才能不睡觉）。
     */
    fun get(nowMs: Long, fetch: () -> ReleaseFeed.Found?): ReleaseFeed.Found? {
        val age = nowMs - atMs
        val ttl = if (value != null) okTtlMs else failTtlMs
        if (age in 0 until ttl) return value
        val fresh = fetch()
        value = fresh
        atMs = nowMs
        return fresh
    }

    /** 给日志/测试看：现在手里有没有值。 */
    val cached: ReleaseFeed.Found? get() = value

    companion object {
        /** 成功结果缓存 5 分钟。 */
        const val DEFAULT_OK_TTL_MS = 5 * 60 * 1000L

        /** 失败结果只缓存 30 秒 —— 别把"上游刚恢复"挡住 ✗。 */
        const val DEFAULT_FAIL_TTL_MS = 30 * 1000L
    }
}
