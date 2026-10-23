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
- 失败 → `status="下载失败，打开下载页"` + 回退 `openUrl`；
- 成功 → `status="安装器已打开，按系统提示完成安装"`。

## 2. 为什么不是静默安装

Android 不允许普通应用静默安装 APK。`REQUEST_INSTALL_PACKAGES` 只是**允许发起安装**，
用户仍要在系统安装器里点「安装/更新」。这是**故意的安全边界**，不是没做完。

首次安装时系统还会要求「允许来自此来源的未知应用」——这是 Android 8+ 的标准流程。
用户点「设置」打开开关再回来即可；App 不绕过它。

## 3. 安全边界

| 点 | 做法 |
|---|---|
| APK 来源 | 只从 `latest.json` 的 `android.url` 或用户选中的源下载；不读任意 URL |
| 文件暴露 | `FileProvider` 只暴露 `cache/updates/` 一条路径，`exported=false` |
| URI 权限 | `FLAG_GRANT_READ_URI_PERMISSION`，只给安装器读这一份 |
| 完整性 | `latest.json` 带 `sha256` 时，下载完先校验；不匹配**直接丢弃、绝不拉起安装器** |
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

**没验到的**：
- 打开开关后完整装完（模拟器上开关点击坐标没命中，未能走完最后一步）；
- 真实 Gitee/GitHub APK 的下载（只用本地 6.4MB 文件验了传输/落地/拉起/校验）；
- APK **签名**校验（现在校验的是传输完整性，不是发布者身份）。

## 6. SHA-256（2026-10-23 加）

- `latest.json` 的 `android.sha256` 可选；大小写/冒号/空格都容忍，取 64 位十六进制；
- Android 下载时边写边算 SHA-256，**校验通过才 rename + 拉起安装器**；
  不匹配 → `ApkInstallResult.CHECKSUM_MISMATCH` → 删除临时文件、**不回退浏览器**；
- `publish-public.sh` 现在会为 Android APK 自动写 `sha256`；
- 现有的 v0.2.6 `latest.json` 也补了真实哈希
  `fbc8fa07…53bd`（用 release APK 实测算出）。

**注意**：这是**传输完整性**，不是签名验证。真要防"发布者被换包"，下一步是
`apksigner verify` / 内置公钥校验；SHA-256 只能防下载链路被换。

## 7. 下一步

1. APK 签名校验（不只是哈希）；
2. 首次「未知应用」权限做成应用内引导页（现在是系统弹窗 + 设置跳转）；
3. 真机走一遍完整升级（0.2.7 → 0.2.8）。
