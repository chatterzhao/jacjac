package dev.aircontrol.app.android

import android.view.View
import android.view.WindowManager
import android.graphics.Color
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.aircontrol.app.deeplink.DeepLink
import dev.aircontrol.app.image.ImageBridge
import dev.aircontrol.app.image.PickedImage
import dev.aircontrol.app.files.UploadBridge
import dev.aircontrol.app.scan.ScanBridge
import com.tencent.kuikly.core.render.android.adapter.KuiklyRenderAdapterManager
import com.tencent.kuikly.core.render.android.IKuiklyRenderExport
import com.tencent.kuikly.core.render.android.expand.KuiklyRenderViewBaseDelegator
import com.tencent.kuikly.core.render.android.expand.KuiklyRenderViewBaseDelegatorDelegate
import dev.aircontrol.app.view.AirScreenView
import dev.aircontrol.app.view.AirTerminalView
import dev.aircontrol.app.update.testLatestJsonUrl
import dev.aircontrol.app.update.UpdateRetry
import dev.aircontrol.app.page.DebugViewHooks

/**
 * Phase 0 宿主壳：只负责把一个容器交给 Kuikly renderView，页面逻辑全在 shared 的 Kuikly 代码里。
 * 对标参考项目 DshMobile 的 KuiklyRenderActivity。
 */
class KuiklyRenderActivity : AppCompatActivity(), KuiklyRenderViewBaseDelegatorDelegate {

    private lateinit var container: ViewGroup
    private val delegator = KuiklyRenderViewBaseDelegator(this)

    /**
     * 扫码（ADR-5 扫码配对）。
     *
     * 用 AndroidX 的 Activity Result API，结果直接回调到这里，
     * 不用重写 onActivityResult、也不用管 requestCode 撞号。
     */
    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        ScanBridge.deliver(result.contents)
    }

    /**
     * 选图。用 `GetContent` 传 MIME 通配而不是 `PickVisualMedia` ——
     *（前者只要求传一个 MIME 字符串，旧机上也能用；后者要求较新的 androidx activity。）
     */
    /**
     * 选图结果**先存下来**，等 `onPostResume` 再回给 Kuikly。
     *
     * ⚠️ 交付时机不是"越快越好"，而是**根本不能从这里回灌 Kuikly**。
     *
     * 相册回来时那条调用栈是 Activity 的；在上面碰任何 Kuikly API
     *（连 `setTimeout` 都算）都会断言失败直接 FATAL。实测踩过两次：
     * 直接在结果回调里改状态崩、改用 `onPostResume` 交付**也**崩。
     * Kuikly 的桥 API 要的不是"Android 主线程"，是**它自己的调用栈**。
     *
     * 所以 `ImageBridge.deliver` 现在**只把结果放槽里**，
     * Kuikly 侧用自己的 `setTimeout` 轮询去取。
     */
    private var pendingPickedImage: PickedImage? = null
    private var hasPendingPickedImage = false

    /**
     * 上传用的文件选择器（手机 → 那台机器 ✓）。
     *
     * 用 `OpenDocument` 而不是 `GetContent` ✗：前者能选**任意类型** ✓（getContent 要指定
     * mime ✓，而"我想把这个文件传上去"不该被类型限制住 ✗）。
     */
    private val uploadLauncher = registerForActivityResult(
        // ⚠️ **多选** ✓（2026-09-23 从 OpenDocument 换成它）：用户想"把这几张照片传上去"时，
        // 一次只能选一个是很难受的 ✓。仍然不限制类型 ✓（`*/*`）。
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        // ⚠️ 加这行日志是**被逼的** ✗：真机上点了文件之后什么都没发生 ✓，
        // 而"回调没来""uri 是空""读失败"三种情况在界面上长得一模一样 ✗✓ ——
        // 分不清就先让它自己说 ✓（这个项目里已经学过好几次了 ✓）。
        android.util.Log.i("AirControl", "upload launcher 回调：${uris.size} 个 uri")
        if (uris.isEmpty()) {
            UploadBridge.deliverCancelled()   // 只放槽里 ✓（不能在这里碰 Kuikly ✗）
            return@registerForActivityResult
        }
        val files = mutableListOf<Pair<String, ByteArray>>()
        var skipped = 0
        uris.forEach { uri ->
            val got = runCatching { readPickedFile(uri) }
                .onFailure { android.util.Log.w("AirControl", "读选中的文件失败", it) }
                .getOrNull()
            if (got == null) skipped++ else files.add(got)
        }
        // ⚠️ **有读不到的要说出来** ✗：悄悄少传几个，用户以为都传上去了 ✓。
        if (skipped > 0) {
            UploadBridge.hostNote = "有 $skipped 个文件读不到（可能是权限、太大、或已被移走），其余照常传"
        }
        if (files.isEmpty()) return@registerForActivityResult
        android.util.Log.i("AirControl", "upload 拿到 ${files.size} 个文件：" + files.joinToString { "${it.first}(${it.second.size})" })
        // ⚠️ **只放槽里** ✓ —— 这一句原来写成"直接回调进 Kuikly" ✗，结果回调跑在 Android
        // 主线程上 ✓、Kuikly 状态被丢掉 ✗，界面上什么都不动 ✓（实测耗了好几轮才查清 ✓）。
        UploadBridge.deliverAll(files)
    }

    /**
     * 把选中的文件整个读进来。
     *
     * ⚠️ **有上限** ✓（64MB）：手机上一个手滑选到几百 MB 的视频，读进内存会直接 OOM ✗ ——
     * 界面宁可说"这个太大了，先用别的办法"，也不要闪退 ✗。
     */
    private fun readPickedFile(uri: android.net.Uri): Pair<String, ByteArray>? {
        val resolver = contentResolver
        val name = queryDisplayName(uri) ?: "upload.bin"
        val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (size > MAX_UPLOAD_BYTES) return null
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.size > MAX_UPLOAD_BYTES) return null
        return name to bytes
    }

    private fun queryDisplayName(uri: android.net.Uri): String? = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        }
    }.getOrNull()

    private val imageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        pendingPickedImage = uri?.let { readScaledImage(it) }
        hasPendingPickedImage = true
    }

    /** 一次上传的上限（64MB ✓）：超过它读进内存会 OOM ✗。Server服务端那边另有 256MB 上限 ✓。 */
    private val MAX_UPLOAD_BYTES = 64L * 1024 * 1024

    /**
     * ⚠️ **自绘浮层要吃掉返回键** ✓✓（2026-09-26 修 ✓）。
     *
     * 实测：确认框【断开连接？】开着时按 Back ✗ —— **对话框不会被取消**，
     * 而是**穿透到这里 ⇒ 直接退出 app** ✓（退到 Android 桌面 ✓，还顺带把终端连接拆了 ✓）。
     * 这里挡一下：**浮层开着就不退**（用户点「取消」即可 ✓，出口是明确的 ✓）；
     * **没浮层时照旧交给系统** ✓（无浮层时 Back 退出是正常行为 ✓，不能改 ✗）。
     */
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (OverlayGate.open) return                 // 浮层开着 ⇒ 不退（用户点「取消」即可 ✓）
        // ⚠️ **连着机器时，Back 只退后台、不退出** ✓✓（2026-09-26 加 ✓）：
        // 退出会**同时断掉 `/ws` 与 `/term`** ✗，而用户往往只是想"先干点别的" ✓；
        // 退后台则连接留着 ✓，回来还在原处 ✓。
        // **没连着时保持 Android 惯例** ✓（主界面返回即退出 ✓，不能一起改掉 ✗）。
        if (OverlayGate.connected) {
            moveTaskToBack(true)
            return
        }
        super.onBackPressed()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (hasPendingPickedImage) {
            hasPendingPickedImage = false
            val picked = pendingPickedImage
            pendingPickedImage = null
            ImageBridge.deliver(picked)
        }
    }

    /**
     * 读图 → **缩到长边 1600px 以内** → JPEG 85 → base64。
     *
     * 为什么要缩：相册原图 3–8MB，base64 后再涨三分之一，而 daemon 的入站帧
     * 上限是 16MB。不缩的话一条带图的消息就可能顶穿上限，表现是"发出去没反应"。
     *
     * 为什么 1600px：足够让多模态模型看清截图里的文字与界面，
     * 又不至于让一条消息变得又大又慢（实测 1600px / JPEG 85 大约 200–500KB）。
     */
    private fun readScaledImage(uri: android.net.Uri): PickedImage? = runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, MAX_IMAGE_EDGE)
        }
        val bitmap = contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, opts)
        } ?: return@runCatching null

        // 再按比例精确缩一次（inSampleSize 只能取 2 的幂，可能仍大于上限）
        val scaled = scaleDown(bitmap, MAX_IMAGE_EDGE)
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        val bytes = out.toByteArray()
        PickedImage(
            dataBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
            mimeType = "image/jpeg",
            approxBytes = bytes.size,
        )
    }.getOrNull()

    /** `inSampleSize` 只能取 2 的幂：取到"再缩就小于目标"的那一档。 */
    private fun sampleSizeFor(w: Int, h: Int, maxEdge: Int): Int {
        var sample = 1
        while (w / (sample * 2) >= maxEdge && h / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }

    private fun scaleDown(src: android.graphics.Bitmap, maxEdge: Int): android.graphics.Bitmap {
        val longEdge = maxOf(src.width, src.height)
        if (longEdge <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longEdge
        return android.graphics.Bitmap.createScaledBitmap(
            src,
            (src.width * ratio).toInt().coerceAtLeast(1),
            (src.height * ratio).toInt().coerceAtLeast(1),
            true,
        )
    }

    /**
     * **让窗口铺满**（edge-to-edge ✓）—— 2026-09-30 加 ✓，照 Kuikly 官方模板 ✓。
     *
     * ⚠️ 铺满之后**内容会顶到系统栏下面** ✗ —— 所以**必须配合页面侧的安全区**
     * （`ConsolePage.kt` 根节点把 `pagerData.safeAreaInsets` 加进 padding ✓）。
     * **两者是一件事的两半**，单独改任何一半都是坏的 ✗✓。
     */
    @Suppress("DEPRECATION")
    private fun setupImmersiveMode() {
        window?.apply {
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = Color.TRANSPARENT
            // ⚠️ 不要加 SYSTEM_UI_FLAG_LIGHT_STATUS_BAR ✗ —— 本应用是深色底，
            //    那一位会把状态栏图标变黑 ⇒ 压在黑底上看不见 ✓（官方模板是给浅色应用的 ✓）。
            decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 只给 debug 构建：用 Intent extra 把检查更新指向本地 latest.json，
        // 端到端验「检查 → 下载 APK → 拉起安装器」，不必真发一个 0.2.8。
        if (BuildConfig.DEBUG) {
            intent?.getStringExtra("aircontrol.updateLatest")?.let { testLatestJsonUrl = it }
            intent?.getStringExtra("aircontrol.view")?.let { DebugViewHooks.initialView = it }
            if (intent?.getBooleanExtra("aircontrol.controls", false) == true) {
                DebugViewHooks.openControls = true
            }
        }
        // ⚠️⚠️ **edge-to-edge（2026-09-30 加 ✓，照 Kuikly 官方模板 ✓）** ✗✓
        //
        // 官方 `docs/QuickStart/android.md:113` 的 `setupImmersiveMode()` 就是这个意思 ✓：
        // Kuikly 的预期是**你把窗口铺满** ✓，**安全区由页面侧的
        // `pagerData.safeAreaInsets` 来让开** ✓（见 `ConsolePage.kt` 根节点的 padding ✓）。
        //
        // ⚠️ **为什么非做不可** ✗✓：Android 的 `SafeAreaCompat.getInsets(view)`
        // 读的是**窗口的系统栏 inset** ✓ —— **不管你铺没铺满，它照样报高度** ✓。
        // ⇒ 我们**不铺满**的话，就是"系统让一次 ＋ 页面再让一次" ⇒ **双重留白** ✗✗。
        //
        // ⚠️ **和官方模板的唯一差别** ✗✓：模板里有 `SYSTEM_UI_FLAG_LIGHT_STATUS_BAR`
        //（深色图标 ✓）—— 那是给**浅色应用**的 ✓。**本应用是深色底** ✗，
        // 照抄会让**状态栏图标变黑、压在黑底上 ⇒ 看不见** ✗。
        // ⇒ 这里**不加**那一位 ✓（保持系统默认的浅色图标 ✓）。
        setupImmersiveMode()
        // 必须先于 onAttach：截图是 base64 data URI，默认适配器不认
        KuiklyRenderAdapterManager.krImageAdapter = AirImageAdapter()
        setContentView(R.layout.activity_main)
        container = findViewById(R.id.hr_container)
        // ⚠️ **不要在这里请求通知权限。**
        //
        // 原来就是这一行：用户**还没连上任何东西**，第一眼看到的就是一个系统弹窗 ✗
        // （实测：首次启动时 App 自己的引导被它整个盖住）。多数人会拒绝，
        // 而 Android **拒绝两次之后就不再问了** —— "agent 要审批时摇醒你"这个能力**永久丢失** ✗。
        //
        // 通知的用处只在**连上之后**才存在，所以时机改到"第一次连上"：
        // 页面侧调 [dev.aircontrol.app.scan.NotifyBridge]，在这里注册。
        // 把启动器交给桥：Kuikly 页面里调 scanQrCode 时由这里真正拉起相机。
        // 相机权限由 zxing 的扫码界面自己申请（manifest 里已声明）。
        // 剪贴板要用 Context；这里是唯一拿得到的地方（Kuikly 页面回调里只有页面 id）。
        ImageBridge.launcher = { imageLauncher.launch("image/*") }
        UploadBridge.launcher = {
            // "*/*" = 任意类型 ✓
            android.util.Log.i("AirControl", "upload launcher 启动")
            runCatching { uploadLauncher.launch(arrayOf("*/*")) }
                .onFailure { android.util.Log.w("AirControl", "upload launcher 起不来", it) }
        }
        ScanBridge.launcher = {
                // ⚠️ **先置位再拉起** ✓（用户报"没反应" ✓）—— 这样页面就能区分
                // "相机根本没开" ✗ 和 "开了但没扫到" ✓，而不是两种都只看到"没反应" ✓。
                ScanBridge.markLaunched()
            scanLauncher.launch(
                ScanOptions()
                    // ⚠️ **换成我们自己的扫码界面** ✓✓（2026-09-25 加，用户要"右上角有个 ×" ✓）——
                    // 它继承 zxing 的 CaptureActivity（相机/解码照旧 ✓），只在上面叠一个 × ✓
                    //（`app/androidApp/.../AirScanActivity.kt` ✓ 里有为什么这么做的完整理由 ✓）。
                    .setCaptureActivity(AirScanActivity::class.java)
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("对准Server服务端显示的二维码")
                    // 竖屏锁死：二维码贴在电脑屏幕上，横竖晃容易对不上焦
                        // ⚠️ **锁"竖屏"** ✓✓（2026-09-25 改，用户反馈 ✓："Client客户端，扫码界面**不要自动旋转屏幕**" ✓）——
                        // 原来只有 `setOrientationLocked(true)` ✗：它锁的是**当前方向** ✓，
                        // 手机本来就横着时就锁成**横屏** ✗，不是用户要的 ✓。
                        // ⚠️ 竖屏改用**清单**锁 ✓（`ScanOptions` 在 4.3.0 里**没有** `setScreenOrientation` ✗，
                        // 而且清单里 lock 更可靠 ✓ —— 见 AndroidManifest 里那个 activity 的 `screenOrientation="portrait"` ✓）。
                        // `setOrientationLocked(true)` 保留 ✓：它管"扫码界面内部不再跟着转" ✓。
                        .setOrientationLocked(true)
                    .setBeepEnabled(false),
            )
        }
        // 深链：冷启动时 intent.data 就是那个 aircontrol://…
        DeepLink.deliver(intent?.dataString)
        delegator.onAttach(container, "", PAGE_NAME, mapOf("appId" to 1))
    }

    /** Android 13+ 起通知要运行时授权；不给就没有「摇醒人」的能力。 */
    /** 本进程是否已经问过 —— 权限被拒后再刷一次页面不该**再弹一次** ✗。 */
    // ⚠️⚠️ **必须"问过就永不再问"，而且要跨进程记住** ✗✓（2026-09-29 真机实测踩到 ✓）：
    //   原来这里是 `private var notifyAsked = false` ✗ —— 一个**进程内**的标志 ✓
    //   ⇒ 它只能防"同一次运行里重复弹" ✓，**每次冷启动都重置** ✗
    //   ⇒ 结果：用户明明点了「不允许」，**每次打开 App 都再弹一遍** ✗（这就是骚扰 ✓）。
    //   改成写进 SharedPreferences ✓ ⇒ 一次安装最多问一次 ✓；
    //   想开的人走 App 里那条「去开启通知」✓（它跳系统设置页 ✓）—— 这也是 Android 推荐的做法 ✓。
    private val notifyPrefs by lazy { getSharedPreferences("aircontrol", MODE_PRIVATE) }
    private var notifyAsked: Boolean
        get() = notifyPrefs.getBoolean("notify_asked", false)
        set(v) { notifyPrefs.edit().putBoolean("notify_asked", v).apply() }

    private fun requestNotificationPermission() {
        // ⚠️ **`requestPermissions` 只在主线程调。**
        //
        // 这个函数是从页面侧（`mirror()` 里）调过来的，而那段逻辑跑在 Kuikly
        // 自己的线程上 —— 那不是 UI 线程。**碰 UI 就得在主线程**，转一手；
        // 谁调都不会把Server服务端的流程带崩。
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread { requestNotificationPermission() }
            return
        }
        if (notifyAsked) return
        notifyAsked = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    /**
     * 应用已在跑时又收到一个 aircontrol://…（点通知、点聊天里的链接）。
     *
     * manifest 里声明了 `singleTask`，所以不会新建实例，而是走到这里。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (BuildConfig.DEBUG) {
            intent.getStringExtra("aircontrol.updateLatest")?.let { testLatestJsonUrl = it }
            intent.getStringExtra("aircontrol.view")?.let { DebugViewHooks.initialView = it }
            if (intent.getBooleanExtra("aircontrol.controls", false)) {
                DebugViewHooks.openControls = true
            }
        }
        val uri = intent.dataString ?: return
        // ⚠️ **必须丢到后台线程投递，不能在主线程碰 Kuikly。**
        //
        // Kuikly 的页面逻辑跑在专用 KTV 线程上，它的 `callNative` 里有
        // `assert(!isMainThread())`——**在主线程调用任何 Kuikly API（连 setTimeout）
        // 都会断言失败把应用搞崩**。实测崩过两次：
        //   ① 直接在 onNewIntent 里投递 → 崩
        //   ② 换成 container.post（仍在主线程）→ 照样崩
        //
        // 项目里的 AirTerminalRenderView 也是从后台线程回调进 Kuikly 的，
        // 同一个道理。这里起个短线程投递即可——一次点击，开销可忽略。
        Thread({ DeepLink.deliver(uri) }, "aircontrol-deeplink").start()
    }

    override fun onResume() {
        super.onResume()
        // 从「允许安装未知应用」设置页回来：权限开了就通知页面自动继续下载。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            UpdateRetry.onResume(packageManager.canRequestPackageInstalls())
        }
        delegator.onResume()
    }

    override fun onPause() {
        super.onPause()
        delegator.onPause()
    }

    override fun onDestroy() {
        // 解绑：这个 lambda 捕获了 Activity，留着会泄漏
        ScanBridge.launcher = null
        DeepLink.onArrive = null
        super.onDestroy()
        delegator.onDetach()
    }

    /** 注册自定义 View：名字必须与 Kuikly 侧 `viewName()` 完全一致。 */
    override fun registerExternalRenderView(kuiklyRenderExport: IKuiklyRenderExport) {
        super.registerExternalRenderView(kuiklyRenderExport)
        with(kuiklyRenderExport) {
            renderViewExport(
                AirTerminalView.VIEW_NAME,
                { context -> AirTerminalRenderView(context) },
                null,
            )
            // 像素通道（ADR-10）：与终端平行的一条自持 socket 控件
            renderViewExport(
                AirScreenView.VIEW_NAME,
                { context -> AirScreenRenderView(context) },
                null,
            )
        }
    }

    /**
     * ⚠️⚠️ **注册自定义 Module** ✗✓（2026-10-01 加 ✓）——
     * **这是 Kuikly 官方那条路上【Android 这半必须有的一步** ✓**】**。
     *
     * ## 它替掉了什么 ✗
     *
     * 原来这里是一句手动挂桥 ✓：
     * ```kotlin
     * NotifyBridge.ask = { requestNotificationPermission() }
     * ```
     * **⇒ `kuikly-architecture` 第四节点名的就是它** ✓：
     * **没有 `moduleName` 契约 ⇒ 宿主漏注册就【静默无效】** ✗✓
     *（**iOS 侧就真的漏了一整年** ✓，见 `docs/architecture.md` ✓）。
     *
     * ## ⚠️ 名字必须与 Kuikly 侧 `moduleName()` 一字不差 ✗✓
     *
     * 两边写岔了，**行为是"什么都不发生"** ✗ ——
     * **所以 Kuikly 侧那半加了一句"拿不到就喊一声"** ✓
     *（`ConsolePage` 传给 `ConsoleCtx` 的那个 `askNotify` 回调里 ✓）。
     */
    override fun registerExternalModule(kuiklyRenderExport: IKuiklyRenderExport) {
        super.registerExternalModule(kuiklyRenderExport)
        with(kuiklyRenderExport) {
            moduleExport(AirNotifyModule.MODULE_NAME) { AirNotifyModule() }
            moduleExport(AirClipboardModule.MODULE_NAME) { AirClipboardModule() }
        }
    }

    private companion object {
        /** 与 shared 里 @Page("console") 对应。 */
        const val PAGE_NAME = "console"
        const val REQUEST_NOTIFICATIONS = 100
    }
}

/** 图片长边上限（见 `readScaledImage` 的注释）。 */
private const val MAX_IMAGE_EDGE = 1600
