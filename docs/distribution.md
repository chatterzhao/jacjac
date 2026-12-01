# 分发：构建、发布与版本兼容

> 上游：[architecture.md](architecture.md) ADR-5、[security.md](security.md)、[device-debugging.md](device-debugging.md)
> 状态：`[补充]`，需评审转正。

---

## ★ 发版的目标形态（**用户 2026-10-02 定的方向** ✓）

> 用户原话：「**我觉得以后应该是当根据 gitflow 规范，测试完打包发布，脚本会一边打包
> github，gitee 需要发布的并发布，另外一边还打包发布苹果店的。**」

⇒ 画成图就是**一次发版、两条并行的腿** ✓：

```
                  gitflow：develop → release/<x.y> → 冻结 → rc 装机验 → main → tag
                                              │
                                     测试完，跑发版脚本
                                              │
                    ┌─────────────────────────┴─────────────────────────┐
                    │                                                   │
            【腿 A】GitHub ＋ Gitee                              【腿 B】苹果店（App Store）
                    │                                                   │
        Windows（.msi）／Linux（.zip ＋ .deb）                iOS：Client客户端（**免费** ✓）
        Android（.apk）                                       macOS：Server服务端（**¥9.9** ✓）
                    │                                                   │
        产物传两份（两个仓内容一致 ✓）                        xcodebuild archive → exportArchive
        SHA-256SUMS ＋ latest.json ✓                                  → 上传 App Store Connect
        自动清到只留最近 3 个 ✓                                        → 商店页填文案 ＋ 截图
                    │                                                   │
              两边都核对附件 ✓                                    等 Apple 审核（几天 ✓）
```

### 两条腿各自的规矩 ✓

| | 腿 A：GitHub ／ Gitee | 腿 B：苹果店 |
|---|---|---|
| **装什么** | Windows ／ Linux ／ Android | iOS ／ macOS |
| **谁收钱** | **不收** ✓（开源分发 ✓） | **收** ✓（iOS 免费 ✓、macOS ¥9.9 ✓） |
| **签名** | 无（Windows 若签名见下 ✓） | **必须** ✓（Apple Distribution ／ Developer ID ✓） |
| **能不能自动化** | **能** ✓（CI 已跑通大半 ✓） | **半自动** ✗（上传那步要 App Store Connect 凭据 ＋ 人工过审 ✓） |
| **入口** | `scripts/publish-public.sh` ✓ | `scripts/pack-ios-archive.sh` ＋ 上传 ✓ |

### ⚠️ 三条必须守住的 ✓

1. **同一份 `main`** ✓ —— 两条腿的产物**都只从 `main` 打** ✗（`AGENTS.md §3` 的老规矩 ✓）。
   腿 B 的归档脚本自己写着「从哪条线编的」✓，发布前看一眼 ✓。
2. **苹果系【不进 GitHub ／ Gitee** ✗✓】—— **`.ipa` 传上去普通用户装不上** ✗
   （用户 2026-10-02 问过「它干嘛的」✓，结论就是**不传** ✓）。
   ⇒ 那两页只放**能双击装上的东西** ✓；拿 Mac ／ iPhone 的人由发布说明里那段
   「🍎 用 Mac 或 iPhone 的，请看这里」**送去 App Store** ✓（这就是"自动跳转" ✓）。
3. **两条腿的版本号必须同号** ✓（`scripts/check-version-parity.sh` 盯着三处 ✓）——
   否则会出现「App Store 上是 1.0、GitHub 上是 0.2.5」这种对不上的事 ✓。

### 现在到哪一步了 ✓（**如实记 ✗**）

| 环节 | 状态 |
|---|---|
| 腿 A：Android 构建 | ✅ **已实测** ✓（CI 绿 ✓） |
| 腿 A：Linux ／ Windows 构建 | ✅ **已实测** ✓（GitHub Actions run `46227771196`：ubuntu / windows / macos 三平台全绿；本地 Windows 满闸 35/35 ✓） |
| 腿 A：发布到两个仓 | ✅ **已实测** ✓（v0.2.3 ／ v0.2.4 真发过 ✓） |
| 腿 B：iOS 归档 → ipa | ✅ **已实测** ✓（签名 `Apple Distribution` ✓、`get-task-allow=false` ✓） |
| 腿 B：ipa 上传 App Store Connect | ⚠️ **待办** ✗（凭据有了 ✓，还没传 ✓） |
| 腿 B：商店页文案 | ✅ **已写** ✓（`appstore-copy-ios.md` ✓，字符数守卫过了 ✓） |
| 腿 B：商店页截图 | ⚠️ **待办** ✗（见那份文档 §8 ✓） |
| 腿 B：macOS 上架 | ⚠️ **未验** ✗ —— ⚠️ **而且很可能上不去** ✗✓（App Sandbox 与"起 tmux ＋ 录屏"冲突 ✓） |

## ⚠️ 发版链路上【真踩过的坑】—— 2026-10-02 那一轮（v0.2.5）

> 这一节是**给下一个发版的人**的 ✓：**每一条都真的红过** ✓，附**判据**（不是"我觉得修好了"✗）。

| # | 症状（**CI 或日志里的原话** ✓） | 真因 | 判据 |
|---|---|---|---|
| 1 | `No files were found with the provided path: aircontrol-daemon-…` | 工作流的**产物名是旧名** ✗，脚本早改成 `AirControl-Server-*` ✓ | 同一次里 **Android 是绿的** ✓（它那条路径没写错 ✓）—— **"只有一个平台红"本身就是线索** ✓ |
| 2 | `line 64: PROFILE�: unbound variable` | **`$VAR` 后跟全角标点** ✗ ⇒ 变量名被吞 ✓（配 `set -u` 就炸 ✓） | 全文件扫 `\$[A-Za-z_]+` 后跟非 ASCII ✓ |
| 3 | `❌ 没有自带运行时`（而它明明有 ✓） | "自带运行时"只认 `Contents/runtime` 与 `runtime` ✗，**漏了 Linux 的 `lib/runtime`** ✗ | 脚本自己上面那段注释**写着三种布局** ✓ —— **枚举的地方要一起数** ✓ |
| 4 | 公证被拒：`…libjansi.jnilib: The binary is not signed.` | **jar 【里面】的原生库没签** ✗ —— `codesign --deep` **穿不进 jar** ✗ | 取苹果的日志：`notarytool log <id>` ✓ |
| 5 | **`✓ 公证通过`**（而苹果那边是 `Invalid` ✗✗） | `notarytool submit --wait` **在 `Invalid` 时照样返回 0** ✗ | **读输出里的 `status:`** ✓，必须 `Accepted` ✓ —— **"假绿"比红更危险** ✗ |
| 6 | `##[error]找不到 app-image —— 安全闸没东西可扫` | 出 deb/msi 时 app-image 建在**临时目录**里 ✓、用完即删 ✓ | 加**收尾自检**读一次 ✓（别猜 ✗） |
| 7 | `line 236: .ipa: command not found`（**而脚本不中断** ✗） | **双引号里的反引号 = 命令替换** ✗ | 要显示反引号 ⇒ **用单引号包** ✓ |
| 8 | `_notes_2000: command not found` ＋ Gitee 回 `描述不能为空` | 函数**定义在 `if` 分支里** ✗ ⇒ 另一条分支看不见 ✓ | 放在**顶层** ✓ |
| 9 | Gitee 发布页**满屏乱码** ✗（GitHub 那边却是好的 ✓） | `head -c 2000` **按字节截** ✗ ⇒ 切在半个汉字 ⇒ **非法 UTF-8** ⇒ Gitee 把整段毁了 ✓ | 截出来**能合法 decode** ✓（按**字符**切 ✓） |
| 10 | 苹果那段在 GitHub 有 ✓、**Gitee 没有** ✗ | Gitee 的描述**有长度上限** ✓（实测 2000 字符 ✓），被 CHANGELOG 占满 ✓ | ⇒ **越重要的越排前面** ✓ |

### ★ 三条能反复用的规矩 ✓

1. **"只有一个平台红"就是线索** ✗✓ —— 先看**绿的那个**做对了什么 ✓（第 1 条就是这么破的 ✓）。
2. **"假绿"比红危险** ✗✓ —— 凡是"提交成功 / 返回 0"**都不等于结果对** ✓；
   要**读结果里的那个字段** ✓（`status: Accepted` ✓）。
3. **YAML 合法 ≠ GitHub 认** ✗✓ —— `${{ }}` 写成 `${ }` 时 YAML **照样解析通过** ✓
   （它只是个字符串 ✓）⇒ **这类东西得等 GitHub 自己报** ✓。

## 该执行哪个文件（路径都相对项目根目录）

| 你要做的事 | 执行什么 | 说明 |
|---|---|---|
| **正式发版（默认走这条）** | `scripts/release.sh <版本号> [--app <APK路径>]` | 默认**派发 CI**（`--via auto`）：Linux / Windows 原生编 + Android APK，然后调 `scripts/publish-public.sh` 发两仓。macOS 按用户决定暂不进正式发布；CI 根本起不来时才降级本地，见 §1。 |
| 发版（打 tag） | `git tag v0.1.x && git push origin v0.1.x` | 触发 `.github/workflows/release.yml`（matrix 构建、有构建记录）。⚠️ 前提是两个发布 secret 已配（见 §3）。 |
| 只在一台机器上编 | `scripts/release.sh <版本号> --via local` | 强制本机构建：四平台 zip 都能出，但安装器只有本机平台那一个（见 §1）。 |
| 只发已有产物 | `scripts/publish-public.sh <版本号> --dir <产物目录>` | 不构建，只发布。上面两条路径**内部都调它** |

**「发布到公开仓」的实现只有一份**：`scripts/publish-public.sh`。
本地 `scripts/release.sh` 和 CI 的 `.github/workflows/release.yml` 都调它，
所以两条路结果一致。

**发布前必须先改版本号**（`app` / `daemon` / `client` 三处 `CLIENT_VERSION`）并重新构建。
`scripts/release.sh` 会校验 APK 内部版本等于发布版本，不一致直接中止；
CI 侧也在构建前校验源码版本（`.github/workflows/release.yml`）。

## 0. 一句话

**源码仓构建 → 公开仓分发**。公开仓只放**用户文档 + 安装包**，不含一行代码。

```
源码仓 chatterzhao/jacjac（代码，public）
   └─ 打 tag v0.1.0 ──▶ GitHub Actions 构建 Linux / Windows + Android APK
                          │
                          ▼  需要跨仓令牌（见 §3）
公开仓 chatterzhao/aircontrol（只有文档 + Release）
   └─ README / CHANGELOG / docs/install-*.md
   └─ Release: daemon Linux/Windows ×2 + app ×1 + SHA-256SUMS（macOS 暂不打）
```

### CI 首次使用前必须配两个 secret

`.github/workflows/release.yml` 的 publish job 会检查这两个，缺了直接在 CI 里报错中止
（**它不会静默跳过**）：

| Secret | 是什么 | 为什么不用默认的 `GITHUB_TOKEN` |
|---|---|---|
| `PUBLIC_REPO_TOKEN` | 能写**公开仓**的 GitHub PAT | 本仓的 `GITHUB_TOKEN` **写不了别的仓**，跨仓发布必须用 PAT |
| `GITEE_ACCESS_TOKEN` | 能写 Gitee 公开仓的令牌 | Gitee 不是 GitHub，没有共用凭据 |

配置（路径相对项目根目录，在仓库根执行）：

```bash
gh secret set PUBLIC_REPO_TOKEN --repo <源码仓>   # 粘贴 PAT
gh secret set GITEE_ACCESS_TOKEN --repo <源码仓>  # 粘贴 Gitee 令牌
```

**配完先验证一次**：用 `workflow_dispatch` 手动跑、`publish` 勾上，
确认两侧 Release 的附件数都对，再开始依赖打 tag 自动发。

> **CI 第一次真正跑起来是 0.1.47 周期**（此前每次发布都是本地 `release.sh`）。
> 那一跑立刻暴露出两个一直没被发现的问题，记在这里免得重蹈：
>
> 1. **`macos-13` 这个 runner 标签早就没了**（GitHub 2025-12-04 下线）。表现不是
>    报错而是 **job 永远排队**，排了十几分钟也不起来。Intel 的标准档标签现在是
>    **`macos-15-intel`**；`macos-14-large` / `macos-15-large` 是付费档，别用。
> 2. **CI 和本地拼出来的包名不一样**：CI 按 `matrix.slug` 出 `macos-arm64-…`，
>    本地按 minos 出 `macos-min11-arm64-…`。于是**文档和线上产物对不上**。
>    现已把命名与打包收敛到唯一一份实现 `scripts/pack-daemon.sh`，两边都调它。

## 1. 为什么默认交给 **CI**（源码仓已 public，Actions 免费）

**结论先说**：`scripts/release.sh <版本号>` 默认派发 CI（`--via auto`）——
GitHub Actions 在 Linux / Windows 上原生编 Server服务端 + Android APK，
再调 `scripts/publish-public.sh` 发两仓。**macOS 按用户 2026-10-02 的决定暂不进正式发布** ✓，
只用 `installer-probe.yml` 在 Apple Silicon / Intel runner 上验证安装包 ✓。
**CI 根本没能跑起来**（令牌权限 / 派发失败）才降级本机；**CI 真编失败不降级**
（那会把真正的原因吞掉，还会发一个 CI 从没验证过的产物）。

**为什么能这样了**（2026-11-28 起）：源码仓 `chatterzhao/jacjac` 已改为 **public** ✓，
而 GitHub Actions 对公开仓**免费且不限量**。在此之前源码仓是私有的，每次 workflow
都吃计费分钟数，实测起不来时 GitHub 的原话是：

    The job was not started because recent account payments have failed
    or your spending limit needs to be increased.

⇒ 那一阶段的正式发版是本机 `release.sh`。**现在条件变了，默认回到 CI** ✓。
（历史保留：那不是配置写错，是花不花钱的问题 ✓。）

**CI 跑不起来时怎么判**（`ci_build_and_publish()` 里）：
派发前先问 `gh api /repos/<src>` 与 `…/actions/workflows` —— 细粒度令牌要
把源码仓加进仓库范围、并勾上 **Actions: Read and write** ✓；缺了就把原因直接说出来，
然后降级本机（`--via ci` 则直接失败、不降级 ✓）。

**当前手动 dispatch 边界（2026-11-29 实测）**：push 触发的守卫已通 ✓；
本机 fine-grained PAT 对 `/dispatches` 返回 **HTTP 403**（缺 Actions 写权限）✗。
所以 `installer-probe` 与 Release 的手动预演**待复核** —— 等有写权限的令牌后再跑 ✓，
这不是 workflow 配置失败 ✓。

**本机那条仍然保留**（`--via local`），也仍有它自己的代价：
1. **本机出不了别的平台的安装器**。jpackage 不能交叉编 —— 它要拿**本机**的运行时镜像。
   所以本机发版时安装器只有**本机平台那一个**（macOS 上是 `.dmg`），
   Linux / Windows 用户拿到的是 **zip**（需要机器上已有 Java 17+）。
   *（四平台的 zip 本机都能出 —— Server服务端是纯 JVM，只是 macOS 的采集 shim 要按架构交叉编。）*
2. **没有构建记录**。"我本地那份和发布那份一样吗"只能靠 `SHA-256SUMS` + 打包脚本自检来回答。

| | 本机（`--via local`） | GitHub Actions（默认） |
|---|---|---|
| 正式发布目标 | ⚠️ 四平台 zip 都能出（安装器只有本机平台那一个 ✓） | ✅ Linux / Windows + Android；macOS 暂不打 |
| macOS 原生采集 shim | ✅ mac 上编；交叉编 x86_64 实测可行 | ⚠️ installer-probe 在 mac runner 上验，正式 release 暂不进 |
| 可复现 | ❌ 「我本地那份和发布那份不一样」 | ✅ 有记录 |
| 依赖本机环境 | 是 | 否 |
| 花钱 | 不花 | **public 仓免费** ✓ |

> **本地为什么也能出四平台**：Server服务端是**纯 JVM**，同一份 jar 三平台通用
> （Gradle 连 `bin/daemon` 和 `bin/daemon.bat` 都生成了）；唯一分架构的是 macOS
> 的采集 shim，而 `scripts/pack-daemon.sh` 会按目标架构重新编它 ——
> Apple Silicon 上用 `clang -arch x86_64` 交叉编实测产出的就是正确的 Mach-O x86_64，
> `minos` 也照样是 11.0。所以 Intel 包本地出得来，不需要第二台机器。
>
> 这条路径不是"降级凑合"：它是 CI 派发不起来时的**正式退路**，
> 也是 installer-probe 的 Intel runner 万一又变天时的兜底。

**触发方式**：打 tag（`git tag v0.1.0 && git push origin v0.1.0`），
或在 Actions 页面手动跑，或本地 `scripts/release.sh`（默认也会去派发 CI）。

## 1.5 只保留最近 3 个 Release（**硬规矩 ✓**）

**免费版空间不足** ⇒ **每个站只留最近 3 个 Release**（用户定，2026-09-28）。
`publish-public.sh` 发成功之后**自动**跑 `scripts/prune-releases.sh 3 <版本>` ✓；
手工：`scripts/prune-releases.sh 3 --dry-run`（先看要删什么）。

⚠️ **只删 Release ÷ 不删 tag** —— tag 不占空间，源码历史留着 ✓。

---

## 2. 产物清单

| 产物 | 平台 | 说明 |
|---|---|---|
| ~~`AirControl-Server-macOS-Apple-Silicon-v<ver>.zip`~~ | macOS Apple 芯片 | ⚠️ **不再发**（2026-09-28 起 **macOS 只发 dmg** ✓ —— `dmg` 是**双击安装 ＋ 自带运行时**，而 zip 是**手动 ＋ 要先有 Java 17+** ⇒ **dmg 是 zip 的超集** ✓，两个都发只会让人不知道下哪个 ✗）；原本**含** `libaircontrol_capture.dylib`（silicon） |
| `AirControl-Server-macOS-Apple-Silicon-v<ver>.dmg` | macOS Apple 芯片 | 双击安装（自带运行时 ✓）；**封条在打包时验过** ✓ |
| ~~`…macos11+-intel…zip`~~ | macOS Intel | ⚠️ **暂时不发** ✗，见下面的说明 |
| `AirControl-Server-Linux-x64-v<ver>.zip` | Linux x64 | 屏幕捕获走降级方案；**不含** macOS 的 dylib |
| **`AirControl-Server-Windows-x64-v<ver>.msi`** | **Windows 10+（x64）** | **双击即装、不需要管理员**（按用户装 ✓）；**自带运行时 + psmux** ✓ |
| `aircontrol-app-android-<ver>.apk` | Android | ⚠️ 当前是 **debug** 包，需要签名 release 包 |
| `SHA-256SUMS` | — | 用户校验用 |

> ⚠️⚠️ **Gitee 会把文件名里的 `+` 规范化成【空格**】✗（2026-09-28 实测 ✓，
> 而 `scripts/pack-daemon.sh:157` 早就记过这件事 ✓，只是**没接到直链生成那里** ✗）：
> 传上去叫 `AirControl-macos11 -silicon-….dmg` ✓，它 API 给的下载地址是
> `…/AirControl-macos11%20-silicon-….dmg` ✓；**GitHub 则保留 `+`** ✓。
> ⇒ ⭐ **同一个文件名，两个站的直链不一样** —— 所以 `publish-public.sh` 里
> **Gitee 那条要用 `gitee_name()` 把 `+` 转成 `%20`** ✓（不然 **macOS 用户点「检查更新」必然 404** ✗，
> 而 `macos` 恰好是唯一带 `+` 的文件名 ⇒ **只有 macOS 中招** ✓）。

> ⚠️ **Windows 自 0.1.82 起只发 `.msi`，不再发 zip** ✓（2026-09-27 用户定 ✓）：
> 那个 zip 要用户自己先装 Java 17 ✓，而 msi 把运行时带上了 ✓ ——
> 同一个东西发两种形态，只会让人不知道该下哪个 ✗。
> （**和上面 macOS 那条是同一个道理** ✓：`dmg` 是 zip 的超集 ⇒ 只发 dmg ✓。）
>
> ⭐⭐ **命名规范（2026-09-29 定的新规范 ✓，以 `scripts/` 里的实现为准 ✓）**：
>
> ```
> AirControl-<Server|Client>-<系统>-<架构>-v<版本>.<后缀>
> ```
>
> | 产物 | 名字 |
> |---|---|
> | Windows 安装包 | `AirControl-Server-Windows-x64-v<版本>.msi` |
> | macOS 安装包 | `AirControl-Server-macOS-Apple-Silicon-v<版本>.dmg` |
> | macOS zip | `AirControl-Server-macOS-Apple-Silicon-v<版本>.zip` |
> | Linux zip | `AirControl-Server-Linux-x64-v<版本>.zip` |
> | Android | `AirControl-Client-Android-v<版本>.apk` |
>
> 为什么是这几段 ✓：`Server` / `Client` 区分**执行端**与**控制端** ✓；
> **系统与架构都要写全** ✓（`Windows-x64` / `macOS-Apple-Silicon` ✓）——
> 因为同一个 Release 里躺着好几个平台的包 ✓，光看后缀要猜 ✗；
> 架构词用大家认的词 ✓：**`Apple-Silicon` / `Intel` / `x64` / `ARM64`** ✓
> （不是 `silicon` / `amd64` / `aarch64` ✗ —— `silicon` 是旧的简写 ✓，
> 见 `pack-daemon.sh` 里那段 `_zip_arch` 映射 ✓，实测直接拿 slug 拼会拼出 `macOS-silicon` ✗）。
>
> ⚠️⚠️ **旧名字只是历史** ✗✓（`AirControl-<版本>-x64.msi` / `aircontrol-daemon-macos11+-silicon-…` ✓）：
> 已经发出去的 Release 里就是那些名字 ✓（用户的下载链接、`latest.json`、更新检查都指着它们 ✓），
> 所以 `publish-public.sh` 里那段 `gitee_name()`（`+` → `%20`）**对老版本仍然必须留着** ✓，别删 ✗；
> 但**新产物一律不许再用旧名** ✗ —— 2026-09-30 就在这儿逮到过一个
> **只有 Windows 能测出来的死代码** ✓（`pack-daemon-jpackage.sh` 里一条 `if [ "$ext" = "msi" ]`
> 把 msi 直接命名成旧样子 ⇒ 新命名对 msi 是死代码 ✗；macOS 打 dmg 走另一条路 ✓、
> 而 jpackage 不能交叉编 ⇒ 这条只有 Windows 能走的路一直没人走 ✓）。
>
> ⚠️ **新名字里一个 `+` 都没有** ✓ ⇒ §389 那类「Gitee 把 `+` 变成空格」的坑**对新产物不再有** ✓。
>
> ⚠️ **改名不是"改个字符串"就完了** ✗✓（2026-09-30 的教训 ✓）：
> 改名的那三条提交只动了 **3 个脚本** ✓，**文档 / CI / 用户安装说明一处都没跟** ✗
> ⇒ 照着文档操作的人会去找一个**根本不会存在**的文件名 ✗。所以这次一并统一了：
> `docs/cross-platform-release.md` ✓、`docs/distribution.md`（本节 ✓）、
> `dist/public-repo/docs/install-server.md` ✓、`dist/public-repo/aircontrol-skill.md` ✓、
> `.github/workflows/release.yml` ✓（`CHANGELOG.md` / `roadmap.md` / `testing.md` 里的是**历史记录** ✓，不改 ✗）。
>
> > **命名来源**：`macos11+` 里的 `11+` 原本是"**大于等于 11**"（11 = Big Sur ✓）——
> > 新规范里已经不再出现它 ✓；`silicon` / `intel` 那套也换成 `Apple-Silicon` / `Intel` ✓。
> > 最低系统版本仍从原生库的 `LC_BUILD_VERSION` 读 ✓，不靠人记 ✓。
> > 命名只有**两处实现** ✓：`scripts/pack-daemon.sh`（zip ✓）与
> > `scripts/pack-daemon-jpackage.sh`（安装器 ✓），CI 和本地都调它们 ✓。

> ⚠️ **macOS Intel 暂不进正式发布** ✗（用户 2026-10-02 决定 ✓）。
> public 后计费拦已解除 ✓，`installer-probe.yml` 已在 `macos-15-intel` 上启用验证 ✓；
> 正式恢复要等用户明确决定 ✓，不自行取消 ✓。
> **已有的 Intel 用户继续能用** ✓，只是暂时拿不到新版本 ✓。
> **恢复办法** ✓：用户决定后，把 `scripts/release.sh` 里 `macos-x64` 那行、
> 以及 `.github/workflows/release.yml` 里 macOS matrix 两条恢复 ✓。
>
> 各平台 zip 解压出来都是 `daemon/bin/` + `daemon/lib/`，跑 `bin/daemon`
> （Windows 是 `bin/daemon.bat`）。
>
> **macOS / Linux 的包里还捎带了一份官方 tmux 构建**（`daemon/vendor/`，
> 约 650 KB，含许可证）。见下面「为什么 tmux 要随包发」。
**需要 Java 17+**；打包内置 JRE（jlink）属后续工作。

### 2.7 按平台打包：**各平台只在本机打自己那一份** ✓

（2026-09-26 定 ✓；判定与提示都收在 **`scripts/lib-os.sh`** 一份实现里 ✓。）

| 本机 | 打的包 | 安装器 | 不打的 |
|---|---|---|---|
| macOS | `macos-arm64` ✓ + `linux-x64` ✓ + `windows-x64` ✓ | `dmg` | Intel zip（CI 计费问题，见上 ✓） |
| Linux | 三个 zip 都打 ✓ | `deb` | — |
| **Windows** | **一个 zip 都不打** ✓（**只出 msi** ✓，见下 ✓） | `msi`（**要 WiX** ✓；没有就明确说跳过 ✓） | **macOS ✓ / Linux 的 zip 一律跳过** ✓ |

**⚠️ Windows 这条路 2026-09-27 改过** ✓✓（用户定：「windows不再打 zip 包了吧，直接打 msi」✓）：

* **zip 不发了** ✓ —— 理由见 §2 那条（要用户自己装 JDK ✓ / 两种形态让人不知道下哪个 ✓）；
* 但 **`windows-x64` 这个 slug 还在用** ✓ —— 它现在只喂给打安装器那一步 ✓；
* ⚠️ **关键的一环**：`pack-daemon-jpackage.sh` 原来只会**从现成的 zip 里掏 vendor** ✗
  ⇒ 一旦不产 zip，装出来的包就会**静默地少掉 psmux** ✗（表现是"装完了说没有 tmux/psmux" ✓，
  不是报错 ✗）。现在它会**按需请 `pack-daemon.sh` 现捎一份** ✓、只取 `daemon/vendor` ✓、
  打完把那个临时 zip 删掉 ✓ —— **用户手上不会多一个 zip** ✓。
  （实测：`==> 没有现成的 vendor ⇒ 请 pack-daemon.sh 现捎一份` ✓ → `vendor 已就绪（psmux…）` ✓。）
* 中间产物（那个 154MB 的 app-image 目录）**改放临时目录** ✓：以前它落在产物目录里 ✗，
  而那个目录是**直接交给发布脚本**的 ✓ ⇒ 一个装好的 exe 目录会躺在 Release 附件里 ✗。

⚠️ **CI 也改成只出 msi 了** ✓（2026-09-29 用户定：「改了只出 msi」✓）——
`.github/workflows/release.yml` 的 Windows job 里，"打包（zip）"与"上传 zip"两步
各加了一句 `if: matrix.slug != 'windows-x64'` ✓ ⇒ 两条路（本地 / CI）产出的东西一致了 ✓。

⚠️ **这条不只是少一个产物** ✗✓（改的时候要记住 ✓）：`pack-daemon.sh` 在 Windows 上
**还是唯一知道 tmux / psmux 从哪来**的那份实现 ✓（仓库素材 / 本机缓存 / 下载那三条路 ✓），
而它原来只能在"打 zip"这个过程里顺带把 vendor 拷进去 ✓ ⇒
少打那个 zip 之后，**打安装器那一步得换个办法拿 vendor** ✓ ⇒
给它加了 **`--vendor-only`** ✓（只组装 stage、把 vendor 拷进去就停，不压缩、不产出 zip ✓），
由 `pack-daemon-jpackage.sh` 按需调用 ✓（见那个脚本里的三级查找 ✓）。
⇒ "少一个 zip"与"安装器里仍有 psmux"这两件事就不冲突了 ✓。

**为什么 Windows 不打别的平台** ✓（不是偷懒 ✓）：
* **linux 包**要捎上 `tmux-*-linux-x86_64.tar.gz` ✓（得从 GitHub 拉 ✓）；
* **macOS 包**要用 **clang + macOS SDK** 现场编原生采集库 ✓ ——
  `pack-daemon.sh` 里本来就有这道闸 ✓（`打 macOS 包必须在 macOS 上` ✓）。

在 Windows 上做这两件事：要么下一堆用不上的二进制 ✗、要么当场失败 ✗ —— 都是噪音 ✓。
**别的平台交给 CI 的 matrix** ✓（`.github/workflows/release.yml` ✓，它本来就是干这个的 ✓）。

三条相关规矩（都写成注释了 ✓，改动时别踩回去 ✗）：
1. **要求工具要对着真调用** ✓ —— `publish-public.sh` 以前硬性要求 `zip` ✗，
   而全仓**没有一处真的调用 zip** ✓（只用 `unzip` ✓）；Git Bash 默认没 zip ✗ →
   发布脚本**第一步就退出** ✓，看起来像"缺工具" ✗。
2. **平台不对 ≠ 失败** ✓ —— 该跳过的一律 `⏭ 跳过：<为什么>` 并且**退出码 0** ✓；
   一堆红会把人（和后面的排查）引偏 ✓。
3. **先判平台、再判工具** ✓ —— 反过来的话，macOS 上要 `msi` 会先得到一句
   "找不到 jpackage" ✗，那是**误导** ✓。

### 2.7.1 装出来的 Windows 安装包长什么样（**用户拿到手的那四件事** ✓ 2026-09-29 补 ✓）

用户 2026-09-29 的原话（四条一起提的 ✓）：

> 「安装过程**没有选择安装位置** ✓，**重装不会记住之前的安装位置**自动选中那个位置 ✓，
> 另外是**安装或桌面没有图标** ✓，我们打包的 msi 安装后是要有**Server服务端**的 ✓。
> **系统图标您帮我生成合适的** ✓。」

**先摆改前的事实**（不是猜 ✓ —— 是直接在**发出去的 v0.2.0 msi** 上读出来的 ✓）：

```
$ python3 scripts/fix-msi.py <那份 msi> --report
    向导对话框：**一张 UI 表都没有** ✗ ⇒ 双击是**全静默安装**（没有向导、没有进度、更没得选目录 ✗）
    桌面快捷方式：**没有** ✗（装完桌面上找不到 ✗）
    图标：1 个 JpARPPRODUCTICON(518656 字节)      ← jpackage 自带的默认图标 ✗
    记住安装位置：**没有** ✗
```

四条**逐条对上** ✓。根因和修法：

| # | 现象 | 根因（实测 ✓） | 修法 |
|---|---|---|---|
| ① | 装的时候没得选目录 | jpackage **不加 `--win-dir-chooser` 时一张 UI 表都不产** ✓（25 张表里没有 `Dialog`/`Control`/`UIText` ✓）⇒ 全静默装 ✓ | 加 `--win-dir-chooser` ✓ |
| ② | 装完桌面没图标 | `Shortcut` 表只有 1 行、`Directory_` 是 `ProgramMenuFolder` ✓（只有开始菜单 ✓） | 加 `--win-shortcut` ✓ |
| ③ | 图标是默认那张 | 仓库里**一个图标资源都没有** ✓ ⇒ jpackage 用自带的 ✓ | `scripts/make-icons.py` 生成 ✓ + `--icon` ✓ |
| ④ | 重装记不住位置 | 见下面单独一段 ✓（jpackage 那条路**从来没接上** ✓） | `scripts/fix-msi.py` 补 3 行表 ✓ |

**改后的判据**（同一份 msi、同一个 `--report` ✓）：

```
    向导对话框：23 个（有 ⇒ 会问安装位置 ✓）
    桌面快捷方式：有 ✓
    开始菜单快捷方式：有 ✓
    图标：2 个 JpARPPRODUCTICON(440320 字节), icon_696305692(31705 字节)   ← 后者就是我们那张 ico ✓
    记住安装位置：有 ✓ Software\AirControl\InstallDir → INSTALLDIR ✓
```

⭐ **`JpARPPRODUCTICON` 是个 PE 可执行文件**（开头 `4d 5a` = `MZ` ✓），**不是图标** ✓ ——
jpackage 是拿**启动器 exe 本身**当"应用和功能"的图标源 ✓（Windows 从 exe 里抽图标 ✓）。
所以"图标到底换没换"**不能看那个字节数** ✗，得看**装出来的 exe 里的图标** ✓：

```
$ [System.Drawing.Icon]::ExtractAssociatedIcon("D:\AC-Test\AirControl.exe")   → 32x32
（放大看就是蓝底白屏 + 深蓝 >_ 提示符 —— 我们自己那张 ✓）
桌面快捷方式的 IconLocation → …\Installer\{…}\icon_696305692,0               ← 指的就是它 ✓
```

#### ★ ④ 为什么"记住安装位置"从来没成功过（两处都坏 ✓）

用 `scripts/msi-tables.py` 读 jpackage 生成的 MSI（原文 ✓，不是猜 ✓）：

```
RegLocator : Software\AirControl\AirControl\1.82    ← ⚠️ 版本号写死在 key 里 ✗
AppSearch  : RM_RF48431AECBD69377EA800D62616352F20  ← 搜出来的属性叫这个名字
Property   : （没有 INSTALLDIR 这一行）
```

* **key 带版本号** ✗ ⇒ 装 `1.82` 写进 `…\1.82` ✓，升到 `1.83` 时它去读 `…\1.83` ✓
  —— 那个键**还不存在** ✓ ⇒ 必然读空 ✓（**跨版本记住位置，从来没可能成功** ✗）；
* **搜出来的东西没人用** ✗ ⇒ `AppSearch` 填的是 `RM_RF…` ✓，而 **`INSTALLDIR` 没有任何一行去赋值** ✓
  （`Property` 表里没有 ✓，`CustomAction` 里也没有一条 `Type=51` 去设它 ✓）。
  查清了：`RM_RF…` 只喂给 `WixRemoveFolderEx`（升级时**删掉旧目录树** ✓），**跟"记住位置"不是一回事** ✓。

⇒ `scripts/fix-msi.py` **只增不改**地补三行 ✓（jpackage 自己那套**一行都不动** ✗）：

```
INSERT Registry   : Software\AirControl  InstallDir = [INSTALLDIR]
INSERT RegLocator : Signature=ACRememberInstallDir  Root=HKCU  Key=Software\AirControl  Name=InstallDir
INSERT AppSearch  : Property=INSTALLDIR  ←  ACRememberInstallDir
```

**为什么这样一定对**（顺序是命门 ✓，两张序列表都核过 ✓）：

```
   50  AppSearch             ← 先把上次的目录读进 INSTALLDIR ✓（**此时旧版本还在** ✓）
  798  RemoveExistingProducts ← 升级到这儿才删旧版本（连带删掉旧的那格注册表 ✓）
 1000  CostFinalize          ← 目录定案：INSTALLDIR 有值就用它 ✓
 5000  WriteRegistryValues   ← 把这次选的目录写回去 ✓（供下一次用 ✓）
```

**实测判据 ✓✓**（静默装也能验 ✓，因为 `InstallExecuteSequence` 里也有 `AppSearch@50` ✓）：

```
A) msiexec /i AirControl-0.2.1-x64.msi /qn INSTALLDIR="D:\AC-Test"   → exit 0
   D:\AC-Test\AirControl.exe ✓   桌面 AirControl.lnk ✓   InstallDir=D:\AC-Test\ ✓
B) msiexec /i AirControl-0.2.2-x64.msi /qn        （★ **不给 INSTALLDIR**）→ exit 0
   D:\AC-Test\AirControl.exe ✓   ← ★ **自己回到上次那个目录了** ✓
   %LOCALAPPDATA%\AirControl   ✗ ← **没有退回默认位置** ✓
日志原文（它就是机制的现场 ✓）：
   PROPERTY CHANGE: Adding INSTALLDIR property. Its value is 'D:\AC-Test\'.
   Dir (target): Key: INSTALLDIR , Object: D:\AC-Test\
   Executing op: RegRemoveValue(Name=InstallDir,Value=[INSTALLDIR],)   ← 旧版本这时才被移除
```

#### ⚠️ 一条**必须知道**的副作用：卸载会把**整棵安装目录**删掉 ✓✓（2026-09-29 亲测 ✓）

jpackage 的 msi 里有一个 `WixRemoveFolderEx` ✓（`On=2` = 卸载时 ✓）——
它拿注册表里记的路径（就是上面那条 `RM_RF…` ✓）**递归强删整个目录树** ✗，**不管那目录里还有什么** ✓。

**我自己就踩了** ✓：上一轮把应用装进了 `D:\aircontroltest`（我的临时目录 ✓，里面还有脚本和日志 ✓），
一执行卸载 ✓ ⇒ **整个目录被清空** ✓✓（连我写在里面的探测脚本一起没了 ✓）。

⇒ 两条操作约定（**写在这里，因为它一定会再发生** ✓）：

1. ⚠️ **安装位置一定要选一个"只属于 AirControl"的目录** ✓（默认的 `%LOCALAPPDATA%\AirControl` 就是 ✓）
   —— 选一个装着别的东西的目录，卸载时那些东西**会一起没** ✗。
2. ⚠️ **测安装器时别把目录和"别的工作"共用** ✗（我踩的就是这条 ✓）。

> ✅ **2026-09-29 已改成安全的那一种** ✓✓（`scripts/fix-msi.py` 的 `patch_uninstall_safety` ✓）：
> 把 `WixRemoveFolderEx` 表里那条 `RM_RF…` 删掉 ✓（**只删表里那一行** ✓，不动 `CustomAction` /
> `InstallExecuteSequence` ✓ —— 表空了那个 deferred action 就是空转 ✓）⇒ 退回**标准 MSI 语义**：
> **只删自己装的文件 ＋ 只删空目录** ✓。
>
> **为什么这样做是对的**（不是"少删点更保险"而已 ✓）：那条递归删的本意是"升级时把旧目录清干净" ✓，
> 而**旧版本自己的卸载本来就会删掉它装的那些文件** ✓（398 行 `RemoveFile` 一个个都记着 ✓）；
> 更要紧的是**Server服务端自己写的东西压根不在安装目录里** ✗✓ —— 状态全在 `~/.aircontrol` ✓
> （连接码 / 设备表 / 日志 / tmux 配置 ✓）⇒ **安装目录里不会长出"没人认领的文件"** ✓
> ⇒ 那条递归删**收益几乎为零，代价却是删用户的东西** ✓。
>
> **受控 A/B（单变量 ✓✓，两个目录里都先放一个 `keepme.txt` ✓）**：
>
> ```
> 改前（无补丁的那版）：装进 D:\AC-BEFORE → 卸载 → keepme.txt **被删了** ✗✗
> 改后（有补丁的那版）：装进 D:\AC-AFTER  → 卸载 → keepme.txt **还在** ✓✓
> 两边的 AirControl.exe 都被清干净了 ✓（该删的还是删 ✓）
> ```
>
> ⚠️ **对已经发出去的老版本无效** ✗：它们自己那份 msi 里那条还在 ✓ ——
> 所以用户**升级**到新版时，跑的是**旧版自己的卸载** ✓，仍会把那个目录清掉 ✓
> ⇒ 上面那两条操作约定**依然要守** ✓。

### 2.7.2 安装器：**参数还是环境检测？两个都要** ✓（2026-09-27 定 ✓）

| 手段 | 作用 | 为什么不能只有它 |
|---|---|---|
| **环境检测**（默认 ✓） | 有没有 `jpackage` / WiX / `hdiutil` —— 没有就是**物理上打不出来** ✓ | 只靠它 ⇒ "**要不要发安装器**"由"我这台机器装了什么"替你决定 ✗，而这在产物上看不出来 ✗（Release 照样成功 ✓、`SHA-256SUMS` 照样自洽 ✓，只是少一个文件少一行 ✓） |
| **`--with-installer`** ✓ | **这一版必须有安装器**：要不到就 `exit 1`、**不许发** ✗ | 只靠它 ⇒ 每台机器都得多打一个参数 ✓，忘了就又回到上一条 ✗ |

**做法**：默认**保持自动检测** ✓，但**在开工之前就把结论说出来** ✓
（`==> 这一版会有安装器：msi` ✓ / `⚠️ 这一版不会有安装器（msi）：<为什么>` ✓
＋告诉你怎么补 ✓）；要"不许缺"就加 `--with-installer` ✓。

**判据**（都真跑过 ✓，2026-09-27 ✓）：
```
$ scripts/release.sh 0.1.82 --dry-run --with-installer            # 有 WiX
  ==> 这一版会有安装器：msi（自带运行时）
  ==> 没有现成的 vendor ⇒ 请 pack-daemon.sh 现捎一份（只取 vendor，zip 当场删掉）
  ==> 产物：AirControl-0.1.82-x64.msi
  ✓ 开始菜单目录名已从「未知」改成 AirControl（读回校验通过 ✓）
  8cd5385…  *./AirControl-0.1.82-x64.msi                     ← 校验和里只有它

$ JAVA_HOME=<没有 jpackage 的目录> scripts/release.sh 0.1.82 --dry-run --with-installer
  ❌ --with-installer：这台机器打不出 msi —— 没有 jpackage（要 JDK 17+…）   exit 1

$ 同一个环境、去掉 --with-installer
  ⚠️  这一版不会有安装器（msi）：没有 jpackage…                              exit 0
```
⚠️ 顺带修掉一处**同族**的缺陷 ✓：`--no-build` 那条预检用的是**另一份**通配符清单 ✗
（少了 `*.deb` / `*.msi` ✓）⇒ Windows 只发 msi 之后它数出 **0 个** ✓ ⇒
判自己"几乎没有产物"并 `exit 1` ✗（产物目录里明明躺着 73.6MB 的 msi ✓）。
现在两处**共用同一个数组** ✓（各写一份，迟早再次不一致 ✗）。

## 2.5 为什么 tmux 要随包发

Server服务端需要 tmux：没有它，会话管理就是残的（新建/切换/重开会话全报 E004、
断线丢现场、手机上看不到实时画面）。而**真实用户不会自己去敲 `brew install tmux`**，
所以 `daemon deps install` 会替他装。

装的是 **`tmux/tmux-builds`** —— tmux 组织自己发的构建，约 1MB 的静态二进制，
只依赖系统 libc（实测 `otool -L` 只有 `libSystem` + `libresolv`）。
**不用 sudo、不用包管理器、不需要交互**。

**但它挂在 GitHub 上，而国内时通时断。** 实测：
- 一台国内 Linux：30 秒只拉到 78%（约 26 KB/s）就被截断
- 另一台：直接 `Failed to connect to github.com port 443` 超时

而 CI 跑在 Azure，拉 GitHub 很快。所以**发版时拉一次、随包发出去**
（`scripts/pack-daemon.sh` 里的 `bundle_tmux`）：用户从 Gitee 下我们的包（国内快），
`daemon deps install` 时**完全不需要网络**。

顺带解决了完整性：包本身已经在 `SHA-256SUMS` 里，tmux 二进制跟着它一起受校验，
不用另立一套「清单 + 校验和」。再分发也合规 —— 包内附了官方的 `LICENSES.tar.gz`
（tmux 是 ISC 许可）。

> 拉不到**不是错误**：本地发版时 GitHub 可能连不上，那就**不捎**，包照常产出。
> `TmuxInstaller` 还有一条「直接去 GitHub 下」的退路。

## 2.6 首次打开（macOS）：Gatekeeper 会拦一下

从**浏览器**下载的 `.dmg` 会被打上"来自互联网"的隔离属性（`com.apple.quarantine` ✓），
首次打开时 Gatekeeper 会拦 ✓。**这不是包坏了** —— 两种自救办法，任选一种：

```bash
# 办法一（推荐，图形界面）：在"访达"里**按住 Control 点** AirControl.app → 打开 → 再点一次"打开"
# 办法二（命令行）：
xattr -d com.apple.quarantine /Applications/AirControl.app
```

⚠️ **0.1.68 的 dmg 会报"已损坏"，不是"未识别的开发者"** ✗ —— 这是个真 bug，**下个版本修好了** ✓：

- **原因**：jpackage 是**先签名**的 ✓，而打包脚本是**签完之后**才往 `Contents/vendor` 里拷 tmux ✓
  → 签名里的"封条"当场就破了 ✓（`codesign --verify` 会点名 `file added: …/Contents/vendor/tmux-…`）。✓
- **后果**：封条坏的包在 Gatekeeper 严格的环境里被判成"**已损坏**" ✓ —— 这句话对用户**没有可操作性** ✗
  （而"未识别的开发者"至少还能右键打开 ✓）。**能自救的错误**和**不能自救的错误**不是一回事 ✓。
- **修法**：拷完 vendor **补签一次**（ad-hoc ✓，不需要苹果开发者账号 ✓），并在打包时**验封条** ✓，
  验不过就让打包失败 ✓（一个"已损坏"的包不该被发出去 ✓）。**0.1.68 之后的版本**带上这个修复 ✓。
- **0.1.68 临时自救**：办法一/办法二**照样有效** ✓（隔离属性去掉之后就能开 ✓）。

> 想彻底不再出现这一拦，需要 **Apple 开发者账号做签名 + 公证** ✓ ——
> **本仓已配好**（付费团队 `N2566Z4264`、Developer ID 证书、六个 GitHub secret 都在 ✓）。
> 发布链路：`release.yml` 在打 tag 时用 secret 建临时钥匙串、存公证 profile、签名＋公证＋staple ✓；
> **本地打包默认不公证**（本机没有 notary profile），所以本地产物仍会拦第一次打开 ✓ ——
> 要给本地包公证，按 [`release-credentials.md` §9](release-credentials.md) 在本机建一次 profile ✓。

## 3. 发布令牌（必读）

**本仓的 `GITHUB_TOKEN` 写不了别的仓。** 这是 GitHub 的硬约束，不是配置问题。

所以自动发布需要一个**跨仓凭证**。两条路：

| 方案 | 优点 | 缺点 |
|---|---|---|
| Fine-grained PAT | 好配 | **长期有效**，泄漏即被滥用 |
| **GitHub App + installation token** ⭐ | 短期、可吊销、权限最小 | 多花 20 分钟配置 |

配置方式（以 PAT 为例，先跑通再说）：

```bash
# 1. 建一个只对 chatterzhao/aircontrol 有 contents:write 的 fine-grained PAT
# 2. 存成源码仓的 secret
> 没配会怎样：CI 里有个**凭据预检**任务，缺任何一个都会在**几秒内**失败并把缺的名字打出来
> （不会先白构建 7 分钟）。同一份凭据检查在 publish 任务里也有 —— 预检只是把它提前。
> 本地仍可先用 `scripts/publish-public.sh <版本> --dir <产物目录>` 发布。

gh secret set PUBLIC_REPO_TOKEN --repo chatterzhao/jacjac
# 3. （可选）用 variable 覆盖默认的公开仓
gh variable set PUBLIC_REPO --repo chatterzhao/jacjac --body "chatterzhao/aircontrol"
```

**没配令牌会怎样**：`publish` job **明确报错**并给出上面这几步，而不是静默跳过——
发布是这条流水线的全部意义，不能悄悄不发生。

> ⚠️ **这个令牌是能往你的公开发布页推东西的。** 一旦泄漏，攻击者可以给用户发一个假 APK。
> 所以：优先用 App 令牌；给 publish job 挂 environment 人工审批；产物必须带 SHA-256。

## 4. 版本兼容

两边能**独立升级**，所以版本错配是**常态**，不是异常。三件事保证它不会变成玄学问题：

### 4.1 区分「应用版本」与「协议版本」

| | 何时变 | 用途 |
|---|---|---|
| **应用版本** `0.1.0` | 每次发版 | 展示、提示升级 |
| **协议版本** `1`（整数） | **只在破坏性改动时 +1** | 判断能不能讲得通 |

混用会导致兼容判断要么过松（改句文案也判不兼容）、要么过严（解析失败了还说兼容）。

### 4.2 握手时交换版本

```
App  ──hello{pin, clientName, protocol, version}──▶  daemon
App  ◀──capabilities{..., version, protocol, minClient}──  daemon
```

两个字段都**有默认值**：老版本 Client客户端不带也能连（按 0 处理）。
这是刻意的——否则升级Server服务端会把所有旧 App 一次性打死。

### 4.3 三条规则

| 情况 | 判定 | 行为 |
|---|---|---|
| App 协议 < Server服务端 `minClient` | **不兼容** | Server服务端拒绝，回 `E_CLIENT_TOO_OLD`，App 显示「请更新 App」 |
| Server服务端协议 > App 协议 | 兼容但落后 | App 显示「Server服务端较新，建议升级 App」，功能按能力协商降级 |
| 其余 | 兼容 | 正常 |

判定结果**必须显示在界面上**（现在显示在状态栏下面一行）。不显示的话，
用户只会觉得「这 App 今天怎么怪怪的」，然后去猜。

### 4.4 多版本共存

GitHub Release 天然保留所有 tag，用户想回退旧版本直接下旧 tag 的包。
当前**不做强制升级**——预览期的策略是「提示而不阻断」。

**改动协议时要做的**：
1. 三份协议副本（daemon / client / app）同步改（`AirMessage.kt`）
2. 破坏性改动才 `PROTOCOL_VERSION++`
3. 若要淘汰老版本 Client客户端，抬 `MIN_SUPPORTED_CLIENT_PROTOCOL`，并在 CHANGELOG 里写明

> ⚠️ **协议有三份副本，最容易漏 `client/`。** 漏了的表现是所有用例突然全挂、
> 报「Client客户端版本过旧」——因为那个不带 `protocol` 的 hello 被按 0 处理然后拒掉了。

## 5. Client客户端的多平台现状（含鸿蒙）

### 5.1 事实

| 平台 | 状态 |
|---|---|
| **Android** | ✅ 已实现，CI 里编得出来 |
| **iOS** | ❌ 宿主未创建 |
| **鸿蒙** | ❌ 宿主未创建 |

`app/shared/build.gradle.kts` 目前只有 `androidTarget()`，`app/` 下只有 `androidApp`。
所以 **workflow 里没有 iOS/鸿蒙 job——不是漏了，是代码不存在。**

### 5.1.1 鸿蒙对 JDK 的要求：**17**，21+ 还不支持

**结论：鸿蒙工具链目前锁 JDK 17。**

证据（都是华为官方渠道）：

- FAQ：[「JDK 版本不匹配导致编译失败」](https://developer.huawei.com/consumer/cn/doc/harmonyos-faqs/faqs-compiling-and-building-14)——
  说明版本是**强校验**的，不匹配直接编译失败，不是警告
- 开发者问答：[「HarmonyOS 在 PC 端如何安装 JDK21 或 25？**目前仅看到 JDK17**」](https://developer.huawei.com/consumer/cn/forum/topic/0201216292502490402)
- 开发者问答：[「鸿蒙 PC 对 **JDK 21 及以上版本**的支持路线图是什么」](https://developer.huawei.com/consumer/cn/forum/topic/0208214238763794004)——
  有用户在问路线图，说明**当时还没支持**

**这对我们是个好消息：项目已经全用 JDK 17，不冲突。**

```
daemon/build.gradle.kts  jvmToolchain(17)
client/build.gradle.kts  jvmToolchain(17)
term/build.gradle.kts    jvmToolchain(17)
.github/workflows/release.yml   java-version: "17"
```

> ⚠️ **但别把 JDK 和 NDK 搞混**：鸿蒙接入要点里有「entry 模块加 C++(NAPI) 支持」
> （见 §5.2），那用的是 **NDK**，跟 JDK 是两回事。
> 鸿蒙这边要额外准备的是 **DevEco Studio + SDK + NDK**，JDK 反而不用操心——
> DevEco 自带一份（在它的 `jbr` 目录里）。

**这也意味着**：将来做鸿蒙时，**根项目的 `jvmToolchain(17)` 不用动**。
如果哪天鸿蒙跟进到 21，那时再评估要不要抬——**现在抬会同时把鸿蒙路堵死**。

### 5.2 但是：Kuikly 官方支持鸿蒙，而且模板就在手边

本仓库装了 **13 个 Kuikly skill**（`.claude/skills/kuikly-*`），其中一个脚本能把
**官方 KuiklyUI 仓库**拉到本地：

```bash
bash .claude/skills/kuikly-ui-framework/scripts/update-repository.sh
# → .claude/skills/kuikly-ui-framework/references/KuiklyUI/
```

拉下来之后，做鸿蒙要用的东西**全都在**：

| 需要什么 | 官方仓里的位置 |
|---|---|
| 鸿蒙宿主 Demo（照抄的模板） | `ohosApp/` |
| 鸿蒙渲染器 | `core-render-ohos/` |
| 鸿蒙 Gradle 配置 | `build.2.0.ohos.gradle.kts`、`settings.2.0.ohos.gradle.kts` |
| 鸿蒙构建脚本 | `2.0_ohos_demo_build.sh` |
| 接入步骤 | `docs/QuickStart/harmony.md` |
| 调试 | `docs/DevGuide/ohos-debug.md`、`harmony-dev.md` |
| **自定义 View 跨平台** | `docs/DevGuide/expand-native-ui.md` |
| **自定义 Module 跨平台** | `docs/DevGuide/expand-native-api.md` |

**接入要点**（摘自 `docs/QuickStart/harmony.md`）：
1. 鸿蒙工程（DevEco Studio）的 `entry/oh-package.json5` 加 `@kuikly-open/render` 依赖，
   **版本号要和 KMP 侧 Kuikly 版本一致**
2. entry 模块加 C++(NAPI) 支持，在 `napi_init.cpp` 里按 `core-render-ohos/entry` 的写法实现 `InitKuikly`
3. 渲染走 **ArkUI C-API**
4. ⚠️ **鸿蒙模拟器不支持 x86 Mac**，要 Apple Silicon（本机是 M 系列，没问题）

### 5.3 真正的工作量在哪

| 层 | 现在 | 加鸿蒙要做什么 | 量级 |
|---|---|---|---|
| UI 页面（`ConsolePage` 1000+ 行） | Kuikly DSL | **不用动，跨平台免费** | 0 |
| 业务逻辑（协议/会话/配对） | commonMain | **不用动** | 0 |
| 7 个 `expect`（通知 4 + 存储 3） | androidMain 有 actual | 写 ohos actual | 小 |
| **自定义 View ×2** | `AirTerminalRenderView`(578) + `AirScreenRenderView`(264) | **ArkTS 重写**（照 `expand-native-ui.md`） | **中—大** |
| **终端模拟器** | vendored **Termux 是 Java** | ⭐ **最大的一块**：鸿蒙上要换一个 VT 终端模拟器实现 | **大** |

> 这正是 [references.md](references.md) 早记下的：三个平台宿主各 3-4 千行桥接绕不开。
> Kuikly 让 **UI 层**免费，但**自定义 View 与平台能力**必须每端实现。

### 5.4 建议顺序

1. **先不碰鸿蒙**。Android 单端跑通 → 用户真的在用 → 再谈第二端。
2. 真要加：**先照 `ohosApp/` 把空壳宿主跑起来**（能显示一个 Kuikly 页面），
   验证工具链，再逐个补 actual 和自定义 View。
3. 终端那一块单独排期——它不是"移植"，是"重写一个终端模拟器"。

---

## 5.5 发布前的安全闸（**别绕过**）

`scripts/publish-public.sh` 在推任何东西之前跑**两道检查**，命中即中止：

| 闸 | 查什么 | 规则文件 |
|---|---|---|
| **敏感数据** | 开发机的真实地址、家目录路径、用户名、令牌、私有仓地址 | `scripts/sensitive-patterns.txt` |
| **源码泄漏** | `*.kt` / `*.java` / `*.kts` / `*.map` / `*.dSYM` / `-sources.jar` / `src/` | 脚本内 |

扫两类东西：要推的**文档**，和要上传的**产物**（APK / zip 会解开扫，jar 内层也扫）。

### 为什么必须有

真实教训：开发时顺手把**自己的真实 Tailscale 地址**填进地址框的 placeholder，
编进了 APK。**`0.1.3` 和 `0.1.4` 两个包发出去之后**才发现——
那时候它已经躺在公开平台上了，别人照着填就可能连到开发者的机器。
两个包后来被迫下架重建。

**这类错误应该在发出去之前被拦住，而不是发完再扫。**

同一轮还抓到：编译出的 `libaircontrol_capture.dylib` 里带着
`/Users/<构建者>/…`——那是 clang 默认把**输出路径**写进了 `LC_ID_DYLIB`。
修法是显式 `-install_name @rpath/…`。

### 写闸的两个坑（都踩过）

1. **闸自己不能比被检查的东西更脆**。第一版用了 `find -regextype`——
   macOS 的 BSD find 不支持，命令静默失败，**检查永远通过**。
   永远通过的闸比没有闸更危险，因为它给的是假信心。
2. **`set -euo pipefail` 下，任何可能失败的命令替换都会杀掉整个脚本**——
   包括检查命令本身。全部要 `|| true`。
   实测踩到：`grep -P`（macOS 没有）让自检把脚本打死了。

### 怎么确认闸真的有用

**做阳性对照**：造一个**应该被拦住**的假产物，确认它真被拦住、退出码非 0。

```bash
# 假产物：塞一个 .kt 进去
mkdir -p /tmp/fake/src && echo 'fun main(){}' > /tmp/fake/src/Leak.kt
(cd /tmp/fake && zip -qr aircontrol-app-9.9.9.apk src/ && printf x > SHA-256SUMS)
./scripts/publish-public.sh 9.9.9 --dir /tmp/fake --dry-run   # 必须失败
```

**只跑真产物"通过"是不够的**——那可能只是因为闸根本没生效。

---

## 5.5.1 发布前的**测试闸**（2026-09-25 补，因为以前这一步**根本不存在**）

安全闸只查"**会不会泄露**" ✓，**不查"功能对不对"** ✗ —— 实测确认过两条：
- **发版脚本一次测试都不跑** ✗（它跑的是安全闸 / 源码泄漏 / UI 文案）；
- **`scripts/check-all.sh` 默认只跑 4 个 daemon 测试类** ✗（`ProtocolMirror` / `ProtocolRoundTrip` /
  `ApprovalRoundTrip` / `AcpMergeRule`）—— 完整套件要加 `--full`，脚本自己写着"慢，合并前 / 发版前跑"。

**于是：一个失败的测试可以一路发到线上** ✗ —— 这句话以前只是"理论上"，2026-09-25 变成**实测** ✓
（当时确实有一条稳定失败的用例躺在那里 ✓）。

所以发版前**必须**做这三件事 ✓：

```
① 清干净环境 ✓：本机不要留着别人占 8080 / 18099 的Server服务端
   （实测踩到 ✓：残留的Server服务端让两个 E2E 红了 ✗，看起来像产品坏了 ✓，其实是端口冲突 ✓）
   看一眼：lsof -nP -iTCP:8080 -iTCP:18099
② 跑全量：scripts/check-all.sh --full ✓ —— **必须全绿**才继续
   （daemon 全量 ≈ 16 分钟 ✓，app 全量另算 ✓；慢，但这是唯一能拦住"发出去才发现"的地方 ✓）
③ 两类用例会**因为机器本身**红 ✓，红的时候要看清是不是环境：
   · live / E2E 画面类 ✓：需要**这台机器真的能抓屏** ✓
   （macOS 上"授权显示是开着的、但系统没把画面给出来"是真实存在的一种状态 ✓ —— rc=4 ✓）
   · 探针类 ✓：连不上就该**跳过** ✓，不该判红 ✓（探针只对"真连上了但行为不对"负责 ✓）
```

**规矩** ✓：**全量绿之前，不发版** ✓ —— 版本号改了可以等 ✓，发出去的包收不回来 ✗。

## 6. 相关文档

| 文档 | 内容 |
|---|---|
| [device-debugging.md](device-debugging.md) | 真机无数据线连接（Tailscale / 无线 adb） |
| [security.md](security.md) | ADR-9：配对/授权/加密——**版本兼容与它无关，别混** |
| [deployment.md](deployment.md) | 本地编译、容器化、模拟器 |
| [macos-dev-bootstrap.md](macos-dev-bootstrap.md) | **一条命令引导 macOS 签名/公证**：有账号与没账号两条路、模板入仓/生成脚本忽略的模式 |
| [references.md](references.md) | 参考项目精读（含三个平台成本的校准） |

---

## 5. 升级与卸载：谁会丢、谁不丢

**一句话**：**状态在 `~/.aircontrol`（Server服务端）和手机的应用数据里** ——
只要这两处不动，配对就一直在；动了哪一处，那一端就得重新配对。

| 动作 | 做了什么 | 手机会怎样 | 验证程度 |
|---|---|---|---|
| **Server服务端升级** | 只换程序（`bin/`+`lib/`），**状态目录不动** | **不用重配**，自动重连（设备令牌还在） | ✅ **实测**：0.1.52 发版后两台的 `perm --check` 仍有效、设备未重配 |
| **Client客户端升级**（覆盖安装） | Android 保留同包名的应用数据 | **不用重配** | ⚠️ 平台既定行为（同包名覆盖安装保留 data）；**我没实测** |
| **Client客户端卸载重装** | 应用数据**全清**（令牌、历史、证书指纹） | **必须重新配对** | ⚠️ 平台既定行为；令牌确实存在应用数据里（`saveDeviceToken`） |
| **Server服务端卸载**（`~/.aircontrol` 一起删） | 设备令牌、永久码都没了 | **每台手机都要重新配对** | 依据代码事实：状态全在那个目录 |
| **Server服务端卸载**（只删程序、留 `~/.aircontrol`） | 重装后读到同一份状态 | **不用重配** | 依据代码事实 |

### 由此得出两条操作约定

1. **Server服务端卸载前先备份 `~/.aircontrol`**（或者干脆别删它）——
   里面是设备令牌与永久码，删了就得把每台手机重新配一遍。
2. **手机卸载不影响Server服务端**：Server服务端那边的 `devices.tsv` 会留下一条"孤儿"记录
   （无害，但你可以删掉它）。

### 还有一件容易忽略的

**Client客户端的连接历史里存着证书指纹**（`fp`）。换Server服务端证书之后，
那条历史会连不上并**明确告诉你"证书和上次不一样"** ——
这是设计如此（固定指纹就是为了挡住这个），不是 bug。要连就重新配一次对。

---

## 📌 **v0.2.4 的 rc 重打过一遍了** ✓（2026-10-01 ✓）—— **因为原来那份【停在 `4fe53907`** ✗**】**

### 为什么要重打 ✗

**发版前自查那一步数出来的是** ✓：
```
build/release-jpackage/build-info.txt   提交: 4fe53907 ✗
当前 release/0.2                         c083ffd8 ✓
```
**⇒ 【那份 rc 【一个后续提交都没含** ✗✓**】** ✓ ——
**⚠️ 其中包括【一个真修复 ✗】**：**③「打开时不要超出屏幕」那个夹窗口的 bug** ✓
（**它是在 `4fe53907` 【之后** ✓**才修好的** ✓）。

**⇒ 【"rc 端到端验过"那句话【是对旧产物说的 ✗✓】** ——
【用户会拿到一个"验过、但不是这一版的"东西 ✗】。

### 怎么重打的 ✓

**⚠️ 用现成的入口 ✓，别自己发明流程 ✗**（**`release.sh` 开头那份说明就是为这个写的 ✓**）：
```bash
bash scripts/release.sh 0.2.4 --dry-run     # 只构建打包、不推送 ✓
```
**⇒ 出了三件 ✓**：
```
AirControl-Server-macOS-Apple-Silicon-v0.2.4.dmg    79M ✓
AirControl-Server-macOS-Apple-Silicon-v0.2.4.zip    22M ✓
AirControl-Linux-x64-v0.2.4.zip                     29M ✓
SHA-256SUMS ✓ ／ build-info.txt ✓
```
**⚠️ 而它落在 `build/release/`** ✓ —— **不是我先前看的 `build/release-jpackage/`** ✗✓
（**那是我自己看错了目录 ✓，两回事** ✓）。

**⚠️ 重打之前【把工作区弄干净了** ✓**】** ✓：
**第一次起构建时我顺手改了一个文件** ✗ ⇒ **那会让产物写着「未提交: 1 个文件」** ✗
⇒ **停掉 ✓、提交 ✓、重起 ✓** —— **产物的"未提交"那一栏【必须是 0 ✓】** ✓。

### 新产物的四个数 ✓（**都在真产物上量的** ✓）

| | 值 |
|---|---|
| **出处** | **`release/0.2 @ c083ffd8`** ✓（**未提交 0 ✓**） |
| **bundle id** | **`com.aircontrol.server.mac.zhaoyu`** ✓ |
| **签名** | **`adhoc`** ✗ ／ **`TeamIdentifier=not set`** ✗（**本机没证书 ✓，已知 ✓**） |
| **体积** | **155M** ✓ |

### ⚠️ 而核的过程里【顺手发现一处** ✗**】** ✓

**plist 里那个数** ✓：
```
LSMinimumSystemVersion: 10.11 ✗
```
**⚠️ 那是 `jpackage` 的【默认值** ✗**】** ✓ —— **而**二进制上真正的数是 `11.0`** ✓**：
```
AirControl        LC_BUILD_VERSION  minos 11.0 ✓
libjli.dylib      LC_BUILD_VERSION  minos 11.0 ✓
```
**⇒ 【而发布流水线【读的正是二进制那个 ✓】** ✓（`publish-public.sh:724` ✓：
「最低系统版本：从**产物自己身上读** ✓（macOS 读 `LC_BUILD_VERSION` 的 `minos` ✓）」✓）
⇒ **`latest.json` 里那个数是【对的** ✓**】** ✓。

**⚠️ 但 plist 那个 `10.11` 【仍然是 Finder / 系统给用户看的那个数** ✗**】** ✓ ——
**10.15 的机器会以为能装 ✗、装完跑不起来 ✗**（**而 `minos 11.0` 才是真相 ✓**）。

**⚠️ 这一条【没修 ✓】** ✓ —— **理由写清楚** ✓：
**它【不挡这次发版 ✓】**（**真正决定能不能跑的是 `minos` ✓**），
**而离发版这么近【去动打包脚本，风险大于收益 ✗】** ✓。
**⇒ 记在这儿 ✓，等下一版再说 ✓**（**要修的话方向明确 ✓：打完 app 之后把 plist 那一项按 `minos` 覆写 ✓**）。

### ⚠️ 而 rc 与 `HEAD` 【差一笔** ✗**】** ✓ —— **这一笔【没进产物 ✓】**（**量过 ✓**）

**打完 rc 之后我又提交了一笔** ✓（**就是上面这个"rc 重打"的说明本身** ✓）⇒
**`build-info.txt` 写着 `c083ffd8`** ✓，**而 `release/0.2` 现在是 `91b710ae`** ✗。

**⚠️ 那"差一笔要不要紧"【不能靠"我觉得是文档"✗】** ✓ —— **量了** ✓：
```
$ git diff --name-only c083ffd8 91b710ae
docs/distribution.md                      ← 【就这一个 ✓】

$ unzip -l build/release/AirControl-Server-macOS-Apple-Silicon-v0.2.4.zip
  54 files ／ 45 个 .jar ✓、2 个 .gz ✓、1 个 .zip ✓、1 个 .dylib ✓、1 个 .bat ✓
  ⇒ 【一个 .md 都没有 ✓、docs/ 也没有 ✓】
```
**⇒ **文档不进产物** ✓ ⇒ **这份 rc 与 `HEAD` 【代码上一致 ✓】** ✓。

**⚠️ 而这条【下次别忘了** ✓**】** ✓：**`build-info.txt` 那个提交号【只会比 `HEAD` 旧、不会新** ✓ ——
**每提交一笔，它就旧一笔** ✓。**要它对齐，就得【提交完再打** ✓**】** ✓
（**而"打完之后不许再提交"这条** ✓，**和"提交前先看自己在哪条线"是同一种毛病** ✓：
**顺序错了，自检就骗人** ✓）。


---

## ✅ **v0.2.4 的 rc 【四样都验过了 ✓】**（2026-10-01 收口 ✓）

**这一版重打过一次** ✓（原因见上一节：原来那份停在 `4fe53907` ✗），
**而重打之后【不是"打过就算"✗】** ✓ —— **四样都看过了 ✓**：

| 验什么 ✓ | 怎么验的 ✓ | 结果 ✓ |
|---|---|---|
| **出处** | 读 `build/release/build-info.txt` ✓ | **`release/0.2 @ 186371fc`** ✓，**未提交 0 ✓** |
| **bundle id** | `defaults read …Info.plist CFBundleIdentifier` ✓（**在挂载的 dmg 里 ✓**） | **`com.aircontrol.server.mac.zhaoyu`** ✓ |
| **★ 新布局【真在包里 ✓】** | **打开 dmg ⇒ 去 `daemon.jar` 里翻 ✓**（见手册那一节 ✓） | **「连接信息」「终端会话」「运行日志」三个都 ✓ ＋ `AdminWindow.class` 里有 `addTab`** ✓ |
| **★ 真跑得起来 ✓** | **`AirControl.app/Contents/MacOS/AirControl --home … --ws-port …`** ✓ | **见下 ✓** |

**跑起来那次的输出** ✓（**它自己报的 ✓**）：
```
[daemon] 屏幕自检：采到的是真画面 ✓（1470×956）
[daemon] 屏幕采集预热用了 715ms ✓
[daemon] 注入自白：事件=非 null ✓；坐标=(769,650)；期望=(769,650)
[daemon] 注入自检：光标 (764,650) → 期望 (769,650) → 实测 (769,650) → **真能注入 ✓**
[daemon] 输入注入：click=true text=true
[daemon] 永久连接码：ev_d43
监听: AirControl pid=29918 *:18083
GET /update → {"version":"0.2.4","source":"gitee","apkReady":false,…}
```

**⚠️ 两个数【对得上 ✓】**：`build-info.txt` 的版本 `0.2.4` ✓ ＝ `/update` 报的 `0.2.4` ✓。

**⚠️ 顺手记一个坑** ✓（**我当场踩的 ✓**）：**清理挂载点要【先 `hdiutil detach`，再 `rm -rf`** ✓**】** ——
**反了的话那一大串 `Read-only file system` 会刷满屏** ✗（**无害 ✓，但会淹掉真正的输出 ✗**）。

### ⇒ 所以「rc 端到端验过」这句现在【是真的 ✓】

**它说的是【`release/0.2 @ 186371fc` 这一版** ✓，**而且**验到了"新布局在包里"这一层** ✓** ——
**不是"我重打过了、应该没问题"** ✗。
