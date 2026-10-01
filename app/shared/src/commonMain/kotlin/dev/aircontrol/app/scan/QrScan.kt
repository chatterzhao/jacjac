package dev.aircontrol.app.scan

import kotlin.concurrent.Volatile

/**
 * 扫码配对：调起相机扫Server服务端的二维码，把连接串拿回来。
 *
 * ## 为什么是 expect/actual
 *
 * **相机是平台能力**。Kuikly 的 UI 层跨平台，但它的 18 个官方模块里
 * **没有相机/扫码**（那几个 `WX*` 是微信小程序环境的 API，Android 上用不了）。
 * 所以这一条和 `openUrl` 一样，必须每端自己实现。
 *
 * ## 为什么用「桥」而不是直接调
 *
 * 扫码要一个 **Activity**（结果回调挂在它身上），而 Kuikly 页面回调里
 * 拿不到 Activity——只能拿到 Application context。所以：
 *
 * ```
 * Kuikly 页面 ──startScan()──▶ ScanBridge ──▶ 宿主 Activity 的启动器 ──▶ 相机
 *          ◀────onResult────  ScanBridge ◀──── Activity 结果回调 ◀────┘
 * ```
 *
 * 宿主（`KuiklyRenderActivity`）在 onCreate 时把启动器注册进来；
 * 没注册就直接回 null——**不崩，只是这次扫不了**。
 */
/**
 * 通知权限的请求入口（从页面侧触发）—— **⚠️ 只有 Android 用它** ✓。
 *
 * ## 为什么只有 Android 需要这个"桥" ✓
 *
 * `requestPermissions` **要一个 `Activity`** ✓，而 Kuikly 页面回调里只拿得到
 * Application context ✗（见本文件顶上 `ScanBridge` 那段同样的理由 ✓）。
 * **⇒ 这是平台限制，不是我们发明的抽象** ✓ —— 和 [ScanBridge] 是同一个模式 ✓。
 *
 * ## ⚠️⚠️ 但"约束真实"≠"机制正确" ✗✓（2026-10-01 第二版订正 ✓）
 *
 * **上面那句"不是我们发明的抽象"【只对了一半】✗** ——
 * 读官方的 `kuikly-architecture` skill 第四节才知道，**它点名的正是这座桥** ✓：
 *
 * > `object XxxBridge { var launcher: (() -> Unit)? }` ＋ 宿主手动注册 ✗
 * > **没有 `moduleName` 那种契约** ✗ ⇒ **宿主漏注册就【静默无效】** ✗✓
 * > **官方的做法：Module** ✓
 *
 * **理由不是"`Activity` 不真实"** ✗（那是真的 ✓）——
 * 而是**这种写法没有契约 ✓，漏注册不报错不崩、什么都不说 ✗**。
 * **⇒ 下面那条"iOS 从未注册"就是这个口子的活证据 ✓。**
 *
 * ⇒ **正确归宿是【把它拆掉 ✗】**（Android 也走官方机制 ✓），
 * **不是"给 iOS 补注册"** ✗ —— 那是一件事的两半，别混 ✓。
 * 详见 `docs/architecture.md` 的「那 `NotifyBridge` 还留着」那一节 ✓。
 *
 * ## ⚠️ iOS 【不走这条路】✗✓（2026-10-01 核实 ✓）
 *
 * iOS 那边 `UNUserNotificationCenter.requestAuthorization` **不需要 Activity** ✓
 * ⇒ 它**直接在 `QrScan.ios.kt` 的 `actual` 里就地做** ✓（提交 `052dd0cb` ✓）。
 *
 * ⚠️ **以前这里的注释只写"和 ScanBridge 同一个结构"** ✗ —— 读的人会以为
 * **两端都在用、只是 iOS 忘了注册** ✗。**那是错的** ✓：
 * iOS **故意不注册** ✓，因为**它根本不需要** ✓。
 * ⇒ **别再照这个思路去"给 iOS 补注册"** ✗ —— 那会是**第 4 个"搬了没接上"的镜像病**
 *（**该在平台侧做的，又搬回桥里** ✗）。
 */
object NotifyBridge {
    /** 由宿主 Activity 注册；没注册就什么都不做（如单测环境）。 */
    var ask: () -> Unit = {}
}

object ScanBridge {

    /** 宿主注册的启动器：真正去调起扫码界面。 */
    var launcher: (() -> Unit)? = null

    /**
     * ⚠️ **宿主注册了没** ✓✓（2026-09-25 加，用户报"扫码没反应" ✓）——
     * 页面侧拿这个先判一句 ✓：没注册的话**连相机都不会开** ✗，用户却只会看到"没反应" ✓。
     * 说出来，比让他猜强 ✓。
     */
    fun hasLauncher(): Boolean = launcher != null

    /** ⚠️ **真调起了没** ✓（宿主那边一进 launcher 就置位 ✓）—— 用来区分
     * "相机根本没开" ✗ 和 "开了但没扫到" ✓，这两种在用户眼里都是"没反应" ✓。 */
    @Volatile
    private var launchedFlag = false

    /** 供宿主在 launcher 里调一下 ✓。 */
    fun markLaunched() {
        launchedFlag = true
    }

    /** 页面侧问"到底调起了没" ✓。 */
    fun wasLaunched(): Boolean = launchedFlag

    @Volatile
    private var result: String? = null

    @Volatile
    private var landed = false

    /** Kuikly 侧发起一次扫码（只负责**调起**，不等结果）。 */
    fun start() {
        result = null
        landed = false
        val launch = launcher
        if (launch == null) {
            landed = true   // 宿主没注册：当作"这次没扫到"，别让调用方一直等
            return
        }
        launch()
    }

    /**
     * 宿主送回结果。**只存下来，不回调 Kuikly。**
     *
     * ⚠️ 与 `ImageBridge.deliver` 同一条纪律，理由也一样：
     *
     * 扫码界面是全屏的，返回时我们的 Activity 处于"还没重新可见"的窗口里
     *（实测：进程没杀、Activity 还在，只是 `visible=false`）。
     * **Kuikly 的渲染面在未重新挂上的那段时间里，桥 API 会断言失败直接 FATAL**
     * —— 连 `setTimeout` 都算。传图那条路就是这么崩的（栈顶 `BridgeManager.setTimeout`），
     * 而且换成 `onPostResume` 交付**也**崩：那个点太早，渲染面还没挂回来。
     *
     * 所以平台侧只负责把结果放进槽里，Kuikly 侧用自己的 `setTimeout` 轮询去取。
     * 这样**平台回调里一个 Kuikly API 都不碰** —— 它不可能再引入那个崩溃。
     */
    fun deliver(scanned: String?) {
        result = scanned
        landed = true
    }

    /** 结果到了没有（Kuikly 侧轮询用）。 */
    fun hasResult(): Boolean = landed

    /** 取走结果并清空（取过一次就没了，避免重复处理同一次扫码）。 */
    fun takeResult(): String? {
        if (!landed) return null
        landed = false
        val r = result
        result = null
        return r
    }
}

/**
 * 调起相机扫码（不等结果，结果由调用方轮询 [ScanBridge] 取）。
 */
/**
 * 现在适合问"要不要通知权限"了。
 *
 * ## 为什么要有个时机，而不是一启动就问
 *
 * 原来是在 Activity 的 `onCreate` 里直接请求 ✗ —— 用户**还没连上任何东西**，
 * 第一眼看到的就是一个系统弹窗（而且**多数人会拒绝**）。
 * Android 上拒绝两次之后**就不再问了** ✗ —— 于是"agent 要审批时摇醒你"
 * 这个能力**永久丢失**。
 *
 * 而通知的用处**只在连上之后**才存在（它就是"agent 要你点头时提醒你"）。
 * 所以时机放在**第一次连上**：此刻用户刚做完一件事、也知道自己要这个能力。
 */
expect fun askNotificationPermissionIfNeeded()

expect fun startQrScan()
