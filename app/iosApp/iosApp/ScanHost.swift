import Foundation
import UIKit
import AVFoundation
import Shared

/**
 * **iOS 侧的「扫码」宿主** ✓✓（2026-09-30 加 ✓）。
 *
 * ## 为什么必须有它 ✗✓
 *
 * 与 `ImagePickHost` / `UploadHost` 同一个病 ✓：共享层 `ScanBridge` 是"**等宿主注册**"的纯逻辑 ✓，
 * Android 注册了 ✓、**iOS 从来没注册过** ✗ ⇒ `ScanBridge.start()` 直接
 * "当作这次没扫到" ✓ ⇒ **点扫码没有任何反应** ✗✓。
 *
 * ## ⚠️ 抄 Android 那条教训：**先 `markLaunched()`，再拉起** ✗✓
 *
 * Android 那边的注释写得明白 ✓（`KuiklyRenderActivity` ✓）：
 * 「**先置位再拉起** ✓（用户报"没反应" ✓）—— 这样页面就能区分
 * **"相机根本没开"** ✗ 和 **"开了但没扫到"** ✓，而不是两种都只看到"没反应" ✓。」
 * ⇒ 这里**照做** ✓：`ScanBridge.markLaunched()` 必须在 `present` **之前** ✓。
 *
 * ## ⚠️ 模拟器没有摄像头 ✗✓
 *
 * `AVCaptureDevice.default(...)` 会返回 nil ✓ ⇒ **不能直接崩** ✗，
 * 要**把话说清楚**（"这台设备没有可用的相机" ✓）**并且照样 `deliver(nil)`** ✓ ——
 * 否则页面那边的 `pollScanResult` 会**一直转到超时** ✓（表现就是"卡住"✗）。
 *
 * ## 与 Android 对齐的点 ✓
 *
 * - 只要 **QR** ✓（Android 是 `setDesiredBarcodeFormats(QR_CODE)` ✓）；
 * - **竖屏锁死** ✓（Android 锁竖屏 ✓，理由是"二维码贴在电脑屏幕上，横竖晃容易对不上焦" ✓）；
 * - 界面上要有**一个 × 关闭** ✓（Android 那份是用户明确要的 ✓，`AirScanActivity` ✓）；
 * - 不要提示音 ✓（Android `setBeepEnabled(false)` ✓）。
 */
@objcMembers
final class ScanHost: NSObject {

    /// 在 App 起来时调一次 ✓（见 `iOSApp.swift` ✓）。
    static func register() {
        ScanBridge.shared.launcher = {
            present()
        }
        NSLog("[AirControl] ScanBridge.launcher 注册%@",
              ScanBridge.shared.launcher != nil ? "成功 ✓" : "失败 ✗（还是 null）")
    }

    private static func present() {
        // ⚠️⚠️ **必须先回主线程** ✗✓（2026-09-30 修 ✓，**崩溃的真因** ✓）
        //
        // 这个函数是**从 Kotlin 侧调进来的**（`ScanBridge.start()` ✓），
        // 而 **Kuikly 线程【不是】主线程** ✗✓ ⇒ 原来直接 `root.present(...)` ✗
        // ⇒ UIKit 在**后台线程**上碰布局引擎 ⇒ 抛：
        //   `NSInternalInconsistencyException: Modifications to the layout engine
        //    must not be performed from a background thread…` ✓（实测原文 ✓）
        // ⇒ Kotlin/Native 的 terminate handler 接住 ⇒ **整个应用 abort** ✗✗。
        //
        // ⚠️ 注意 `markLaunched()` **留在外面** ✓：它是**纯字段写入**（`@Volatile` ✓）
        //   ⇒ 任何线程都安全 ✓，而且要**在拉起之前**置位 ✓（那是 Android 用真机换来的教训 ✓）。
        ScanBridge.shared.markLaunched()

        DispatchQueue.main.async {
            guard let root = topViewController() else {
                // 连宿主窗口都没有 ⇒ 当作没扫到 ✓，别让页面干等 ✓
                ScanBridge.shared.deliver(scanned: nil)
                return
            }
            let vc = ScanViewController()
            vc.modalPresentationStyle = .fullScreen
            root.present(vc, animated: true)
        }
    }

    private static func topViewController() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes
            .first { $0.activationState == .foregroundActive } as? UIWindowScene
        var top = scene?.windows.first { $0.isKeyWindow }?.rootViewController
        while let presented = top?.presentedViewController { top = presented }
        return top
    }
}

/// 取景 ＋ 解二维码的界面 ✓。**自带一个 × ** ✓（对齐 Android 那份 ✓）。
final class ScanViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {

    private let session = AVCaptureSession()
    private var preview: AVCaptureVideoPreviewLayer?
    private var done = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        addCloseButton()
        startSession()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        session.stopRunning()
    }

    /// ⚠️ **只解 QR** ✓（对齐 Android ✓），并且**锁竖屏** ✓（见 `ScanHost` 的 KDoc ✓）。
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .portrait }

    private func addCloseButton() {
        let b = UIButton(type: .system)
        b.setTitle("✕", for: .normal)
        b.titleLabel?.font = .systemFont(ofSize: 28, weight: .semibold)
        b.tintColor = .white
        b.backgroundColor = UIColor.black.withAlphaComponent(0.4)
        b.layer.cornerRadius = 20
        b.translatesAutoresizingMaskIntoConstraints = false
        b.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        view.addSubview(b)
        NSLayoutConstraint.activate([
            b.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 12),
            b.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -16),
            b.widthAnchor.constraint(equalToConstant: 40),
            b.heightAnchor.constraint(equalToConstant: 40),
        ])
    }

    @objc private func closeTapped() {
        // ⚠️ 取消也要**说一声** ✗✓（否则页面一直轮询到超时 ✓）
        finish(code: nil)
        dismiss(animated: true)
    }

    private func startSession() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            // ⚠️ 模拟器/没相机 ⇒ **把话说清楚** ✓ 并且**照样 deliver(nil)** ✓（见 KDoc ✓）
            showNoCamera()
            return
        }
        session.addInput(input)

        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else { showNoCamera(); return }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]      // ⚠️ 只要 QR ✓

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.layer.bounds
        view.layer.insertSublayer(layer, at: 0)
        preview = layer

        // ⚠️ `startRunning()` 会**阻塞** ✗ ⇒ 必须挪到后台队列 ✓（否则界面冻住 ✓）
        DispatchQueue.global(qos: .userInitiated).async { [session] in
            session.startRunning()
        }
    }

    private func showNoCamera() {
        let label = UILabel()
        label.text = "这台设备没有可用的相机\n（模拟器就是这样；真机上正常）"
        label.numberOfLines = 0
        label.textAlignment = .center
        label.textColor = .white
        label.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(label)
        NSLayoutConstraint.activate([
            label.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            label.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            label.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 32),
        ])
        // ⚠️ **照样 deliver(nil)** ✗✓ —— 让页面**立刻**知道"这次没扫到" ✓，
        //   而不是一直转到超时（那看起来就像卡死 ✓）。
        finish(code: nil)
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput,
                        didOutput metadataObjects: [AVMetadataObject],
                        from connection: AVCaptureConnection) {
        guard !done,
              let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              let text = obj.stringValue, !text.isEmpty else { return }
        finish(code: text)
        dismiss(animated: true)
    }

    /// ⚠️ **只交一次** ✗✓（`done` 守着 ✓）—— 解出多帧同一个码时不能重复 `deliver` ✓。
    private func finish(code: String?) {
        guard !done else { return }
        done = true
        ScanBridge.shared.deliver(scanned: code)
    }
}
