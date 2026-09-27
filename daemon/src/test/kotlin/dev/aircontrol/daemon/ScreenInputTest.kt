package dev.aircontrol.daemon

import dev.aircontrol.daemon.input.HostInput
import dev.aircontrol.daemon.input.MacHostInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 屏幕输入注入的**可测部分**：坐标映射 + 能力上报。
 *
 * ## 为什么重点测边界
 *
 * 客户端在最右边点一下，归一化值是 `1.0`，乘上宽度得到 `w` ——
 * 那是屏幕**外面**一像素，点不到任何东西。这类边界错的表现是
 * "贴着边的那一条点不动"，报告上来只会是"有时候不灵"。
 *
 * ## ⚠️ 这组测试**测不到**什么
 *
 * 真正把事件投给系统（`CGEventPost`）那一步**没法在单测里验** ——
 * 它要「辅助功能」权限，而且会**真的动用户的光标/往焦点里打字**，
 * 在测试里做等于干扰用户。那一步靠**真机 + 模拟器端到端**验。
 */
class ScreenInputTest {

    // ── 坐标映射（纯函数） ───────────────────────────────────────────────────

    @Test
    fun `中间位置按比例映射`() {
        val (x, y) = MacHostInput.mapNormalized(0.5, 0.5, 1000, 800)
        assertEquals(500.0, x)
        assertEquals(400.0, y)
    }

    @Test
    fun `左上角是原点`() {
        val (x, y) = MacHostInput.mapNormalized(0.0, 0.0, 1000, 800)
        assertEquals(0.0, x)
        assertEquals(0.0, y)
    }

    /**
     * **右下角不能落到屏幕外面。**
     *
     * 这是最容易错的一条：`1.0 * width == width`，而合法坐标最大是 `width - 1`。
     */
    @Test
    fun `右下角夹在屏幕内`() {
        val (x, y) = MacHostInput.mapNormalized(1.0, 1.0, 1000, 800)
        assertEquals(999.0, x, "右下角应当是 width-1，否则点到屏幕外面")
        assertEquals(799.0, y)
    }

    /** 越界值夹住而不是抛 —— 客户端有点小偏差不该让整条连接出错。 */
    @Test
    fun `越界的归一化值被夹住而不抛`() {
        assertEquals(0.0, MacHostInput.mapNormalized(-5.0, 0.0, 100, 100).first)
        assertEquals(99.0, MacHostInput.mapNormalized(9.9, 0.0, 100, 100).first)
        assertEquals(0.0, MacHostInput.mapNormalized(0.0, -0.1, 100, 100).second)
    }

    /** 尺寸为 1 时不能算出负数。 */
    @Test
    fun `尺寸为一时不产生负坐标`() {
        val (x, y) = MacHostInput.mapNormalized(1.0, 1.0, 1, 1)
        assertEquals(0.0, x)
        assertEquals(0.0, y)
    }

    // ── 能力上报 ─────────────────────────────────────────────────────────────

    /**
     * 每项能力**都必须带原因**，可用的也要有说明。
     *
     * 这条守的是 `integration-strategy.md` §4「能力必须在界面上可见」：
     * 不可用时如果只是静默失败，用户只会觉得"这功能是坏的"。
     */
    @Test
    fun `每项能力都带可读的原因`() {
        val input = HostInput.create()
        for ((name, cap) in listOf("click" to input.click, "text" to input.text)) {
            assertTrue(cap.reason.isNotBlank(), "$name 的能力必须带原因（可用的也要说明）")
        }
        // 同一实现里两项能力对权限的要求是一样的，不该一个行一个不行
        assertEquals(
            input.click.available,
            input.text.available,
            "click 与 text 都依赖辅助功能权限，可用性应当一致",
        )
    }

    /**
     * 本机（macOS）跑一遍，把真实状态打出来。
     *
     * **不断言"必须可用"** —— 那取决于这台机器有没有给辅助功能权限，
     * 是环境属性而不是代码对错。没有就应当**说清楚为什么**。
     */
    @Test
    fun `本机真实能力状态可解释`() {
        val input = HostInput.create()
        println("[带外] 输入注入：click=${input.click.available} → ${input.click.reason}")
        println("[带外] 输入注入：text=${input.text.available} → ${input.text.reason}")
        println("[带外] 输入注入：屏幕=${input.displaySize}")

        if (!input.click.available) {
            assertTrue(
                input.click.reason.length > 10,
                "不可用时必须给出**能照着做**的原因，而不是一句'不可用'：${input.click.reason}",
            )
        }
    }

    /**
     * 「去开权限」按钮的判据：**已经能用了就不该再摆这个按钮**。
     *
     * 一个按了没用的按钮比不给按钮更糟 —— 用户会以为点了就修好了，然后发现还是点不动。
     * 反方向（不可用时必须给页面）是**环境相关**的：Linux/Windows 上本来就没有那一页，
     * 所以只把它打出来，不断言。
     */
    @Test
    fun `能用的能力不提供权限设置页`() {
        val input = HostInput.create()
        if (input.click.available) {
            assertNull(input.permissionSettings, "已经能点了就不该再摆一个「去开权限」")
        } else {
            println("[带外] 点击不可用 → 权限设置页=${input.permissionSettings ?: "（无）"}")
        }
    }

    /**
     * 滚动的换算：帧内比例 → 本机像素。
     *
     * 为什么值钱：**滚动的错法特别难看出来** —— 滚多了窗口会"跳"到不知哪里去，
     * 而那是一次**看不见的破坏**（用户只看到画面突然变了）。所以：
     * ① 正常值按屏高换算；② 越界一律夹住；③ 坏数据（NaN）当 0，不许变成"滚到天边"。
     */
    @Test
    fun `滚动按屏高换算`() {
        assertEquals(478, HostInput.scrollPixels(0.5, 956), "半屏 = 屏高的一半")
        assertEquals(-200, HostInput.scrollPixels(-0.25, 800))
        assertEquals(0, HostInput.scrollPixels(0.0, 956))
    }

    @Test
    fun `滚动的越界值被夹住`() {
        assertEquals(HostInput.MAX_SCROLL_PIXELS, HostInput.scrollPixels(5.0, 956), "往上滚不能失控")
        assertEquals(-HostInput.MAX_SCROLL_PIXELS, HostInput.scrollPixels(-5.0, 956), "往下滚同样")
        assertEquals(HostInput.MAX_SCROLL_PIXELS, HostInput.scrollPixels(0.9, 100_000))
    }

    @Test
    fun `滚动的坏数据当 0`() {
        assertEquals(0, HostInput.scrollPixels(Double.NaN, 956))
        assertEquals(0, HostInput.scrollPixels(0.5, 0), "屏高为 0 时不该算出任何东西")
        assertEquals(0, HostInput.scrollPixels(0.5, -10))
    }

    /**
     * 具名按键 → macOS 虚拟键码。
     *
     * ⚠️ **最值钱的是最后那条**：认不出的名字必须返回 `null`，**绝不能是 0** ——
     * macOS 的键码 `0` 是字母 `a`，名字拼错时"往用户正开着的对话框里打一个 a"
     * 比"什么都没发生"坏得多 ✗。这条错法不会有任何报错，只有"莫名其妙多打了一个字"。
     */
    @Test
    fun `具名按键映射到 macOS 键码`() {
        assertEquals(53, MacHostInput.macKeyCode("ESC"))
        assertEquals(36, MacHostInput.macKeyCode("ENTER"))
        assertEquals(48, MacHostInput.macKeyCode("TAB"))
        assertEquals(126, MacHostInput.macKeyCode("UP"))
        assertEquals(125, MacHostInput.macKeyCode("DOWN"))
        assertEquals(123, MacHostInput.macKeyCode("LEFT"))
        assertEquals(124, MacHostInput.macKeyCode("RIGHT"))
        assertEquals(116, MacHostInput.macKeyCode("PAGEUP"))
        assertEquals(121, MacHostInput.macKeyCode("PAGEDOWN"))
        assertEquals(122, MacHostInput.macKeyCode("F1"))
        assertEquals(111, MacHostInput.macKeyCode("F12"))
    }

    @Test
    fun `按键名大小写不敏感`() {
        assertEquals(MacHostInput.macKeyCode("ESC"), MacHostInput.macKeyCode("escape"))
        assertEquals(MacHostInput.macKeyCode("ENTER"), MacHostInput.macKeyCode("Return"))
    }

    @Test
    fun `认不出的按键名返回 null 而不是 0`() {
        assertNull(MacHostInput.macKeyCode("ESCAA"), "拼错的名字必须认不出")
        assertNull(MacHostInput.macKeyCode(""), "空名字")
        assertNull(MacHostInput.macKeyCode("F13"), "F13 不在表里")
        assertNull(MacHostInput.macKeyCode("CTRL"), "修饰键不是「具名按键」这条路（没实现就别假装）")
        // 关键反例：0 是 macOS 上的 `a`，绝不能落回去
        assertTrue(
            MacHostInput.macKeyCode("ESCAA") != 0,
            "认不出时返回 0 = 往用户那儿打一个 a —— 这条必须永远是 null",
        )
    }

    /**
     * ⚠️ **拖拽的中间段必须是 `leftMouseDragged`，不能是 `leftMouseMoved`**。
     *
     * 这两个值只差 1（5 / 6），但语义完全不同：带按键的移动才是"拖"。
     * 用错的表现很典型 —— **窗口标题栏拖不动**（它只认 dragged），
     * 而普通的悬停/命中测试却还是好的，于是很容易误判成"注入没生效" ✗。
     *
     * 这条断言不可能靠"跑一遍"发现（单测里不注入真事件），所以把映射开放成 internal 钉住它。
     */
    @Test
    fun `拖拽中间段用 dragged 而不是 moved`() {
        val input = MacHostInput()   // 只为一个纯映射，不碰屏幕
        assertEquals(
            input.kCGEventLeftMouseDragged,
            input.dragTypeFor(HostInput.Button.LEFT, down = false),
            "左键拖拽必须是 leftMouseDragged(6) —— 用 moved(5) 的话窗口标题栏拖不动",
        )
        assertTrue(
            input.dragTypeFor(HostInput.Button.LEFT, down = false) != input.kCGEventMouseMoved,
            "dragged 与 moved 不是同一个事件类型",
        )
        assertEquals(input.kCGEventLeftMouseDown, input.dragTypeFor(HostInput.Button.LEFT, down = true))
        assertEquals(input.kCGEventRightMouseDragged, input.dragTypeFor(HostInput.Button.RIGHT, down = false))
        assertEquals(input.kCGEventOtherMouseDragged, input.dragTypeFor(HostInput.Button.MIDDLE, down = false))
        assertEquals(input.kCGEventLeftMouseUp, input.upTypeFor(HostInput.Button.LEFT))
    }

    /**
     * ⚠️ **`CGPoint` 必须按值传**（`Structure.ByValue`）—— 这条守的是一个**真机上抓到的坑**。
     *
     * C 的原型是 `CGEventCreateMouseEvent(src, type, CGPoint pos, button)`：结构体**按值**。
     * JNA 默认**按引用**传结构体，而按引用传时：`CGEventCreateMouseEvent` **照样返回非空事件**、
     * `CGEventPost` 也照样"成功"，**但坐标是错的** —— 实测给 (500, 400) 结果光标落在 **(500, 0)**：
     * **Y 被吃掉、X 恰好蒙对** ✗。
     *
     * 后果是最难查的那种：能力上报 `click=true` ✓、日志里坐标换算逐位正确 ✓、
     * 手机上"点了也没反应" ✗ —— 因为点在了错的地方（或落成 (x, 0) 的边上）。
     * 这一条在 2026-09-22 之前**从没被发现**，因为 app 那半当时根本还没接上
     * （两端各自都对，合起来才出错）。
     *
     * 断言写在这里是因为它**不可能靠跑一遍发现**：单测里不注入真事件（那会动用户的鼠标）。
     */
    @Test
    fun `CGPoint 必须按值传`() {
        // ⚠️⚠️ **要断言的是【嵌套的 `CGPoint.ByValue`】，不是 `CGPoint` 自己** ✗✓
        //（2026-09-27 修 ✓ —— 这条断言从 main 合进来时就是错的，**在 Windows 上也照样红** ✓）。
        //
        // 为什么 ✗：JNA 认的是「**名字正好叫 `ByValue` 的嵌套子类**」✓ ——
        // 所以 `MacHostInput` 里声明的是
        //     `open class CGPoint : Structure()`          // ← **不**实现 ByValue
        //     `class ByValue : CGPoint(), Structure.ByValue`   // ← 这个才是按值的那份
        // 而原来这里判的是 `isAssignableFrom(CGPoint::class.java)` ✗ ——
        // `CGPoint` **故意**没有实现 `ByValue` ✓（它只是基类 ✓），
        // 于是 `isAssignableFrom` 永远 false ✓ → **这条用例永远红** ✓✓，
        // 而且它红的原因**跟它要守的那个坑毫无关系** ✗（典型的"判据写错了、不是产品错了" ✓）。
        //
        // 这条断言的价值不变 ✓：它守的是"按值传"这个**不可能靠跑一遍发现**的性质 ✓
        //（单测里不注入真事件 ✓），只是要问对**哪一个类** ✓。
        assertTrue(
            com.sun.jna.Structure.ByValue::class.java
                .isAssignableFrom(MacHostInput.CGPoint.ByValue::class.java),
            "CGPoint.ByValue 少了 Structure.ByValue：JNA 会按引用传，坐标会错（Y 被吃掉）—— " +
                "而 CGEventPost 不会报任何错",
        )
    }
}
