# `app/iosApp` —— iOS 客户端宿主

**状态（2026-09-30）**：**还没跑起来** ✗ —— 卡在最后一步（见下面"当前卡点" ✓）。
已经过了的关都有实测判据 ✓，别把这份文档当成"能跑了" ✗。

## 怎么生成工程

```bash
cd app/iosApp
ruby gen-project.rb                 # 用 xcodeproj gem 生成 iosApp.xcodeproj
```

⚠️ **工程是生成出来的，不是手改的** ✗✓：
要改配置就改 `gen-project.rb` ✓ —— 在 Xcode 里点出来的改动**下次一跑就没了** ✗。
（为什么用生成的：`project.pbxproj` 那种格式"改错一个括号就整个工程打不开、还不说哪儿错" ✗，
而这台机器上恰好有 `xcodeproj` gem ✓ —— 它是 CocoaPods 的底座 ✓。）

## 怎么构建

```bash
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer   # ⚠️ 见下
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
xcodebuild -project iosApp.xcodeproj -scheme iosApp \
  -destination 'generic/platform=iOS Simulator' -configuration Debug build
```

⚠️ **`DEVELOPER_DIR` 必须给** ✗✓：这台机器的 `xcode-select -p` 指向 CommandLineTools ✗
（见 `docs/user-machine-issues.md` 第 2 条 ✓）。工程里的那个构建阶段**自己也 export 了一遍** ✓，
所以 Xcode 图形界面里点构建时不用你操心 ✓；但**命令行**跑的时候最好也带上 ✓。

## 已经过的关（都有判据 ✓）

| # | 事 | 判据 |
|---|---|---|
| 1 | shared 产出 iOS framework | `:shared:linkDebugFrameworkIosSimulatorArm64` BUILD SUCCESSFUL ✓；产物 `Shared.framework`（arm64 / 76 MB / 静态库 ✓） |
| 2 | Kuikly 走 SPM 拉得到 | `xcodebuild -list` 输出 `OpenKuiklyIOSRender: … @ 2.26.0` ✓（**不用 CocoaPods** ✓） |
| 3 | 工程能被 Xcode 解析 | `xcodebuild -list` 列出 target `iosApp` ✓ |
| 4 | 桥接头找得到 ObjC 类 | `HEADER_SEARCH_PATHS` 指了 `$(SRCROOT)/iosApp` ✓ |
| 5 | `FDFullscreenPopGesture` 找得到 | 同上，多指了一条子目录 ✓ |
| 6 | 部署目标合法 | 14.1 → **15.0** ✓（Xcode 27 的下限是 15.0 ✓） |
| 7 | Kuikly 的模块被编出来了 | `DerivedData/…/OpenKuiklyIOSRender.build` ＋ `.modulemap` ＋ `.o` 都在 ✓ |

## 当前卡点（**下一轮从这儿接着做** ✗）

```
iosApp/KuiklyRenderViewController.m:13:9:
  error: 'OpenKuiklyIOSRender/KuiklyRenderViewControllerBaseDelegator.h' file not found
```

**根因（已查清 ✓）**：`Package.swift` 用的是 `publicHeadersPath: "include"` ✓，
于是 Xcode 生成的是**一张 umbrella modulemap** ✓：

```
module OpenKuiklyIOSRender { umbrella "…/KuiklyUI/core-render-ios/include" }
```

**根本不存在** `OpenKuiklyIOSRender/` 这个目录 ✗ ——
而文件里写的是 `#import <OpenKuiklyIOSRender/某某.h>` ✓，
这种 `<模块/头>` 写法**在模块外是按路径解析的** ✗ ⇒ 必然找不到 ✓。

**为什么样板工程没这问题** ✓：它走 CocoaPods ✓，而 CocoaPods 会把那些头**摆成一个真目录**
（`Pods/Headers/Public/OpenKuiklyIOSRender/…` ✓）⇒ 按路径直接就找到了 ✓。
**换成 SPM 就得自己解决这一层** ✗ —— 这就是"SPM 接 Kuikly"与官方 CocoaPods 文档之间那道**没人写出来的沟** ✓。

**试过但不够的**（省得下一轮重复 ✗）：
· 把 modulemap 所在目录加进 `HEADER_SEARCH_PATHS` ✓ —— **路径确实进去了**（日志里 `-I …/GeneratedModuleMaps-iphonesimulator` ✓），但**仍然不够** ✗（那写法就是按路径找 ✗）；
· 在文件头上加 `@import OpenKuiklyIOSRender;` ✓ —— **它自己成功了** ✓，但**没能让下面那两行解析** ✗。

**下一轮的正解（大概率 ✓）**：把那两行 `#import <OpenKuiklyIOSRender/某某.h>` 改成
`#import "某某.h"` ✓，再把 **umbrella 那个 include 目录**加进 `HEADER_SEARCH_PATHS` ✓
—— 文件**物理上就在那儿** ✓（`core-render-ios/include/KuiklyRenderViewControllerBaseDelegator.h` ✓ 实查过 ✓）。
⚠️ **难点在这儿** ✗：那个目录在 `DerivedData/…/SourcePackages/checkouts/` 下 ✓，
**路径不稳定** ✗ ⇒ 得找一个能引用的变量（`xcodebuild -showBuildSettings` 里翻 ✓），
或者干脆把那几个头 **vendor 进本仓** ✓（只有两个头，但可能连带更多 ✗ —— 要先看清引用链 ✓）。
