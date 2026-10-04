package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `resolveScreenQuality` ✓。
//
// ⚠️ 除了下面两条【必要的最小改动】，函数体一个字没动 ✗：
//   ① `private` → `internal` ✓ —— 跨文件要可见 ✓
//      （新文件放在**同一个 package** 里 ✓ ⇒ 类型引用一条都不用改 ✓✓）
//   ② 把它用到的 `import` 搬过来 ✓（剪过的 ✓ —— 不用的不留 ✗）
//
// ⚠️ **不要**把别的函数顺手也挪进来 ✗ —— 一次只搬一个 ✓，一步一提交 ✓，
//    这样任何一步坏了都能单独 `git revert` ✓。
//
// ⚠️ 判据是【截图】✗ 不是「编译过」✓ —— 重构要能说出「界面一个字不变」✓。

import com.tencent.kuikly.core.views.KeyboardParams
import com.tencent.kuikly.core.base.Animation
import com.tencent.kuikly.core.utils.PlatformUtils
import dev.aircontrol.app.client.DeviceSession
import dev.aircontrol.app.store.loadString
import dev.aircontrol.app.store.loadFlag
import dev.aircontrol.app.store.saveString
import dev.aircontrol.app.store.FLAG_SCREEN_QUALITY
import dev.aircontrol.app.store.FLAG_SCREEN_THRIFT


/**
 * **读画质档，并处理从老布尔偏好的迁移** ✓✓（2026-10-01 加 ✓）。
 *
 * ⚠️ **迁移方向是有讲究的** ✗✓：
 * · **设过新键** ⇒ 照它 ✓；
 * · **没设过、但老布尔是 `true`**（省过流 ✓）⇒ **省流** ✓ —— **他的意图就是省** ✓；
 * · **没设过、老布尔是 `false` 或压根没有** ⇒ **原画** ✓ ——
 *   ⚠️ **这里【不能】回省流** ✗✓：那会让"从来没省过流"的那批用户
 *   **一升级画面就变糊** ✗（**他什么都没动** ✓）。
 *
 * ⚠️ **为什么不用"空串 = 省流"那个默认** ✗✓：`ScreenQualityLevel.fromWire("")` 回的是省流 ✓
 *（那是给"**存了但认不出**"用的保守方向 ✓）—— 而**"压根没存过"是另一件事** ✓
 *（**从没选过 ≠ 选了个认不出的** ✓），所以这里要先判空 ✓。
 */
/**
 * ⚠️⚠️ **解析"用户选的是哪一档"，并且【当场落定** ✗✓**】**（2026-10-01 提出来 ✓）。
 *
 * ## 为什么它必须能被单独验 ✗
 *
 * 原来这段逻辑**长在 `loadScreenQuality()` 里** ✓ ——
 * 而那个函数**直接读写全局存档** ✗ ⇒ **单测够不着** ✓ ⇒
 * **"修好了"只能靠【在真机上跑到"屏幕"那一屏】来验** ✗ ——
 * **而那套 UI 测试的坐标【本来就不可靠** ✗**】**（试了两次都没走到 ✓）。
 *
 * ⇒ **一个只能靠"跑到某一屏"来验的修，等于验不了** ✗✓。
 * ⇒ 把"解析 ＋ 落定"收成这个函数 ✓：**它只认两个入参 ＋ 一个写回口** ✓，
 * **没有任何平台类型** ✓ ⇒ **单测直接喂假数据** ✓（见 `ScreenQualityResolveTest` ✓）。
 *
 * ## 它修的是什么 ✗
 *
 * **解析结果必须【写回存档** ✓**】** —— 否则「当前档位」和「存档档位」会分叉 ✓：
 * `DeviceSession` 那边**读存档判断"用户选的是哪一档"** ✓，
 * 读到空就退回按 `quality` 猜 ✓ ⇒ **顶栏报出一个【不在档位表里的名字** ✗**】**
 *（**实测**：跑的是 `ORIGINAL`（`maxFps = 8` ✓，顶栏也写 `8fps` ✓），
 *  而它显示成「标准画质」✗ —— **开关里只有 原画／省流／流畅** ✓）。
 *
 * @param saved 存档里那份（空串 = 从没存过 ✓）
 * @param legacyThrift 老布尔偏好（迁移用 ✓）
 * @param persist 写回口 ✓ —— **测试传一个记到列表里的假实现就行** ✓
 */
internal fun resolveScreenQuality(
    saved: String,
    legacyThrift: Boolean,
    persist: (String) -> Unit,
): dev.aircontrol.app.view.ScreenQualityLevel {
    val level = if (saved.isNotBlank()) {
        dev.aircontrol.app.view.ScreenQualityLevel.fromWire(saved)
    } else {
        dev.aircontrol.app.view.ScreenQualityLevel.fromLegacyThrift(legacyThrift)
    }
    runCatching { persist(level.wire()) }
    return level
}


// ══════════════════════════════════════════════════════════
// ★ 同簇的另外几个也搬过来了 ✓（2026-10-04 ✓）
//
// 为什么是【一簇】而不是一个一个搬 ✗✓：
//   `screenPane` 单独搬不走 ✗ —— 它依赖这几个 ✓。
//   而它们**本来就属于同一个功能**（屏幕 ✓）⇒ 一起搬才叫【高内聚】✓✓；
//   硬拆开只会得到「两个文件互相依赖」✗，比不拆更糟 ✓。
//
// ⚠️ 同样只改了 `private` → `internal` ✓，函数体一个字没动 ✗。
// ══════════════════════════════════════════════════════════

/**
 * 键盘动画：**跟系统给的高度和曲线走**，不自己编。
 *
 * iOS 用原生键盘曲线能和系统动画严丝合缝；其余平台没有这个 API，
 * 退回通用缓动（官方文档 docs/API/components/input.md 的推荐做法）。
 */
internal fun createKeyboardAnimation(params: KeyboardParams): Animation =
    if (PlatformUtils.isIOS()) {
        Animation.keyboard(params.duration, params.curve)
    } else {
        Animation.easeInOut(params.duration)
    }

/** 候选列表的高度：最多露 5 条，再多就滚动。 */
internal fun fileCandidateHeight(count: Int): Float = (minOf(count, 5) * 26f + 6f)

/** 路径只留尾巴：绝对路径太长，而关键信息在最后两级。 */
internal fun shortPathTail(path: String): String {
    val parts = path.trimEnd('/').split('/').filter { it.isNotEmpty() }
    return parts.takeLast(2).joinToString("/").let { if (parts.size > 2) "…/" + it else it }
}

internal fun loadScreenQuality(): dev.aircontrol.app.view.ScreenQualityLevel {
    val saved = loadString(FLAG_SCREEN_QUALITY, "")
    if (saved.isNotBlank()) return dev.aircontrol.app.view.ScreenQualityLevel.fromWire(saved)
    val migrated = resolveScreenQuality(
        saved = saved,
        legacyThrift = loadFlag(FLAG_SCREEN_THRIFT),
        persist = { saveString(FLAG_SCREEN_QUALITY, it) },
    )
    // ⚠️⚠️ **解析出来就【写回去** ✗✓**】**（2026-10-01 修一个真 bug ✓）。
    //
    // ## 为什么 ✗
    //
    // 上面那两条路都可能**返回一个从没存过的档** ✓
    //（**用户装了就没动过** ✓、或者**从老的布尔偏好迁移过来** ✓）。
    // 而**别处想知道"用户选的是哪一档"时，读的就是这个 flag** ✓ ——
    // `DeviceSession.kt:471` 就是那么读的 ✓，读到空就 `levelLabel = null` ✓
    // ⇒ **状态栏退回按 `quality` 猜** ✓ ⇒ **显示成「标准画质」** ✗✓。
    //
    // **⚠️ 而「标准画质」【不在开关的档位表里** ✗**】**（那里只有 **原画 / 省流 / 流畅** ✓）——
    // **实测**：顶栏写着「画面 **8fps** · 标准画质」✓，而 `8fps` 正是 **`ORIGINAL`（原画）**
    // 的杠杆 ✓ ⇒ **它跑的是原画，却报了个表里没有的名字** ✗。
    //
    // ## 为什么"写回去"是对的修法 ✓（而不是"让状态栏换个地方读" ✗）
    //
    // **因为"当前是哪一档"本来就该只有一份** ✓。
    // 这个 flag 是**用户意图**的存档 ✓，**而默认值也是意图** ✓（"我没选过 ⇒ 给我原画" ✓）——
    // **把默认值留在函数里、不进存档，就等于【同一件事有两个真相** ✗**】** ✓。
    //
    // ⚠️ **顺带把老布尔那条迁移也落定** ✓：迁完就写 ✓，**下次不必再迁** ✓。
    runCatching { saveString(FLAG_SCREEN_QUALITY, migrated.wire()) }
    return migrated
}
