package dev.aircontrol.app.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.aircontrol.app.scan.ScanBridge
import com.tencent.kuikly.core.render.android.adapter.KuiklyRenderAdapterManager
import com.tencent.kuikly.core.render.android.IKuiklyRenderExport
import com.tencent.kuikly.core.render.android.expand.KuiklyRenderViewBaseDelegator
import com.tencent.kuikly.core.render.android.expand.KuiklyRenderViewBaseDelegatorDelegate
import dev.aircontrol.app.view.AirScreenView
import dev.aircontrol.app.view.AirTerminalView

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 必须先于 onAttach：截图是 base64 data URI，默认适配器不认
        KuiklyRenderAdapterManager.krImageAdapter = AirImageAdapter()
        setContentView(R.layout.activity_main)
        container = findViewById(R.id.hr_container)
        requestNotificationPermission()
        // 把启动器交给桥：Kuikly 页面里调 scanQrCode 时由这里真正拉起相机。
        // 相机权限由 zxing 的扫码界面自己申请（manifest 里已声明）。
        ScanBridge.launcher = {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("对准执行端显示的二维码")
                    // 竖屏锁死：二维码贴在电脑屏幕上，横竖晃容易对不上焦
                    .setOrientationLocked(true)
                    .setBeepEnabled(false),
            )
        }
        delegator.onAttach(container, "", PAGE_NAME, mapOf("appId" to 1))
    }

    /** Android 13+ 起通知要运行时授权；不给就没有「摇醒人」的能力。 */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    override fun onResume() {
        super.onResume()
        delegator.onResume()
    }

    override fun onPause() {
        super.onPause()
        delegator.onPause()
    }

    override fun onDestroy() {
        // 解绑：这个 lambda 捕获了 Activity，留着会泄漏
        ScanBridge.launcher = null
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

    private companion object {
        /** 与 shared 里 @Page("console") 对应。 */
        const val PAGE_NAME = "console"
        const val REQUEST_NOTIFICATIONS = 100
    }
}
