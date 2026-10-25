package dev.aircontrol.app.android

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.view.MotionEvent
import android.view.ViewConfiguration
import org.json.JSONObject
import dev.aircontrol.app.screen.ScreenClickRule
import dev.aircontrol.app.screen.ScreenInputMessages
import dev.aircontrol.app.view.ScreenFit
import dev.aircontrol.app.view.ScreenTap
import kotlin.math.abs
import kotlin.math.hypot

/**
 * **触摸手势状态机** ✓✓ —— 从 `AirScreenRenderView` 搬出来的（2026-10-05 ✓）。
 * ★ 它【不【自己【动** ✗ —— 只在 `MotionEvent` 来的时候才动 ✓。
 */
internal class TouchGesture(
    context: Context,
    private val frame: () -> Bitmap?,
    private val geometry: () -> Geometry,
    private val send: (String) -> Unit,
    private val releaseIntercept: () -> Unit,
    private val cancelStartDrag: () -> Unit,
    private val haptic: () -> Unit,
    private val requestFocusIfNeeded: () -> Unit,
    private val onRedraw: () -> Unit,
    private val onPan: (JSONObject) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val holdIntercept: () -> Unit,
    private val cancelClearTap: () -> Unit,
    /** 点在画面外的黑边：不发坐标，但要让用户看见“这一下没发出去”（不再静默）。 */
    private val onOutsideTap: () -> Unit,
    private val superTouch: (MotionEvent) -> Boolean,
) {

    internal data class Geometry(
        val viewW: Int,
        val viewH: Int,
        val fit: ScreenFit,
        val offX: Float,
        val offY: Float,
    )

    /** ★ 能不能点（双向 ⇒ internal var，View 用委托属性接回）。 */
    internal var canClick = false
    private val TAG = "AirScreenTouch"

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop


    /** 一次「点」的判定：按下到抬起之间没有明显移动才算（否则那是在滚动/拖）。 */
    private var downX = 0f

    private var downY = 0f

    private var moved = false

    /**
     * 是不是"按住不放"（长按已触发）。
     *
     * 为什么要有这个状态：**单指拖动已经被滚动占了**（手机上那是滚动的通用手势），
     * 所以"拖拽"（拖窗口、拖滑杆）另给一个手势：**长按之后不松手再拖** ——
     * 这是Client客户端"拖东西"的通用做法，也正因为这样两者不会互相打架。
     */
    private var dragging = false

    private var dragSegments = 0

    /**
     * 长按落点（**帧内归一化**）✓。
     *
     * 拖拽的 `down` 与右键的落点都用它 ✓ —— 两者都**必须从按下的地方开始** ✓，
     * 而不是松手时手指在哪 ✗（手指抖一下不该让右键点偏 ✓）。
     */
    private var dragNx = 0.0

    private var dragNy = 0.0

    /** `ORIGINAL` 档这一轮长按**有没有平移过画面** ✓（平移不发 down/up ⇒ 松手时别补右键 ✓）。 */
    private var panned = false

    /** 正在拖动滚动。这时**绝不能**把手指抬起当成"点一下"。 */
    private var scrolling = false

    /** 还没发出去的滚动量（面板像素）；攒够一点再发，别让每个 MOVE 都过一趟网络。 */
    private var scrollAccum = 0f

    private var lastScrollY = 0f

    private var lastDragAt = 0L

    /**
     * 点一下 = 在**那台机器**上点一下；**按住拖动 = 滚动**。
     *
     * 三条纪律：
     * ① **不能点的时候不吃手势**（返回 false）—— 让外面的滚动照常工作，
     *    也免得用户以为"这里能点、只是没反应"；
     * ② **主线程里不许碰 Kuikly**：这一支只发帧（协程）和画那个圈；
     *    能力回调走 socket 那条后台协程（见 [handleControl]）；
     * ③ **"点"与"拖"靠位移分**（和 ScrollView 同一条规矩）：位移超过两个 slop
     *    就进入滚动，抬起时不再当点击 —— 手指抖一下不该变成在别人桌面上点错地方。
     *
     * 为什么不是"两指 = 滚动"：手机上**拖动才是滚动的通用手势**（触控板那套两指
     * 在这里既别扭又难被发现）；单指既然已经用来点了，就让位移来分这两件事。
     */
    /**
     * ⭐⭐ **光标模式** ✓✓（2026-09-26 加 ✓，用户要求"触摸/光标分开、一个按钮切" ✓，见 `docs/input-ux.md` ✓）。
     *
     * · **触摸模式**（默认 ✓）：手指就是鼠标 —— 点哪儿点哪儿 ✓、拖 = 滚动 ✓、长按后拖 = 拖拽 ✓。
     * · **光标模式**：手指当**触控板** ✓ —— 拖动 = **移动远端光标** ✓（相对位移 ✓），
     *   点一下 = **在光标处点击** ✓（注意：**不是手指的位置** ✗ —— 这正是两种模式的分水岭 ✓）。
     *
     * 远端光标的归一化位置由**共有层**记着 ✓（`ScreenCursor` ✓，初始在屏幕正中 ✓）。
     *
     * ⚠️ **它原来内联在这里** ✗✓（2026-09-30 收上去 ✓）—— 两个字段 ＋ 三行算式 ✓。
     * 判据是那条：**这段里没有 `MotionEvent`，只有"位移进、位置出"的算术**
     * ⇒ **它就该在 `commonMain`** ✓（而且 iOS 那边还没写第二份 ✓，正好赶在前面 ✓）。
     */
    private var lastMoveX = 0f

    private var lastMoveY = 0f

    /** 长按计时器：按下之后到点还没抬手、也没变成滚动 → 进入拖拽（或光标模式下的右键待定）。 */
    private val startDrag = Runnable {
        if (moved || scrolling) return@Runnable
        // ⭐ **光标模式：长按只是为了右键** ✓✓（2026-10-25 加 ✓）——
        //   这一模式没有"拖拽"（单指拖已经在移光标 ✓），所以这里只给一次触觉反馈 ✓。
        //   ⚠️ **这里不发任何报文** ✗：右键要等**松手**才发 ✓ ——
        //   长按到点就按下的话，用户只是按住看看，桌面上已经多了一次按键 ✗。
        if (cursorMode) {
            haptic()
            android.util.Log.d(TAG, "光标模式长按生效 —— 松手是右键（在光标处）")
            return@Runnable
        }
        val bitmap = frame() ?: return@Runnable
        val point = ScreenTap.toFrameNormalized(geometry().viewW, geometry().viewH, bitmap.width, bitmap.height, downX, downY, geometry().fit, offX = geometry().offX, offY = geometry().offY)
        if (point == null) {
            android.util.Log.d(TAG, "长按落在画面之外（黑边），不进拖拽")
            return@Runnable
        }
        dragging = true
        dragSegments = 0
        panned = false
        dragNx = point.first
        dragNy = point.second
        markTap(downX, downY)
        // 触觉反馈：手指底下那圈是"看得见"的反馈，震动是"摸得着"的那半 ——
        // 长按有没有生效，用户必须在**不抬手的**情况下就知道。
        haptic()
        val (nx, ny) = point
        // ⚠️⚠️ **这里原来立刻发 `down`** ✗✓（2026-10-25 改 ✓）：
        //   长按之后**没动就松手 = 右键** ✓，先按下再松开会变成一次"看不见的左键" ✗。
        //   ⇒ 现在**第一次真的拖动时才发 `down`** ✓（见 ACTION_MOVE 的 dragging 分支 ✓）。
        android.util.Log.d(TAG, "长按生效 ($nx, $ny) —— 动起来才发 down；不动就松手 = 右键")
    }

    internal var cursorMode = false

    /** 光标模式的**状态机** ✓（增益／夹紧／边界／变化检测都在它里面 ✓，有单测钉着 ✓）。 */
    private val cursor = dev.aircontrol.app.view.ScreenCursor()

    /** **画面滚到哪儿了** ✓（只有 `ORIGINAL` 那一档会非 0 ✓）。 */
    internal var screenOffX = 0f

    internal var screenOffY = 0f

    private var lastScrollAtX = 0f

    private var lastScrollAt = 0L

    /**
     * 手指底下那个圈。
     *
     * 为什么值得画：这个项目被反馈过一次「点了感觉没点到」✗。屏幕上的点击尤其如此 ——
     * 它要经过一条网络到另一台机器，**这边不给反馈，用户就不知道那一下到底发出去没有**。
     */
    internal var tapX = -1f

    internal var tapY = -1f

    internal val clearTap = Runnable {
        tapX = -1f
        tapY = -1f
        onRedraw()
    }

    /**
     * 把这一下换算成**帧内归一化坐标**发出去。
     *
     * 换算是纯函数（[ScreenTap]，单独测过）—— 这类几何错误从截图上根本看不出来，
     * 只有真在桌面上点才知道偏了。
     */
    internal fun sendTap(x: Float, y: Float, bitmap: Bitmap) {
        // ⚠️⚠️ **三方几何都打出来** ✓✓（2026-09-26 加，有实测依据 ✓）：
        // 归一化那个纯函数**已经证明是对的** ✓（等比/居中/黑边不发 ✓），
        // 可真机上出现过"**两次不同的点击算出同一个归一化值**" ✗（都是 (0.592, 0.189) ✓）——
        // 按公式这不可能 ✓ → 所以问题只可能在**喂给它的几何**上 ✓。
        // 把这三个值一次打全 ✓：**控件尺寸**（Kuikly 给的 ✓）/ **帧尺寸**（帧头 ✓）/ **触点**（手势 ✓）——
        // 谁没跟上（比如面板被键盘压扁了、控件却还报旧尺寸 ✓）一眼就能看出来 ✓。
        android.util.Log.d(
            TAG,
            "点击几何：控件=${geometry().viewW}x${geometry().viewH} 帧=${bitmap.width}x${bitmap.height}" +
                " 触点=(${x.toInt()}, ${y.toInt()})",
        )
        val point = ScreenTap.toFrameNormalized(geometry().viewW, geometry().viewH, bitmap.width, bitmap.height, x, y, geometry().fit, offX = geometry().offX, offY = geometry().offY)
        if (point == null) {
            // 点在黑边上（画面之外）：**不发**。夹住会让桌面"跟着动一下"，
            // 而用户点的明明是黑边 —— 没反应至少是诚实的。
            android.util.Log.d(TAG, "点在画面之外（黑边），没发：($x, $y)")
            // 静默会让人以为“点不动”；明确说一句比什么都不说好。
            onOutsideTap()
            return
        }
        val (nx, ny) = point
        markTap(x, y)
        android.util.Log.d(
            TAG,
            "点击 → 归一化 ($nx, $ny)  [面板 ${geometry().viewW}x${geometry().viewH} 图 ${bitmap.width}x${bitmap.height}]",
        )
        send(dev.aircontrol.app.screen.ScreenInputMessages.click(nx, ny))
    }

    /**
     * 攒滚动量，够了就发一条。
     *
     * 两条阈值都是为了"跟手但不刷屏"：12 个面板像素、最快 40ms 一条 ——
     * 屏幕流本身 5fps（每 200ms 才可能更新一帧画面），发得再密用户也看不出来，
     * 只是白占通道。
     */
    internal fun accumulateScroll(dyPanePx: Float, x: Float, y: Float, bitmap: Bitmap) {
        lastScrollAtX = x
        scrollAccum += dyPanePx
        val now = System.currentTimeMillis()
        if (abs(scrollAccum) < 12f || now - lastScrollAt < 40) return
        sendScroll(scrollAccum, x, y, bitmap)
        scrollAccum = 0f
        lastScrollAt = now
    }

    /** 拖拽收尾：把最后一段位置和 up 都发出去（up 一定要发，见 ACTION_CANCEL 的注释）。 */
    internal fun endDrag(x: Float, y: Float, bitmap: Bitmap) {
        dragging = false
        val p = ScreenTap.toFrameNormalized(geometry().viewW, geometry().viewH, bitmap.width, bitmap.height, x, y, geometry().fit, offX = geometry().offX, offY = geometry().offY)
        if (p != null) {
            send(dev.aircontrol.app.screen.ScreenInputMessages.move(p.first, p.second))
            send(dev.aircontrol.app.screen.ScreenInputMessages.up(p.first, p.second))
        }
        android.util.Log.d(TAG, "拖拽结束（中间 $dragSegments 段移动）")
        dragSegments = 0
    }

    /** 收掉长按这一轮的临时状态 ✓（右键、拖拽收尾、被取消 —— 三条路都要调 ✓）。 */
    private fun resetDrag() {
        dragging = false
        dragSegments = 0
        panned = false
    }

    /** 手势结束：把最后那点零头也发出去（不然慢速小幅滚动会"丢最后一下"）。 */
    internal fun finishScroll(bitmap: Bitmap) {
        scrolling = false
        if (abs(scrollAccum) >= 2f) sendScroll(scrollAccum, lastScrollAtX, lastScrollY, bitmap)
        scrollAccum = 0f
    }

    /**
     * ⭐ **把这一下拖动报上去** ✓✓（只有 [ScreenFit.ORIGINAL] 那一档会调 ✓）。
     *
     * ⚠️ **报的是【这一下的增量】，不是总位移** ✗✓ ——
     * **边界在共有层**（`clampScreenOffset` ✓），**收方才有资格说"能到哪儿"** ✓；
     * 原生若自己攒总数 ✓，**钳过之后再攒就会越攒越偏** ✗✓。
     *
     * ⚠️ **连自己多大一起报** ✗✓：**帧尺寸就活在这一侧** ✓（画图要用 ✓），
     * **页面从来没收到过它** ✓ —— 与其新增一份要同步的状态 ✓，不如顺手带上 ✓
     *（**判据不破：原生只报数 ✓，边界仍由共有层算** ✓）。
     */
    internal fun notifyPan(dx: Float, dy: Float) {
        val o2 = JSONObject()
        val o = JSONObject()
        o.put("viewW", geometry().viewW.toString())
        o.put("viewH", geometry().viewH.toString())
        o.put("frameW", frame()?.width?.toString() ?: "0")
        o.put("frameH", frame()?.height?.toString() ?: "0")
        o.put("dx", dx.toString())
        o.put("dy", dy.toString())
        onPan(o2)
    }

    /**
     * 发一条滚动事件。
     *
     * **归一化的是"滚了多少"，不是"滚到哪"**：Client客户端只知道"我看到的这一屏的百分之几"，
     * Server服务端才知道那在本机是多少像素（两块屏幕不一样大）。位置同样按帧内比例给 ——
     * Server服务端要拿它把光标挪过去，因为**滚动事件打在哪个窗口上由光标位置决定**。
     */
    internal fun sendScroll(dyPanePx: Float, x: Float, y: Float, bitmap: Bitmap) {
        val point = ScreenTap.toFrameNormalized(geometry().viewW, geometry().viewH, bitmap.width, bitmap.height, x, y, geometry().fit, offX = geometry().offX, offY = geometry().offY)
        if (point == null) {
            android.util.Log.d(TAG, "滚动落在画面之外（黑边），没发")
            return
        }
        val scale = minOf(geometry().viewW.toFloat() / bitmap.width, geometry().viewH.toFloat() / bitmap.height)
        val drawnHeight = bitmap.height * scale
        if (drawnHeight <= 0f) return
        // 方向：**手指往上滑 = 想看后面的内容**（Client客户端通用），所以这里取负；
        // Server服务端再把"看后面"翻译成 CoreGraphics 的负 wheel 值（见 MacHostInput.scroll）。
        val dyNorm = (-dyPanePx / drawnHeight).toDouble()
        val (nx, ny) = point
        android.util.Log.d(TAG, "滚动 dy=${"%.3f".format(dyNorm)} 位置=($nx, $ny)")
        send(dev.aircontrol.app.screen.ScreenInputMessages.scroll(nx, ny, dyNorm))
    }

    /** 手指底下留个圈，让用户知道这一下发出去了（以及发到哪儿了）。 */
    internal fun markTap(x: Float, y: Float) {
        tapX = x
        tapY = y
        onRedraw()
        cancelClearTap()
        postDelayed(clearTap, 260)
    }

    internal fun handle(event: MotionEvent): Boolean {
        // ⚠️ **探针**（2026-09-26 加 ✓）：这一行在最前面 —— 分得清两种"点了没反应" ✗✓：
        //   * **完全看不到这行** → 触摸**根本没到**这个控件（被上层吃掉了 / 位置不对 ✓）；
        //   * 看到这行但后面没有「点击/滚动」→ 是 `canClick()` 或 `frame()` 把它挡了 ✓。
        // 之前只能靠猜 ✗（两种情况的表症一模一样 ✓）。
        // 用 verbose ✓：正常使用不刷屏 ✓，排查时 `logcat -s AirScreenTap:V` 就能看见 ✓。
        android.util.Log.v(TAG, "onTouchEvent ${event.actionMasked} @(${event.x.toInt()},${event.y.toInt()}) canClick=$canClick 有图=${frame() != null} 尺寸=${geometry().viewW}x${geometry().viewH}")
        // Server服务端还没说能不能点，或明说了不能点 → **完全不接管**触摸。
        //
        // ⚠️ 这两道门都是【静默】的 ✓（详见 `docs/testing.md` §19.B ✓）：
        // 挡下来时表现就是"点了没反应、日志里一个字都没有" ✗ —— 排查时先怀疑这里 ✓。
        if (!canClick) return false
        val bitmap = frame() ?: return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // ⭐ **点一下就抢焦点**（2026-09-26 补 ✓）：这样"键盘打进哪一块"才跟手 ✓。
                // 终端侧在它的手势里也这么做 ✓（`AirTerminalRenderView` 的 `requestFocusIfNeeded()` ✓）；
                // 画面侧原来【一次都没调过】✗ ⇒ 焦点永远留在终端 ✓ ⇒ 那条提示也就永远只报"终端" ✓。
                requestFocusIfNeeded()
                downX = event.x
                downY = event.y
                lastMoveX = event.x
                lastMoveY = event.y
                moved = false
                scrolling = false
                scrollAccum = 0f
                // 长按这一轮的临时状态一律清掉（上一次可能停在右键待定/拖拽里 ✓）
                dragging = false
                dragSegments = 0
                panned = false
                // ⚠️ **别让父容器半路把手势抢走**：Kuikly 的页面容器自己会拦截滑动，
                // 一旦它接管，后面的 MOVE 就不再送到这里 —— 表现是"滑了一大段只滚了一点点"
                // （实测：400px 的滑动只送出 172px 的位移，剩下的被父容器吃掉了 ✗）。
                holdIntercept()
                // 长按到点还没动 → 进拖拽（见 startDrag 的注释）
                cancelStartDrag()
                postDelayed(startDrag, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (cursorMode) {
                    // ⭐ **"手指动过没有"在这里记** ✓✓（2026-10-25 加 ✓）：
                    //   以前光标模式松手**无条件**发左键 ✗ ⇒ "拖光标"结束时会在落点多点一下 ✓。
                    //   判据用**手指离按下点的距离** ✓（不是光标走了多远 ✗）+ 自己的抖动阈值 ✓。
                    if (!moved && hypot(event.x - downX, event.y - downY) > touchSlop * 2) moved = true
                    // 手指位移 → **归一化增量** ✓（除以控件尺寸 ✓）⇒ 交给**共有层**的状态机 ✓。
                    // ⚠️ 增益／单步夹紧／边界／"真的变了才发"**全在 `ScreenCursor` 里** ✓ ——
                    //   这一层只干两件平台的事：**读手指在哪** ✓、**把结果发出去** ✓。
                    val dx = (event.x - lastMoveX) / geometry().viewW
                    val dy = (event.y - lastMoveY) / geometry().viewH
                    lastMoveX = event.x
                    lastMoveY = event.y
                    if (cursor.drag(dx.toDouble(), dy.toDouble())) {
                        send(
                            dev.aircontrol.app.screen.ScreenInputMessages.move(cursor.x, cursor.y),
                        )
                    }
                    return true
                }
                // ⭐⭐ **原始尺寸那一档：单指拖 = 平移画面** ✓✓（2026-09-30 加 ✓）。
                //   ⚠️ **必须排在光标/拖拽那两条【前面】** ✗✓ —— 那一档不缩放 ✓，
                //   画面通常比控件大 ✓ ⇒ **拖动的意思就是"看别处"** ✓，不是"移动远端光标" ✗，
                //   也不是"在桌面上拖拽" ✗（那两个是别的档里手指的意思 ✓）。
                //
                //   ⚠️ **只报增量、不自己攒** ✗✓（见 `notifyPan` 的注释 ✓）：
                //   **边界在共有层**（`clampScreenOffset` ✓）⇒ 攒了也白攒 ✓（钳完就对不上了 ✗）。
                if (dragging && geometry().fit == dev.aircontrol.app.view.ScreenFit.ORIGINAL) {
                    panned = true
                    notifyPan(event.x - lastMoveX, event.y - lastMoveY)
                    lastMoveX = event.x
                    lastMoveY = event.y
                    return true
                }
                if (dragging) {
                    // ⚠️⚠️ **第一次真的拖动时才发 `down`**（2026-10-25 改）——
                    //   长按之后**没动就松手 = 右键**（见 `ScreenClickRule`）。
                    //   所以"按住但只是抖了一下"不算拖拽 ✓：位移没过阈值就继续等 ✓。
                    //   `down` 的落点是**按下处** ✓（`dragNx/dragNy` ✓），不是当前手指处 ✗ ——
                    //   否则拖窗口会从"手指移开后的位置"开始 ✓。
                    if (dragSegments == 0 && hypot(event.x - downX, event.y - downY) <= touchSlop * 2) {
                        return true
                    }
                    val now = System.currentTimeMillis()
                    // 限频 40ms：拖拽要的是"跟得上"，不是"每秒一百条"
                    if (now - lastDragAt >= 40) {
                        val p = ScreenTap.toFrameNormalized(
                            geometry().viewW, geometry().viewH, bitmap.width, bitmap.height, event.x, event.y,
                            geometry().fit,
                            offX = geometry().offX,
                            offY = geometry().offY,
                        )
                        if (p != null) {
                            if (dragSegments == 0) {
                                android.util.Log.d(TAG, "拖拽真正开始 —— 补发 down ($dragNx, $dragNy)")
                                send(dev.aircontrol.app.screen.ScreenInputMessages.down(dragNx, dragNy))
                            }
                            lastDragAt = now
                            dragSegments += 1
                            send(dev.aircontrol.app.screen.ScreenInputMessages.move(p.first, p.second))
                        }
                    }
                    return true
                }
                if (!scrolling) {
                    // 越过阈值就算"拖"：这一轮不再是点击，也**不再可能变成拖拽**
                    //（长按要求手指基本没动过 —— 动了就是把意图说清楚了）
                    if (hypot(event.x - downX, event.y - downY) > touchSlop * 2) {
                        moved = true
                        scrolling = true
                        lastScrollY = event.y
                        cancelStartDrag()
                    }
                    return true
                }
                // ⚠️ **必须把「历史采样点」也算上** —— Android 会把来不及处理的 MOVE
                // **合并**成一个事件（`historySize > 0`，中间那些点只存在于 history 里）。
                // 只读 `event.y` 的话，一次快滑会**丢掉大部分位移**：实测一次 400px 的滑动
                // 只送出 ~150px（改成读 history 之后才对得上）。
                var prevY = lastScrollY
                for (i in 0 until event.historySize) {
                    val hy = event.getHistoricalY(i)
                    accumulateScroll(hy - prevY, event.getHistoricalX(i), hy, bitmap)
                    prevY = hy
                }
                accumulateScroll(event.y - prevY, event.x, event.y, bitmap)
                lastScrollY = event.y
                true
            }
            MotionEvent.ACTION_UP -> {
                cancelStartDrag()
                if (cursorMode) {
                    // ⭐ **点一下 = 在【光标处】点击** ✓（不是手指处 ✗ —— 这就是触控板的手感 ✓）
                    // ⭐⭐ **长按松手 = 右键；拖动过 = 什么都不点** ✓✓（2026-10-25 改 ✓）
                    //   ⚠️ 原来这里**无条件**发左键 ✗ ⇒ 每次"拖光标"松手都会在落点多点一下 ✓。
                    val pressMs = event.eventTime - event.downTime
                    val movedPx = hypot(event.x - downX, event.y - downY).toDouble()
                    when (ScreenClickRule.release(pressMs, movedPx, touchSlop * 2.0)) {
                        ScreenClickRule.Release.RIGHT -> {
                            android.util.Log.d(TAG, "右键（光标模式，长按松手）→ 光标处 (${cursor.x}, ${cursor.y})")
                            send(ScreenInputMessages.click(cursor.x, cursor.y, button = "right"))
                        }
                        ScreenClickRule.Release.LEFT -> {
                            send(ScreenInputMessages.click(cursor.x, cursor.y))
                        }
                        ScreenClickRule.Release.NONE -> {
                            android.util.Log.d(TAG, "光标模式：手指拖动过 ⇒ 松手不点")
                        }
                    }
                    releaseIntercept()
                    return true
                }
                if (dragging) {
                    val dragged = dragSegments > 0 || panned
                    if (ScreenClickRule.longPressReleaseIsRightClick(dragged)) {
                        // 长按了、但没动 ⇒ **右键** ✓（落点是按下的地方 ✓，不是松手的地方 ✗）
                        markTap(downX, downY)
                        send(ScreenInputMessages.click(dragNx, dragNy, button = "right"))
                        android.util.Log.d(TAG, "右键（长按松手，没拖）→ ($dragNx, $dragNy)")
                    } else if (dragSegments > 0) {
                        endDrag(event.x, event.y, bitmap)
                    } else {
                        // ORIGINAL 档的长按平移：没有按下过任何键 ⇒ 松手时也没有键要松 ✓
                        android.util.Log.d(TAG, "长按平移画面结束（不需要 up）")
                    }
                    resetDrag()
                    releaseIntercept()
                } else if (scrolling) {
                    // 抬手那一下也可能带一段位移（最后一个 MOVE 到 UP 之间），别丢
                    accumulateScroll(event.y - lastScrollY, event.x, event.y, bitmap)
                    lastScrollY = event.y
                    finishScroll(bitmap)
                    releaseIntercept()
                } else if (!moved) {
                    sendTap(event.x, event.y, bitmap)
                }
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelStartDrag()
                moved = true
                scrolling = false
                scrollAccum = 0f
                // ⚠️ **被系统收走手势时也必须把 up 发出去** —— 否则对面那个鼠标键
                // 一直按着，用户回到那台机器上会发现"鼠标粘住了" ✗（这种错最讨厌：
                // 手机这边什么都没显示，问题全留在别人桌面上）。
                // ⚠️ 但**只有真的按下过才发 up** ✓（长按还没动就被收走 ⇒ 对面什么都没按过 ✗）。
                if (dragging) {
                    if (dragSegments > 0) endDrag(event.x, event.y, bitmap)
                    resetDrag()
                }
                true
            }
            else -> superTouch(event)
        }
    }
}
