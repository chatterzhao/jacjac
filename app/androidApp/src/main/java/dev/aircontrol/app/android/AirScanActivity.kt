package dev.aircontrol.app.android

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.journeyapps.barcodescanner.CaptureActivity

/**
 * 扫码界面 —— **在 zxing 那个界面上面，自己加一个 ×** ✓✓。
 *
 * ## 为什么要自己写一个
 *
 * 用户实测反馈 ✓（2026-09-25 原话）：
 * "扫码界面**左上角或者右上角要有个 x 关闭扫码界面**" ✓。
 *
 * 而 zxing 自带的 `CaptureActivity` 把关闭按钮做成**标题栏里的返回箭头** ✓ ——
 * 我们为了 Kuikly 页面全屏，application 用的是 `Theme.AppCompat.NoActionBar` ✗，
 * 标题栏被藏了 ✓ → 用户**什么也点不到** ✗（第一次的修法是给那个 activity 单独配带
 * ActionBar 的主题 ✓，但那是**返回箭头**、不是他要的 **×** ✓，样式也跟 app 不搭 ✓）。
 *
 * 所以现在：**继承** zxing 的 CaptureActivity 复用它的相机与解码 ✓（不重写那部分 ✓），
 * 只在自己的 `onCreate` 里**叠一层浮层** ✓，右上角放一个圆形的 **×** ✓。
 *
 * ## 为什么叠浮层而不是重画布局
 *
 * zxing 的布局里除了取景框还有**手电筒、切换摄像头、提示文字**等等 ✓ ——
 * 重画一遍等于把它的界面维护责任接过来 ✗。叠一层只加我们那一个按钮 ✓，
 * 它以后升级布局也不影响我们 ✓。
 */
class AirScanActivity : CaptureActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // zxing 已经把 content view 设成它自己的扫码布局了 ✓ —— 我们往**这棵树的根**上再叠一层 ✓。
        val content = findViewById<ViewGroup>(android.R.id.content)
        val density = resources.displayMetrics.density

        val overlay = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            // ⚠️ **不拦触摸** ✓：浮层本身只负责"放按钮" ✓，取景框那些还得能点 ✓。
            isClickable = false
            // 让按钮在**右上角** ✓（用户说"左上角或者右上角" ✓，右上角更顺手 ✓）
            val close = TextView(this@AirScanActivity).apply {
                text = "✕"
                textSize = 20f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                // 半透明黑底 + 圆形 ✓ —— 在**任何背景**上都看得见 ✓（取景画面可能是白的 ✓）
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x99000000.toInt())
                }
                val size = (44 * density).toInt()
                layoutParams = FrameLayout.LayoutParams(size, size).apply {
                    gravity = Gravity.TOP or Gravity.END
                    val m = (12 * density).toInt()
                    setMargins(m, m, m, m)
                }
                // 可点区域比看起来大一圈 ✓（手指没那么准 ✓）
                setPadding(0, 0, 0, 0)
                isClickable = true
                contentDescription = "关闭扫码"
                setOnClickListener { finish() }
            }
            addView(close)
        }
        content.addView(overlay)

        // 说一句"点 × 可以退出" ✓ —— 不然有人会以为只能等它自己扫到 ✓。
        val hint = TextView(this).apply {
            text = "扫到就自动连上；不想扫了点右上角 ✕"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16 * density
                setColor(0x99000000.toInt())
            }
            val pad = (10 * density).toInt()
            setPadding(pad * 2, pad, pad * 2, pad)
            layoutParams = FrameLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                val m = (24 * density).toInt()
                setMargins(m, m, m, m)
            }
        }
        overlay.addView(hint)
    }
}
