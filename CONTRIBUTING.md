# 参与 AirControl

> 面向第一次接触本仓库的人。目标：**从零到「手机上跑起来」**，并知道去哪儿找细节。
> 具体命令不在这里重复——本文只给**路线、约定和入口**。
> 部署细节看 [docs/deployment.md](docs/deployment.md)，真机连接看 [docs/device-debugging.md](docs/device-debugging.md)。

---

## 0. 先读这三条红线（不读容易跑偏）

AirControl 是**管道**，不是 Agent：**手机是屏幕，PC/云是主机，AI 是手。**
三条红线（全文见 [docs/overview.md](docs/overview.md) §3）：

1. **管道与水源** —— 绝不自己造 Agent。底层 CLI 是水源；水源出问题靠**切换智能体**解决。
2. **Vibe 化操作** —— 去 SSH 化：给的是 Action Sheet 和模糊搜索，不是命令行记忆。
3. **知情即控制** —— 只统计**链路**流量并透明展示，不做自作聪明的后台限流。

判断一个新功能该不该做，只有一句话（[docs/scope-and-differentiation.md](docs/scope-and-differentiation.md) §4）：

> **这件事的决定权在 CLI（水源）还是在管道？**

落到代码上就一条：**管道只搬运，不理解内容。**
终端搬字节、屏幕搬像素，**都不做逐 CLI / 逐应用适配**。
一旦你想「识别一下屏幕上是什么窗口」或「解析一下这个 TUI 的输出」——就出界了。

---

## 1. 五分钟跑起来

### 1.1 装环境

| 依赖 | 版本 | 用途 |
|---|---|---|
| **JDK** | 17 | daemon / client / term |
| **tmux** | 任意 | daemon 的会话管理（重连重绘靠它） |
| **Node.js** | ≥18 | PTY 验证工具 |
| **Android SDK** | platform-tools + build-tools 34 | Client客户端 APK |

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
```

> 安装方式与注意事项见 [docs/deployment.md](docs/deployment.md) §1。

### 1.2 编译

```bash
# 后端三模块（在仓库根）
./gradlew build                 # 编译
./gradlew test                  # 全部测试

# Android Client客户端（app/ 是**独立的 Gradle 构建**，Kotlin 版本也不同）
cd app && ./gradlew :androidApp:assembleDebug
```

产物：
- daemon → `daemon/build/install/daemon/bin/daemon`
- APK → `app/androidApp/build/outputs/apk/debug/androidApp-debug.apk`

> ⚠️ `app/` 与根构建隔离：**不要在 `app/` 外面跑 `:androidApp:*`**，会找不到模块。

### 1.3 起Server服务端

```bash
./gradlew :daemon:installDist
./daemon/build/install/daemon/bin/daemon --ws-port 8080 --pin <PIN> --session aircontrol
```

启动后会打印一个二维码和一条连接串：

```
aircontrol://connect?host=<IP>&port=8080#pin=<PIN>
```

**这条串就是全部配置**——Client客户端不用手输地址、端口、PIN。

### 1.4 连Client客户端（三选一）

| 方式 | 适合 | 怎么做 |
|---|---|---|
| **模拟器** | 最快，不用手机 | [deployment.md](docs/deployment.md) §5。App 里主机填 `10.0.2.2` |
| **真机 + Tailscale** ⭐ | 日常 | [device-debugging.md](docs/device-debugging.md)。地址填 Tailscale IP，**走流量也行** |
| **真机 + 局域网** | 临时 | 同上，地址填 `ipconfig getifaddr en0` |

**装 APK 不需要数据线**：仓库根起个 `python3 -m http.server`，手机浏览器下载安装即可
（详见 [device-debugging.md](docs/device-debugging.md) §2）。

### 1.5 配置Client客户端

打开 App，**粘贴连接串**（比手输三个字段快），或手填主机 / 端口 / PIN。
点 **连接**；顶栏出现「已连接 · pty」就是成了。

主区域可以在 **终端 ⇄ 屏幕** 之间切换——它们是同一根管道的两种保真度，不是两个功能。

### 1.6 在别人的机器上测试：产物只放沙箱目录

在任何目标机器（另一台 Windows / Linux、云主机）上做验证时，
**所有产物只放一个目录**：Windows 用 `D:\aircontroltest\`，
Linux / macOS 用 `~/aircontroltest/`，里面固定 `pkg/ install/ logs/ scripts/` 四层。

这样清理是一条命令、且绝不会碰到别的东西：

```powershell
rmdir /S /Q D:\aircontroltest
```

**为什么定这条**：做 Windows 端到端验证时产物散在了三个地方
（`D:\code\actest`、`D:\code\packtest`、`D:\code\aircontrol`），
清理时漏了一个，删除还被残留进程锁着 jar 挡了一次；而那几个名字和用户
本来就有的项目挨在一起，手一抖就误删。详见
[device-debugging.md](docs/device-debugging.md) §7。

**别把测试产物放进产品目录**（解压出来的 `aircontrol\daemon\`）——
那是要交付的东西，混进去就分不清哪些是产品、哪些是临时塞的。

---

## 2. 仓库结构

| 路径 | 是什么 |
|---|---|
| `daemon/` | **Server服务端**（Kotlin/JVM）。内嵌 WebSocket、管 tmux、接 AI CLI、采集屏幕 |
| `daemon/native/macos/` | 屏幕采集的 macOS 原生 shim（ScreenCaptureKit 是 ObjC，JNA 调不了） |
| `client/` | **JVM Client客户端库 + 冒烟工具**。也是线协议的参考实现 |
| `term/` | 终端模拟器核心（vendored Termux，Apache-2.0）+ JVM 垫片 |
| `app/` | **Android Client客户端**（Kuikly + KMP），独立 Gradle 构建 |
| `vendor/` | 第三方源码（许可证逐条核对过，见各目录 README） |
| `docs/` | 文档体系，入口是 [docs/README.md](docs/README.md) |
| `references/` | 外部参考项目源码，**gitignore，不入库** |

### 三条数据通道

| 通道 | 内容 | 谁在渲染 |
|---|---|---|
| `/ws` | JSON 控制面（审批、会话清单、能力协商） | — |
| `/term` | **VT 字节流** | Client客户端终端模拟器 |
| `/screen` | **编码后的像素**（分块增量） | Client客户端解码贴图 |

设计分别见 [terminal-pipe-design.md](docs/terminal-pipe-design.md) 与
[remote-desktop-design.md](docs/remote-desktop-design.md)。

---

## 2.5 发布（该执行哪个文件）

路径都相对项目根目录。

| 你要做的事 | 执行什么 |
|---|---|
| **正式发版** | `scripts/release.sh <版本号> --app <APK路径>`（**当前官方路** —— 本机打包）。⚠️ 这一格原来写的是"打 tag 让 CI 接手"，而 **CI 现在用不了**：私有仓要付费，开源与否还没定（用户 2026-09-28 定：「先本地打包」）⇒ `.github/workflows/release.yml` 留着不删，等开源/付费了 tag 触发直接能用。|
| 本地发一版 | 同上（`release.sh` 本来就在本机跑）|
| 只发已有产物 | `scripts/publish-public.sh <版本号> --dir <产物目录>`（不构建） |

发布前要先改版本号（**三处**：`app`/`client` 的 `CLIENT_VERSION` + `daemon` 的 `DAEMON_VERSION`）
并重新构建；**还要写 CHANGELOG**（App 的「检查更新」靠它显示改了什么）。
⚠️ **打包只从 `main` 打**，四条线的规矩见 [§3.1](#31-分支提交合并push打包这套是硬规矩-)。
细节见 [docs/distribution.md](docs/distribution.md)。

## 3. 贡献约定

### 3.1 分支、提交、合并、push、打包（**这套是硬规矩** ✓）

#### 分支模型：gitflow（2026-09-28 起）

用户那天的话：「流程需要按 gitflow 分支管理，似乎才不会乱。因为开发是持续的，
打包是一个里程碑」。在这之前是「一条集成分支 + 每平台一条长期线」，而它已经乱了：
仓库里躺着 5 条用完没删的死分支，另有一条废弃的 `dev`，而「哪条是集成分支」
注释里说的和实际对不上。

现在是 gitflow，加上本项目自己的两条平台线：

```
main                <- 只放已发布的里程碑。只有 release/* 和 hotfix/* 合进来。
  ^
develop             <- 日常集成分支。各条线（feat/* fix/* line/* hotfix/*）往这里合。
  ^
line/macos-linux    <- 这台 Mac 的【打包/验证线】：必须含 develop 的一切
line/windows        <- 那台 Windows 的【打包/验证线】（同上）
  ^                    ⚠️ **只收合入，不接受直接提交** ✗（2026-10-03 用户定的）
feat/<主题>          <- 从这里开始干活：**从 develop 拉**，用完即删（gitflow 的 feature/*）
fix/<主题>  diag/<主题>
```

| 分支 | 谁在上面干活 | 生命周期 | 谁能合进来 |
|---|---|---|---|
| `main` | 没人开发 | 永久 | 只有 `release/*`、`hotfix/*` |
| `develop` | 没人直接开发（只接受合入） | 永久 | 各条线：`line/*`、`feat/*`、`fix/*`、`hotfix/*` |
| `line/macos-linux` | **没人直接开发（只收合入）** ✗ | 长期 | 它的 `feat/*`、`fix/*`（＋ `develop` 的快进） |
| `line/windows` | **没人直接开发（只收合入）** ✗ | 长期 | 同上 |
| `release/<x.y>` | 冻结期只修 bug | 发完就删 | 只有修复 |
| `feat/*`、`fix/*`、`diag/*` | 一个人一件事 | **用完即删** | —— |
| `hotfix/<主题>` | 线上急修 | 发完就删 | —— |

> ⚠️ **`line/*` 为什么不许直接提** ✗✓（2026-10-03 用户原话：「**line 不接受提交**」✓）：
> 它是**跑真机、打各平台包**的那条线 ✓ ⇒ 它上面每一笔都得能回答"**这是从哪条线、为什么进来的**" ✓。
> 直接在它上面改 ✗ ⇒ 那笔改动**没有对应的 feat/fix** ✓ ⇒ 出了事无从回溯 ✓。
> ⇒ 一条活的标准走法 ✓：`feat/xx` 或 `fix/xx`（从 `develop` 拉）
>   →（合进）→ `line/xx`（在各自那台机器上打包/跑 ✗）
>   →（通过后）→ `develop`（**谁合见下面 ④ 那条拍板** ✓）
>   → 别的线再从 `develop` 拉新的合进自己 ✓。
> ⚠️ **合并提交照样放行** ✓（钩子只拦"直接提交"✗）—— 否则这条线就永远收不到东西了 ✗。

**里程碑长什么样**：`develop` 攒够一批 -> 切 `release/0.2` -> 冻结期只进修复、
rc 从它打 -> 验完合回 `main` 和 `develop`，在 `main` 上打 tag -> 发完删掉
`release/0.2`。

**急修长什么样**：从出问题的那个 tag 切 `hotfix/<主题>` -> 修完**同时**合回
`main` 和 `develop` -> 在 `main` 打补丁 tag。少合一边，守卫会红。

#### 日常五步（每一步都有强制手段）

```
① 开发        **从 `develop` 拉一条短分支干活**（`line/*` 只收合入 ✗ —— 别在它上面直接提）
               git fetch origin --prune
               git switch -c feat/<主题> origin/develop      # 或 fix/<主题>
               做完合进自己那条平台线，在**那台机器上打包/跑**：
               git switch line/windows && git merge --no-ff feat/<主题>
               验完删掉短分支（`feat/*` 用完即删 ✓）

② 提交        小步、能独立解释。信息用 Conventional Commits + 中文正文，
               正文说清「为什么」（见 §3.2）。

③ push 之前   先从 develop 拉最新，把冲突在自己这边解完
                git fetch origin --prune
                git merge develop       # 在自己的线里解，别让别人替你解
                bash scripts/check-all.sh

④ 交接          ⭐ **平台线推自己的线，到此为止** —— **不要自己合 develop** ✗✓
                （2026-09-29 用户拍板：「你只是一个开发 Windows 分支的，
                 按行业规矩谁负责合并到 develop」✓）
                git push origin feat/<平台> && git push gitee-mac feat/<平台>
                git request-pull origin/develop origin feat/<平台>   # ← 交接单
           负责人合     **只有项目负责人**动 develop：
                git fetch origin --prune
                git checkout develop && git merge --ff-only feat/<平台>
                （--ff-only：合不进去 = 那条线落后了 ⇒ **退回去让它先 `git merge develop`** ✓，
                 别在 develop 上解冲突 ✗）
                git push origin develop && git push gitee-mac develop
                ⚠️ 不是合进 main。main 只在发版时动。

⑤ push        先 GitHub，后 Gitee（先推权威、后推镜像 ——
               万一第二步失败，权威那份已经在）
                git push origin develop && git push gitee-mac develop
```

#### 里程碑六步（发版那天）

```
① 冻结        git checkout -b release/0.2 develop
              从这一刻起，release/0.2 上只进修复，不进新功能。

② 版本号      scripts/bump-version.sh 0.2.0        # 一次改三处并校验

③ 打候选      cd app && ./gradlew :androidApp:assembleDebug
              scripts/release.sh 0.2.0-rc1 --app <APK路径>
              （带 - 后缀就是预发布：会标 prerelease，而且不写 latest.json）

④ 装机验      模拟器 + 那台 Windows（交出去的那台）各连一遍，走一遍主要功能。

⑤ 发正式      scripts/bump-version.sh 0.2.0
              构建、scripts/release.sh 0.2.0 --app <APK路径>
              这次会写 latest.json（手机上的「检查更新」读的就是它）。

⑥ 合回        release/0.2 -> main（打 tag v0.2.0）-> develop
              再让两条平台线各自合上 main（守卫会盯着）
              最后删掉 release/0.2
```

#### ⚠️ 「上游有的，下游一定要有」——这是守卫，不是口号

```bash
scripts/check-branch-flow.sh     # 已接进 check-all.sh
```

链条是 `main ⊆ develop ⊆ 每条平台线`，**判据**用
`git merge-base --is-ancestor <上游> <下游>`，不是比文件内容
（内容相同但历史分叉，照样算「没合」）。

**为什么值得一条守卫**：出急事时容易直接在 main 上改、推走 —— 而那几个提交
不在 develop 和平台线上，接着在平台线干活就会把它悄悄丢掉（等下次合回时才发现，
或者更糟：没发现）。发版和急修都要求「同时合回两边」，这条守卫就是那句话的机器版。

（这条守卫原来叫 `check-dev-contains-main.sh`，只查「平台线含 main」。
分支模型换成 gitflow 之后它查的是上面那条链，名字跟着改了。）

#### ⚠️ push 被挡下来时，**不要用 `--no-verify`** ✗

`.git/hooks/pre-push` 会在推之前跑 `scripts/check-all.sh`
（**注释原话：「CI 停摆期间这是唯一一道网」** ✓）。
**它红就是真有东西没弄好** ✓ —— 去修，别绕。

#### 打包：**只从 `main` 打** ✓✓

四个平台的包**必须来自同一份代码**（gitflow 下是 `release/<x.y>`，它从 `develop` 切出来）✗✓ ——
四个平台的包**必须来自同一份 main** ✗✓ ——
否则会出现「我本地那份和发布那份不一样」，而那是最难查的一类问题。

正式发版  scripts/release.sh <版本号> --app <APK路径>     ← 当前官方路（本机打包）
          （原来这里写"打 tag 让 CI 接手" —— CI 现在跑不了，那条留着等开源/付费）
本地发一版 scripts/release.sh <版本号> [--app <APK路径>]
只发产物   scripts/publish-public.sh <版本号> --dir <产物目录>
```

**各平台各打各的** ✓（`release.sh` 内部按 `OS` 分流 ✓）：

```
macOS   → 自己那份 shim 只有 mac 编得出来，所以 mac 的 zip 只能在 mac 上打
Windows → 在 Windows 上跑同一个 release.sh，它走 windows 分支，只打 windows-x64
          （**Windows 上不打 macOS/Linux 的包** —— 那两条路要 clang 编 shim / 拉 linux 二进制）
⇒ 因为「Windows 那台机器不是总在线」，所以**平台分头打，但都从同一份 main** ✓
```

**发版前必须先改版本号** —— 三处，**别漏**（0.1.81 就漏过两处 ✓）：

```
app/shared/src/commonMain/kotlin/dev/aircontrol/app/protocol/AirMessage.kt:  CLIENT_VERSION
client/src/main/kotlin/dev/aircontrol/client/protocol/AirMessage.kt:         CLIENT_VERSION
daemon/src/main/kotlin/dev/aircontrol/daemon/protocol/AirMessage.kt:         DAEMON_VERSION
```

**还有 `dist/public-repo/CHANGELOG.md`** ✓ —— `scripts/release-notes-brief.py`
会把它那一节压成一句话塞进 `latest.json` 的 `notes`，
**那是 App「检查更新」唯一能看到的内容** ✓ ⇒ **不写就等于用户看不到这版改了什么** ✗。

### 3.2 提交信息

Conventional Commits + 中文正文。**正文说清「为什么」，不只是「做了什么」**：

```
feat(daemon): 像素通道 Stage A —— 原生采集 + 分块增量 + JPEG（ADR-10）

- 采集层：Capturer 接口 + ScreenCaptureKitCapturer（JNA）+ AwtCapturer 兜底
  （说明为什么必须这么做、踩了什么坑）
```

### 3.3 文档体例

- **状态标记**：`[原稿]` = 讨论稿既有决策，不再动摇；`[补充]` = 整理/对标后补齐，**需评审转正**。
- **ADR 编号**连续递增（当前到 ADR-10），实质性决策单独立篇并在
  [architecture.md](docs/architecture.md) §4 登记。
- **每篇文档开头写上上游链接**，便于追溯。
- 新增文档要登记进 [docs/README.md](docs/README.md) 的文档地图。
- **不写「应该能跑」**：结论要么有实测依据，要么明确标 `[补充]`/待验证。

### 3.4 验证文化

> 项目口径（[phase0-acceptance.md](docs/phase0-acceptance.md)）：
> **结果来自实测，不是「应该能跑」。**

- 行为改动**必须有测试**；能无头跑的逻辑不要依赖屏幕/设备。
- 环境相关的用例（需要真实屏幕、模拟器）用 **skip 而不是 fail**，别在无头环境报假红，
  但也别用它掩盖「根本没跑」。
- 文档里的验证状态分三档：**已实测 / 待复核 / 当前不可用**，不许含糊。

### 3.5 许可证纪律

**引任何第三方代码前先查许可证。** 项目当前的结论（[references.md](docs/references.md) §6）：

| 能用 | 不能用 |
|---|---|
| MIT / Apache-2.0 / BSD（libwebp、libvpx、openh264、Guacamole、Termux 的 `terminal-emulator`） | **GPL / AGPL**（RustDesk 是 AGPL，**只能读架构，不可复制代码**） |

`vendor/` 下每个目录都要有 README 说明**来源、tag、许可证依据**。

### 3.6 `references/` 只读

外部项目源码放 `references/`（gitignore，不入库），**只作对照阅读**。
它的 `README.md` 索引记录了每个项目的来源、克隆时间与「最有参考价值的文件」。

---

## 4. 深入阅读

| 想了解 | 看 |
|---|---|
| 产品定位、术语、场景 | [docs/overview.md](docs/overview.md) |
| 系统拓扑、跨 OS 矩阵、全部 ADR | [docs/architecture.md](docs/architecture.md) |
| 什么做、什么不做 | [docs/scope-and-differentiation.md](docs/scope-and-differentiation.md) |
| 线协议、错误码、重连状态机 | [docs/protocol.md](docs/protocol.md) |
| 终端管道为什么这么设计 | [docs/terminal-pipe-design.md](docs/terminal-pipe-design.md) |
| 像素通道/远程桌面怎么落地 | [docs/remote-desktop-design.md](docs/remote-desktop-design.md) |
| 安全模型（配对/授权/加密） | [docs/security.md](docs/security.md) |
| 接入 AI CLI 的能力阶梯 | [docs/integration-strategy.md](docs/integration-strategy.md) |
| 编译/运行/容器/排障 | [docs/deployment.md](docs/deployment.md) |
| 真机无数据线连接 | [docs/device-debugging.md](docs/device-debugging.md) |
| 路线图与阶段红线 | [docs/roadmap.md](docs/roadmap.md) |

---

## 5. 常见坑

| 症状 | 原因 |
|---|---|
| `Unable to locate a Java Runtime` | 没设 `JAVA_HOME`（见 §1.1） |
| Gradle 报 `Operation not permitted` 写 `~/.gradle` | 沙箱/权限限制，需要放宽对用户级缓存的写权限 |
| 找不到 `:androidApp:*` | 在根构建里跑了；要 `cd app` 再跑 |
| App 连不上 daemon | 手机与Server服务端网络不通；真机看 [device-debugging.md](docs/device-debugging.md) §5 |
| daemon 起了但没反应 | 看日志有没有 `/term attach`；没有就是连接没到，不是终端的问题 |
| macOS 采集失败 | 屏幕录制权限（系统设置 → 隐私与安全性 → 屏幕录制） |
| 原生采集库加载失败 | JNA **只认绝对路径**；相对路径会被当成库名 |
