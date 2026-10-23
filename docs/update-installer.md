# 应用内更新：下载 APK 并拉起系统安装器（Android）

> 2026-10-23 落地。目标：点「下载新版本」不再把用户丢给浏览器，而是
> **下载完直接进入系统安装器**，少一步、也不容易下错包。

## 1. 流程

```
检查更新（latest.json）
  → 有新版 + android.url 是 .apk
  → 下载到 cache/updates/aircontrol-update.apk
  → FileProvider 生成 content:// URI
  → ACTION_VIEW + application/vnd.android.package-archive
  → 系统安装器（用户确认；App 不能静默装）
```

- 按钮有三态：`下载新版本` → `正在测速…` → `正在下载…`；
- 下载中 `downloadingUpdate=true`，防连点；
- **下载源探测全失败 / 下载失败**：**不再自动把用户丢去浏览器**；
  留在「更多」页显示「下载源都连不上；点「重试」…」或「下载失败；点「重试」…」，
  下面给一个「重试」按钮，以及 Gitee/GitHub 手动链接；
- 成功 → `status="安装器已打开，按系统提示完成安装"`。

## 2. 为什么不是静默安装

Android 不允许普通应用静默安装 APK。`REQUEST_INSTALL_PACKAGES` 只是**允许发起安装**，
用户仍要在系统安装器里点「安装/更新」。这是**故意的安全边界**，不是没做完。

首次更新时，App 会**先检查** `canRequestPackageInstalls()`：
没开就**主动打开**本 App 的「安装未知应用」系统设置页，并在「更多」页
显示「首次更新要先允许 AirControl 安装未知应用；已打开系统设置，开启后回来再点下载」。
用户打开开关、返回、再点下载即可；App 不绕过系统确认。

## 3. 安全边界

| 点 | 做法 |
|---|---|
| APK 来源 | 只从 `latest.json` 的 `android.url` 或用户选中的源下载；不读任意 URL |
| 文件暴露 | `FileProvider` 只暴露 `cache/updates/` 一条路径，`exported=false` |
| URI 权限 | `FLAG_GRANT_READ_URI_PERMISSION`，只给安装器读这一份 |
| 完整性 | `latest.json` 带 `sha256` 时，下载完先校验；不匹配**直接丢弃、绝不拉起安装器** |
| 发布者 | 下载后取 APK 签名证书，与**当前已安装 App** 的证书比对；不一致**直接丢弃** |
| 静默安装 | 不做；必须经过系统安装器确认 |

## 4. 测试钩子（只在 debug 构建生效）

为了不真发一个 0.2.8 就能验完整链路：

```bash
adb shell am start -n dev.aircontrol.app/.android.KuiklyRenderActivity \
  --es aircontrol.updateLatest http://10.0.2.2:18097/latest.json
```

- `KuiklyRenderActivity` 只在 `BuildConfig.DEBUG` 时把 extra 写进
  `dev.aircontrol.app.update.testLatestJsonUrl`；
- `checkForUpdate` 把它插到源列表最前面；
- 本地 `latest.json` 写 `client=0.2.8`、`android.url=http://…/app.apk`，
  即可在 0.2.7 上看到「有新版本 0.2.8（当前 0.2.7）· 来自测试源」；
- release 构建忽略这个 extra，不会被人用 intent 改掉更新源。

## 5. 已验证到哪一步

2026-10-23 模拟器（API34）：

1. 本地 `latest.json` 0.2.8 + 本地 0.2.7 APK；
2. App 0.2.7 debug 检查更新 → 「有新版本 0.2.8（当前 0.2.7）· 来自测试源」；
3. 点下载 → 下载完成 → SHA-256 校验 → **系统安装器 `PackageInstallerActivity` 真的起来了**；
4. 把本地 `latest.json` 的 `sha256` 改成 64 个 0 → 再点下载：
   页面显示 **「更新包校验失败，已丢弃；请确认下载源可信后重试」**，
   **安装器没有起来**（焦点仍在 App）；
5. 首次被「不允许安装未知应用」挡住 → 系统设置页出现 AirControl 的
   「Allow from this source」开关（标准 Android 流程）。

**下载失败恢复（2026-10-23 加）**：
  先检查更新（本地源正常）→ 关掉本地 HTTP 服务器 → 点下载：
  页面显示「下载源都连不上；点「重试」，或从下面的 Gitee/GitHub 链接手动下载」
  ＋「重试」按钮，**没有跳浏览器**；重新起服务器 → 点「重试」→ 系统安装器起来。

**签名校验（2026-10-23 加）**：
- 下载后取 APK 的签名证书 SHA-256，与当前 App 的证书比对；
- 用另一把 debug key（`CN=Other`）重签同一个 APK、把哈希也改成新包的：
  页面显示 **「更新包签名与当前 App 不一致，已丢弃」**，焦点仍在 App，安装器未起；
- **真正的 0.2.7 → 0.2.8 升级已验**（2026-10-23）：
  临时把 `CLIENT_VERSION` 改成 0.2.8 构了一个测试 APK（构完**源码已还原 0.2.7**，不作发布），
  本地 latest.json 指向它；0.2.7 安装包检查更新 → 下载 → SHA/签名校验 → 安装器
  「Do you want to update this app?」→ UPDATE → **InstallSuccess / App installed**，
  `dumpsys package` 变成 **versionName=0.2.8**。
  同一版本重装（0.2.7→0.2.7）也验过。

**没验到的**：
- 真实 Gitee/GitHub APK 的下载（只用本地 6.4MB 文件验了传输/落地/哈希/签名/安装）；
- 真实发布渠道的 0.2.7 → 0.2.8（测试用的是本地构的 0.2.8，签名是 debug key）；
- APK **签名链/证书有效期**的更深校验；当前只比"同一把证书"。

## 6. SHA-256（2026-10-23 加）

- `latest.json` 的 `android.sha256` 可选；大小写/冒号/空格都容忍，取 64 位十六进制；
- Android 下载时边写边算 SHA-256，**校验通过才 rename + 拉起安装器**；
  不匹配 → `ApkInstallResult.CHECKSUM_MISMATCH` → 删除临时文件、**不回退浏览器**；
- `publish-public.sh` 现在会为 Android APK 自动写 `sha256`；
- 现有的 v0.2.6 `latest.json` 也补了真实哈希
  `fbc8fa07…53bd`（用 release APK 实测算出）。

**注意**：这是**传输完整性**，不是签名验证。真要防"发布者被换包"，下一步是
`apksigner verify` / 内置公钥校验；SHA-256 只能防下载链路被换。

## 7. 签名校验

- 取签名：
  - API 28+：`PackageManager.getPackageArchiveInfo(path, GET_SIGNING_CERTIFICATES)` →
    `signingInfo.apkContentsSigners`；
  - API 24–27：`GET_SIGNATURES` → `signatures`；
- 对第一个证书做 SHA-256，与已安装包同样计算出的值比对；
- 不一致 / 取不到 → `ApkInstallResult.SIGNATURE_MISMATCH`，删除 APK，**不拉起安装器**；
- 系统安装器本来也会拒绝不同签名的更新，但**自己先拒绝并说清原因**，
  比让用户看到系统那句笼统的“应用未安装”好。

## 8. 首次「未知应用」权限（2026-10-23 加）

- `canInstallApk()`：Android 8+ 读 `PackageManager.canRequestPackageInstalls()`，低版本视为允许；
- 未允许时点「下载新版本」：**不下载**，直接 `openUnknownSourcesSettings()` 打开
  本 App 的 `ACTION_MANAGE_UNKNOWN_APP_SOURCES` 页面；
- 「更多」页显示引导文案；页面同时开始**最多 2 分钟**的 500ms 轮询；
- Activity `onResume` 发现权限已开 ⇒ `UpdateRetry.ready` ⇒ 页面下一次 tick **自动继续下载**，
  用户不用回来再点一次；
- 实测（API34）：把 appop 设为 `ignore` → 点下载 → 系统设置页打开；
  `appops set … allow` 后按返回 → **没有再次点击**，系统安装器自动起来。

## 9. 下一步

1. 真机走一遍真正的 0.2.7 → 0.2.8 版本跃迁；
2. 发布包用 release key 签（见 `docs/android-signing.md`），并在 CI 里核对证书指纹；
3. 轮询可以改成 `ActivityResult` / lifecycle 事件（现在是 500ms 轮询，最多 2 分钟）。

## 10. 已发布：Android 客户端 0.2.7（Server 保持 0.2.6）

2026-10-23 发出 **客户端单独更新**，不要求用户更新 Server：

| 项 | 值 |
|---|---|
| Release | `v0.2.7-android`（pre-release） |
| GitHub | https://github.com/chatterzhao/aircontrol/releases/tag/v0.2.7-android |
| Gitee | https://gitee.com/zhaoquan/aircontrol/releases/tag/v0.2.7-android |
| APK | `AirControl-Client-Android-v0.2.7.apk`（7,225,936 字节） |
| SHA-256 | `f96dd16812485e8b0305578f8bcc530a65b568dd4c10b589ae2099bdfb706462` |
| 签名 | 仍是既有 Android Debug 证书 `558bee15…3312`（签名闸通过） |
| latest.json | `client=0.2.7`、`daemon=0.2.6`，Android 指向该 Release；Linux Server 仍指 0.2.6 |

**已验证**：

- GitHub / Gitee 两个 APK 直链均 HTTP 200，下载后 SHA-256 与 latest.json 一致；
- `scripts/check-apk-signer.sh` 对发布包/下载包都返回 0（同一枚证书）；
- Gitee 的 `raw/main/latest.json` 已是 0.2.7；GitHub 按 commit `7b10416` 取到的也是 0.2.7
  （分支 raw 有 CDN 缓存，已知）。

**为什么 Server 还是 0.2.6**：0.2.7 的 Server 安装包没有重新出；
客户端 0.2.7 与 0.2.6 Server 协议兼容。等 Server 0.2.7 的 macOS/Linux 包齐了，
再发完整 0.2.7（并把 `daemon` 改成 0.2.7）。

### 10.1 0.2.6 从公开源看到了 0.2.7（但第一跳仍是浏览器）

2026-10-23，模拟器装公开 **0.2.6**，不传任何测试 extra，点「检查更新」：

- 结果：「有新版本 0.2.7（当前 0.2.6）· 来自 …」；
- 点「下载新版本」→ 当前焦点变成 **WebView Browser**，打开的是
  `https://gitee.com/…/v0.2.7-android/AirControl-Client-Android-v0.2.7.apk`。

**这是预期的**：0.2.6 的代码里还没有「应用内下载 + 系统安装器」，
它只会把直链丢给浏览器。⇒ 0.2.6 → 0.2.7 这一跳要用户手动装一次；
**从 0.2.7 起**，后续更新才走应用内安装器（0.2.7 的代码已验证）。

这不算“更新链断了”，但要在发布说明里说清：
**第一次升级 0.2.7 需要手动安装，之后才是应用内更新。**

### 10.2 装公开 0.2.7 再检查：不会把自己当新版本

2026-10-23，模拟器安装**公开 release 里的 0.2.7 APK**，不传测试 extra，
点「检查更新」：

> **已是最新（0.2.7）· 来自 gitee**

⇒ `latest.json` 的 client=0.2.7 与本地版本比较正确，不会出现“0.2.7 提示更新到 0.2.7”
的死循环；也确认 Gitee 源可读、`notes` 不影响版本判断。
