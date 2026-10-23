# 依赖安全审计（2026-10-23）

> 触发：用户要求「技术栈的东西看看是否有新版本，特别是有安全漏洞补丁的要必须升级」。
> 方法：`gradlew dependencies` 拿**解析后**的版本 → OSV API 逐条查 → Maven Central / 腾讯镜像查最新版
> → 升级 → 构建 + 单测 + 真机链路验证。
>
> 结论先行：**Netty 4.1.111 和 Ktor 2.3.12 必须升，已经升了；其余没有已知 CVE，按兼容性留在原地并写明理由。**

---

## 1. 必须升级（有已知 CVE）

| 组件 | 原版本 | 现版本 | 依据 |
|---|---|---|---|
| `io.netty:netty-*`（Ktor 2.3.12 传递） | **4.1.111.Final** | **4.1.139.Final** | OSV 对 4.1.111 报 **16 条**：codec-http2 8 条、handler 6 条、common 2 条。含 [CVE-2025-55163](https://osv.dev/vulnerability/GHSA-prj3-ccx8-p6x4)（MadeYouReset HTTP/2 DDoS）、[CVE-2025-24970](https://osv.dev/vulnerability/GHSA-4g8c-wm8x-jfhw)（SslHandler 原生崩溃）、[CVE-2026-50560](https://osv.dev/vulnerability/GHSA-563q-j3cm-6jxm)（HTTP/2 Reset Attack）等。4.1.139 在 OSV 上 **0 条**。 |
| `io.ktor:*` 2.x（daemon/client） | **2.3.12** | **2.3.13** | [CVE-2024-49580](https://nvd.nist.gov/vuln/detail/CVE-2024-49580)：HttpCache 插件缓存不当 ⇒ 响应信息泄露；影响 `< 2.3.13`。2.3.13 是 2.x 最后一版。 |

**做法**：在 `daemon/build.gradle.kts` 和 `client/build.gradle.kts` 里加
`implementation(platform("io.netty:netty-bom:4.1.139.Final"))`，而不是只改 Ktor ——
Ktor 2.3.13 自己带的 Netty 仍是 4.1.111，传递依赖会把版本拉回去。

## 2. 顺带升级（无 CVE，但版本太旧 / 同族对齐）

| 组件 | 原 | 现 | 理由 |
|---|---|---|---|
| `net.java.dev.jna:jna` | 5.14.0 | **5.19.1** | 原生调用桥；无已知 CVE，但 5.14 已落后 5 个小版本。 |
| `net.java.dev.jna:jna-platform` | 5.14.0（pty4j 传递） | **5.19.1** | 和 `jna` 对齐，避免一个 5.14 一个 5.19。 |
| `org.jetbrains.pty4j:pty4j` | 0.13.12 | **0.13.13** | 0.13 线最后一版；0.14 未在本轮验证，不冒险跨小版本。 |
| `org.slf4j:slf4j-nop` | 2.0.13 | **2.0.20** | 跟 `slf4j-api` 对齐（Ktor/Netty 解析到 2.0.20）。 |
| `io.ktor:ktor-client-*`（App） | 3.0.3 | **3.2.3** | 3.2.3 是**仍兼容 Kotlin 2.1.21** 的最新线（3.3+ 的 stdlib 已是 2.2.21，3.6.0 是 2.3.21）。Ktor 3.0.3 本身 OSV 0 条，但 3.2.3 是同一大版本的更新补丁线。 |

## 3. 查过但**没有升级**的（都写清为什么）

| 组件 | 现版本 | 最新 | 不升的理由 |
|---|---|---|---|
| Kotlin（daemon/client/term） | 2.0.21 | 2.2/2.3 线 | 无 CVE；升它要连带升 Ktor/serialization/AGP，且本仓锁在 Kuikly 的编译器上。 |
| Kotlin（app） | 2.1.21 | 2.2/2.3 线 | Kuikly `2.28.0-2.1.21` 就是按 Kotlin 2.1.21 编的；换编译器要换 Kuikly。 |
| Kuikly | 2.28.0-2.1.21 | **2.29.2-2.1.21** | 腾讯镜像已有新版，但无 CVE；升级属于 UI 框架变更，要单独一轮做截图回归（记在待办）。 |
| `kotlinx-coroutines` | 1.7.1（daemon/client）/ 1.10.1（app） | 1.11.0 | OSV 0 条；1.11 要求更新的 Kotlin。 |
| `kotlinx-serialization-json` | 1.7.3（daemon/client） | 1.12.0 | 1.8+ 要求 Kotlin 2.1；daemon 还在 2.0.21。OSV 0 条。 |
| Gradle | 8.10.2 | 8.14.x / 9.x | 已知 Gradle CVE-2025-27148 **只影响 8.12**（本仓不是 8.12）；无其他已知 CVE。升 wrapper 要连带验证 AGP 8.4 的兼容性。 |
| AGP | 8.4.0 | 8.13 / 9.x | 无 CVE；升它才能用 compileSdk 35/36。 |
| `compileSdk` / `targetSdk` | 34 | 35/36 | 无 CVE；target 35 是 Google Play 的要求，本 App 的 Android 侧是侧载 APK，不经过 Play。升它要先升 AGP（记在待办）。 |
| `androidx.appcompat` | 1.7.0 | 1.8.0 | 无 CVE；1.8 需要 compileSdk 35。 |
| `com.google.zxing:core` | 3.5.4 | 3.5.4 | 已是最新；OSV 0 条。 |
| `com.journeyapps:zxing-android-embedded` | 4.3.0 | 4.3.0 | 已是最新；OSV 0 条。 |
| JDK | 17.0.21 | 17.0.21（本机） | 已是当前 17 LTS 补丁。 |

## 4. 验证到哪一步

| 判据 | 结果 |
|---|---|
| `:client:test` | ✅ 通过 |
| `:daemon:compileKotlin` + `:daemon:compileTestKotlin` | ✅ 通过 |
| 解析后的 Netty 版本 | ✅ 13 个 jar 全部 `4.1.139.Final`（`ls daemon/build/install/daemon/lib \| grep netty`） |
| 解析后的 Ktor 2.x | ✅ 全部 `2.3.13` |
| 真机链路（模拟器 → 升级后的 daemon） | ✅ 深链连接 → 电脑同意 → `/term attach` → 输入 `echo ok` 回显 `ok`；`/screen` 画面流正常 |
| TLS（Netty SslHandler） | ✅ `--wss-port 18443` 起服务；`openssl s_client` 握手成功（TLSv1.3 / TLS_AES_128_GCM_SHA256），证书 SHA-256 指纹与 daemon 打印的 `fp=` 逐位一致 |
| App 侧（Ktor 3.2.3） | ✅ `:androidApp:assembleDebug` + `:shared:testDebugUnitTest` 通过；真机连上升级后的 daemon，终端输入正常 |
| `:daemon:test` 全量 | ✅ **767 条全过**（7m33s）。中间有一次单独跑 `DaemonE2ETest` 命中 `known-test-reds.md` 那条「60 秒没监听」偶发；随后全量重跑全绿，且手工起同一个 jar 8 秒内监听、真机也连上 ⇒ 不是升级引入的。 |
| iOS | ✅ `:shared:compileKotlinIosSimulatorArm64` 通过（Ktor 3.2.3 + Kotlin 2.1.21）；未做 `linkDebugFrameworkIosSimulatorArm64` / 模拟器安装（留给下一轮） |

## 5. 守卫

新增 `scripts/check-deps-security.sh`，并接进 `check-all.sh`：

- 读的是 `./gradlew :daemon:dependencies --configuration runtimeClasspath` 的**解析结果**（不是 build 文件里的字面量）；
- Netty 4.1.x 必须 ≥ 4.1.139；Ktor 2.x 必须 ≥ 2.3.13；
- App 侧静态检查 `ktor-client-*` 不许回到 3.0/3.1；
- **验过会失败**：把 daemon 的 Ktor 临时改回 2.3.12 → 退出码 1 并点名；恢复后 0。

## 6. 复现命令

```bash
# 解析后的版本
./gradlew :daemon:dependencies --configuration runtimeClasspath | grep -E 'netty|ktor'

# OSV 单条查询（示例）
curl -s https://api.osv.dev/v1/query \
  -d '{"package":{"name":"io.netty:netty-codec-http2","ecosystem":"Maven"},"version":"4.1.111.Final"}'

# 升级后自检
bash scripts/check-deps-security.sh
```

## 7. 遗留（下一轮）

1. **Kuikly 2.29.2-2.1.21**：需要单独一轮做首启/终端/转录/屏幕四屏截图回归，再决定是否升。
2. **AGP + compileSdk 35/36**：为了 Android 15/16 的行为与 Play 要求，单独一轮升级并跑全量。
3. **iOS Ktor 3.2.3 链接验证**：`:shared:compileKotlinIosSimulatorArm64` 已过 ✓；还差 `linkDebugFrameworkIosSimulatorArm64` + 模拟器安装。
4. **DaemonE2ETest 那条偶发**：已有记录，继续观察；如果再稳定复现，就按 `known-test-reds.md` 的办法查「相互干扰」。

## 9. Kuikly 2.28.0 → 2.29.2-2.1.21（2026-10-23）

- 同步升 `app/shared/build.gradle.kts` 的 gradle plugin / `kuiklyVersion`，
  以及 `app/androidApp/build.gradle.kts` 的 `core-render-android`。
- 仍是 `-2.1.21` 后缀（绑定 Kotlin 2.1.21），没有被迫升 Kotlin。
- 验证：
  - `:androidApp:assembleDebug`、`:shared:testDebugUnitTest`、
    `:shared:compileKotlinIosSimulatorArm64` 全过；
  - 模拟器截图回归：首启三步骤、设置页、连接后终端、屏幕视图（自动上下布局 + 屏幕键条）
    都正常；屏幕帧能收到（不是黑屏）。
- 未做：iOS 模拟器运行（本机 CoreSimulator 1171.7.0 低于 Xcode 要求的 1174.9.2，
  跑不起模拟器；属于机器环境，不是代码）。

## 10. AGP 8.4.0 → 8.8.2；compileSdk/targetSdk 34 → 35（2026-10-23）

- `app/build.gradle.kts`：AGP 8.4.0 → **8.8.2**（Gradle 仍是 8.10.2；8.8 的最低要求就是 8.10.2）。
- `androidApp` / `shared`：`compileSdk = 35`、`targetSdk = 35`（`shared` 只有 compileSdk）。
- 本机新装 `platforms;android-35` + `build-tools;35.0.0`。
- 没有直接上 36：API 36 需要 AGP 8.9+/Gradle 8.11+，是另一组升级；先吃 35 这口。

验证（模拟器截图）：
- 首启三步骤 / 设置页（版本 0.2.7）正常；
- 连真 daemon 后终端可用；
- 控制面板 → 屏幕：自动上下布局、真收到 macOS 桌面帧，键条归屏幕；
- `:androidApp:assembleDebug`、`:shared:testDebugUnitTest`、
  `:shared:compileKotlinIosSimulatorArm64` 全过；`check-all` 33 项全过。

已知非阻塞：AGP 8.8 对 SDK XML v4 打一条 warning（cmdline-tools 比 AGP 新），
构建和运行都正常；等 AGP/工具链再对齐即可。

## 11. Gradle 8.11.1 / AGP 8.10.1 / compileSdk+targetSdk 36（2026-10-23）

- Gradle 8.10.2 → **8.11.1**（AGP 8.10 的最低要求）；**根 wrapper 和 `app/` wrapper 都改** ——
  `check-all.sh` 是用根 `./gradlew -p app` 跑 app 的，只改 app 那份会被它当场挡下（实测）。
- AGP 8.8.2 → **8.10.1**；
- `compileSdk` / `targetSdk` 35 → **36**（本机新装 `platforms;android-36` + `build-tools;36.0.0`）。

验证（API 36 模拟器 `aircontrol36`，不是只在旧镜像上跑）：
- 首启三步骤 / 设置页（版本 0.2.7）正常，target 36 强制 edge-to-edge 没有破版；
- 连真 daemon 后终端可用；底部键盘行完整，不被手势条压住；
- 控制面板 → 屏幕：上下布局、真收到 macOS 桌面帧；屏幕焦点下终端保留约 15%（设计如此，
  见 `BodySections` 的注释），不是被裁掉；
- `:androidApp:assembleDebug`、`:shared:testDebugUnitTest`、
  `:shared:compileKotlinIosSimulatorArm64` 全过；`check-all` 33 项全过。

说明：API 36 模拟器是 Google APIs arm64 镜像；AVD 的 `devices.xml` 有报错但可正常启动。
