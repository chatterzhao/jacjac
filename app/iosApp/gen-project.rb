# -*- coding: utf-8 -*-
#
# **用代码生成 Xcode 工程** ✓✓（而不是手写 project.pbxproj ✗）。
#
# 为什么：pbxproj 是那种"改错一个括号、Xcode 直接说工程坏了、还不告诉你哪儿坏"的格式 ✗。
# 这台机器上恰好有 `xcodeproj` 这个 gem ✓（当初装 CocoaPods 时落下的 ✓）——
# 它是 CocoaPods 的底座 ✓，生成出来的就是**真工程** ✓。
#
# ⚠️ 这个脚本是**幂等**的 ✓（每次先删掉旧工程再生成 ✓）——
# 工程配置改了要**改这个脚本** ✗，别去 Xcode 里点 ✓（点了下次一跑就没了 ✓）。
require 'xcodeproj'
# ⚠️ **必须显式 require** ✗✓（2026-09-30 踩到 ✓）：`FileUtils` 不是自动加载的 ✓，
# 而下面的 `FileUtils.rm_rf` 只在"工程已存在"时才会执行到 ✓ ——
# 于是**第一次生成成功、第二次静默失败** ✗✗（报的是 NameError ✓，但我当时 grep 把输出滤掉了 ✗，
# 结果"改了配置却怎么都不生效" ✓ —— 白查了一轮 ✓）。
require 'fileutils'

APP_NAME   = 'iosApp'
BUNDLE_ID  = 'com.aircontrol.client.ios.zhaoyu'   # ← 目标要求的那个 id ✓
TEAM_FREE  = true                                  # 没签名证书也能在模拟器上跑 ✓
# ⚠️ **15.0 是 Xcode 27 的下限** ✗✓（2026-09-30 实测 ✓）：原来照样板写 14.1 ✓，
#    构建直接报 "the range of supported deployment target versions is 15.0 to 27.0.x" ✗。
#    Kuikly 渲染器自己声明的是 iOS 12+ ✓，所以 15.0 没有不够用的问题 ✓ ——
#    真要支持更老的系统，得换一台旧 Xcode ✗（这台只有 27 ✓）。
IOS_MIN    = '15.0'
SWIFT_VER  = '5.0'
KUIKLY_URL = 'https://github.com/Tencent-TDS/KuiklyUI'
KUIKLY_VER = '2.26.0'      # ⚠️ ≥2.26.0 才修掉「SPM 接入 release 构建编译错误」✓

root = File.dirname(File.expand_path(__FILE__))
proj_path = File.join(root, "#{APP_NAME}.xcodeproj")
FileUtils.rm_rf(proj_path) if File.exist?(proj_path)

project = Xcodeproj::Project.new(proj_path)
target  = project.new_target(:application, APP_NAME, :ios, IOS_MIN)

# ── 源码 ✓ ────────────────────────────────────────────────────────────────
# ⚠️ ObjC 那几个（KuiklyRenderViewController / FDFullscreenPopGesture）**必须一起编进来** ✗✓ ——
# Swift 那边靠桥接头引用它们 ✓。
group = project.main_group.new_group(APP_NAME, APP_NAME)
# ⚠️ **AirTerminal / AirScreen 必须编进来** ✗✓（2026-09-30 加 ✓）：
# Kuikly 是**按类名反射**找原生视图的 ✓（`KRClassFromString(viewName)` ✓），
# 少一个页面就崩在 `创建View组件失败 ViewName:… 找不到对应View实现` ✓。
#
# ⚠️ **`AirNotifyModule.m` 同理** ✗✓（2026-10-01 加 ✓）：
# Kuikly 在 iOS 上**按类名动态创建自定义 Module** ✓ ⇒
# **少编一个文件，那条能力就【静默消失** ✗**】**（不是报错 ✓）——
# 老的自创桥就是这么丢掉一整年的 ✓（见 `docs/architecture.md` ✓）。
%w[iOSApp.swift ContentView.swift KuiklyRenderViewPage.swift ImagePickHost.swift UploadHost.swift ScanHost.swift
   KuiklyRenderViewController.m
   AirTerminal.m AirScreen.m KotlinBytes.m AirNotifyModule.m AirClipboardModule.m].each do |f|
  target.add_file_references([group.new_reference(f)])
end
fd = group.new_group('FDFullscreenPopGesture', 'FDFullscreenPopGesture')
target.add_file_references(
  %w[UINavigationController+FDFullscreenPopGesture.m].map { |f| fd.new_reference(f) }
)

# ── 应用图标资源 ✓（2026-09-30 加）────────────────────────────────────────
# ⚠️ 必须进 **Resources 构建阶段** ✗✓ —— 只 new_reference 的话文件在工程里"看得见" ✓，
#    但**不会被打进 app** ✓ ⇒ 图标是空的 ✓（这种"看得见却没生效"最容易骗过自己 ✓）。
# 判据是产物里得有 `Assets.car` ✓、且构建后的 Info.plist 里有 `CFBundleIcons` ✓。
# ⚠️ 要用**主 group** ✓（它的路径已经是 `iosApp/` ✓）—— 我第一版用了 `fd`（那个
#    `FDFullscreenPopGesture` 子 group ✗）⇒ 路径被拼成
#    `iosApp/FDFullscreenPopGesture/iosApp/Assets.xcassets` ✗ ⇒ 构建报
#    "None of the input catalogs contained a matching … named AppIcon" ✓（实测撞到 ✓）。
assets_ref = group.new_reference('Assets.xcassets')
target.resources_build_phase.add_file_reference(assets_ref)

# ── 构建设置 ✓ ────────────────────────────────────────────────────────────
target.build_configurations.each do |c|
  bs = c.build_settings
  bs['PRODUCT_BUNDLE_IDENTIFIER'] = BUNDLE_ID
  bs['SWIFT_VERSION']             = SWIFT_VER
  # ⚠️ 上面那个 `@import OpenKuiklyIOSRender` 要它才成立 ✓（现在 Xcode 默认就开 ✓，写出来是防回归 ✓）
  bs['CLANG_ENABLE_MODULES']      = 'YES'
  bs['IPHONEOS_DEPLOYMENT_TARGET'] = IOS_MIN
  bs['INFOPLIST_FILE']            = "#{APP_NAME}/Info.plist"
  bs['SWIFT_OBJC_BRIDGING_HEADER'] = "#{APP_NAME}-Bridging-Header.h"
  bs['TARGETED_DEVICE_FAMILY']    = '1,2'
  bs['CODE_SIGNING_ALLOWED']      = 'NO' if TEAM_FREE   # 模拟器不需要签名 ✓
  # ⚠️ 这条是给 KMP 的 framework 指路 ✓（见下面那个构建阶段 ✓）：
  #    `embedAndSignAppleFrameworkForXcode` 会把 Shared.framework 放到这个目录 ✓。
  bs['FRAMEWORK_SEARCH_PATHS']    = ['$(inherited)',
                                     '$(SRCROOT)/../shared/build/xcode-frameworks/$(CONFIGURATION)/$(SDK_NAME)']
  # ⚠️⚠️ **`-ObjC` 不能少** ✗✓✓（2026-09-30 查了一整轮才挖到 ✓ —— 这是 iOS 起不来的真因 ✓）
  #
  # 现场 ✓：入口类 `SharedKuiklyCoreEntry` **在 Shared.framework 里有** ✓，
  # 但 `nm -gU iosApp.app/iosApp.debug.dylib | grep SharedKuiklyCoreEntry` **什么都没有** ✗✓
  # ⇒ 它**没被链进 app** ✓。
  #
  # 为什么会这样 ✓：Kotlin/Native 产出的是**静态**框架 ✓，而 ObjC 的类只有在
  # **被显式引用**时才会被链接器拉进来 ✓ —— 而入口类**恰恰没有任何代码引用它** ✗✓：
  # Kuikly 是在运行时用 `NSClassFromString(@"SharedKuiklyCoreEntry")` 现找的 ✓
  #（见 `KuiklyRenderFrameworkContextHandler.m` 的 `entryClassWithFrameworkName:` ✓）——
  # **链接器看不到这个引用** ✓ ⇒ 判定它是死代码 ⇒ 丢掉 ✓。
  # ⇒ 运行时 `NSClassFromString` 拿到 **nil** ⇒ `[nil respondsToSelector:…]` 恒为 **NO**
  # ⇒ 断言炸掉 ⇒ 报的是那句**极具误导性**的话 ✓：
  #     `entry未实现该方法，请check下entry文件`
  #   —— 它让人以为"类找到了但方法没实现" ✗✓，实际是"**类根本没在二进制里**" ✓。
  #
  # ⇒ `-ObjC` 的作用就是告诉链接器"**把静态库里所有 ObjC 类和分类都拉进来**" ✓✓
  #   （这是静态库 + 运行时反射这个组合的标准解药 ✓）。
  bs['OTHER_LDFLAGS']             = ['$(inherited)', '-ObjC', '-framework', 'Shared']
  # 应用图标（2026-09-30 加 ✓）——
  # ⚠️ **发布必须有它** ✗✓：App Store 提交时没有图标**直接拒** ✓；
  #    而且图标**不能带透明通道** ✗（"Invalid App Store Icon … can't be transparent" ✓）——
  #    我们从 macOS 的 `.icns` 取的那张**本来是带透明的** ✓（macOS 图标有圆角透明 ✓），
  #    已用 JPEG 往返压平 ✓（见 `iosApp/Assets.xcassets/AppIcon.appiconset/` 里的注释 ✓）。
  bs['ASSETCATALOG_COMPILER_APPICON_NAME'] = 'AppIcon'
  # ⚠️ 桥接头在 `iosApp/` 的**上一级** ✓，而它 `#import "KuiklyRenderViewController.h"` ✓，
  #    那个文件在 `iosApp/` 里 ✓ ⇒ 不把 `iosApp/` 加进搜索路径就找不到 ✗✓（实测撞到 ✓）。
  #    ObjC 的 `#import "..."` 是**先在当前文件所在目录找、再按搜索路径找** ✓，
  #    所以跨目录引用必须靠这一条 ✓。
  bs['HEADER_SEARCH_PATHS']       = ['$(inherited)', '$(SRCROOT)/iosApp',
                                     # ⚠️ 这一层是**子目录里的头被同目录的 .m 引用** ✗✓：
                                     #    `KuiklyRenderViewController.m` 要 `#import
                                     #    "UINavigationController+FDFullscreenPopGesture.h"` ✓，
                                     #    而那个头在 `iosApp/FDFullscreenPopGesture/` 下 ✓ ——
                                     #    不指这一条就报 file not found ✓（实测撞到 ✓）。
                                     '$(SRCROOT)/iosApp/FDFullscreenPopGesture',
                                     # ⚠️⚠️ **这一条是 SPM 与 CocoaPods 的关键差异** ✗✓（2026-09-30 实测 ✓）：
                                     #    Kuikly 的 `Package.swift` 用的是 `publicHeadersPath: "include"` ✓，
                                     #    于是 Xcode 给它生成的是一张 **umbrella modulemap** ✓：
                                     #        module OpenKuiklyIOSRender { umbrella "…/core-render-ios/include" }
                                     #    ——**根本不存在** `OpenKuiklyIOSRender/` 这个目录 ✗✓，
                                     #    而 `KuiklyRenderViewController.m` 里写的是
                                     #        #import <OpenKuiklyIOSRender/KuiklyRenderViewControllerBaseDelegator.h>
                                     #    这种 `<模块/头>` 写法**要靠 modulemap 才解析得了** ✓
                                     #    （CocoaPods 会把这些头摆成 `Pods/Headers/Public/OpenKuiklyIOSRender/…` ✓，
                                     #      所以样板工程照原样就能编 ✓ —— 换到 SPM 就得自己指这一条 ✗）。
                                     '$(OBJROOT)/GeneratedModuleMaps-$(PLATFORM_NAME)']
end

# ── KMP：在 Xcode 构建里调 Gradle ✓✓（这是官方接法 ✓）──────────────────────
phase = target.new_shell_script_build_phase('Build Kotlin Shared Framework')
phase.shell_script = <<~SH
  set -e
  # ⚠️ **必须显式给 DEVELOPER_DIR** ✗✓：这台机器的 `xcode-select -p` 指向
  #    CommandLineTools 而不是 Xcode ✓（见 docs/user-machine-issues.md 第 2 条 ✓），
  #    Kotlin/Native 找不到 xcodebuild 会报 MissingXcodeException ✓。
  export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"
  cd "$SRCROOT/.."
  ./gradlew :shared:embedAndSignAppleFrameworkForXcode
SH
# 脚本阶段必须排在编译之前 ✓
target.build_phases.unshift(target.build_phases.delete(phase))

# ── SPM：Kuikly 的 iOS 渲染器 ✓✓（**不用 CocoaPods** ✓）────────────────────
pkg = project.new(Xcodeproj::Project::Object::XCRemoteSwiftPackageReference)
pkg.repositoryURL = KUIKLY_URL
pkg.requirement   = { 'kind' => 'exactVersion', 'version' => KUIKLY_VER }
project.root_object.package_references << pkg

prod = project.new(Xcodeproj::Project::Object::XCSwiftPackageProductDependency)
prod.product_name = 'OpenKuiklyIOSRender'
prod.package = pkg
target.package_product_dependencies << prod
# ⚠️ SPM 的产品**不能**走 `add_file_reference` ✗✓（那个属性只管 PBXFileReference ✓，
#    xcodeproj 会直接抛类型检查错误 ✓ —— 实测撞到了 ✓）。
#    正确姿势是造一个 `PBXBuildFile` 挂到 `product_ref` 上 ✓（Xcode 自己也是这么存的 ✓）。
bf = project.new(Xcodeproj::Project::Object::PBXBuildFile)
bf.product_ref = prod
target.frameworks_build_phase.files << bf

# ── UI 测试目标 ✓✓（2026-09-30 加 ✓）────────────────────────────────────────
#
# ⚠️ **为什么要有它** ✗✓：这台机器上**没有 `Simulator.app`** ✗（Xcode 27 里没有，
#   `DeviceHub` 也不出窗口 ✓ —— 实测 `window count = 0` ✓），
#   所以"用鼠标点一下模拟器"这条路**不存在** ✗ —— 而那正是验收 iOS Client客户端缺的一环 ✓
#  （连接要人点「重新连接」✓、系统确认要人点「打开」✓）。
#   **XCUITest 是代码点屏** ✓✓：它在模拟器**内部**发触摸事件 ✓，不需要窗口 ✓。
#
# ⚠️ 界面是 **Kuikly 自绘**的 ✗ ⇒ 元素树里没有 UIButton/UILabel ✓，
#   测试里**只能按归一化坐标点** ✓（`coordinate(withNormalizedOffset:)` ✓）。
#
# ⚠️ 加完**必须重跑这个生成器** ✗✓（pbxproj 是生成物 ✓，手改下次就没了 ✓）：
#     ruby gen-project.rb
uitest_name = "#{APP_NAME}UITests"
uitest = project.new_target(:ui_test_bundle, uitest_name, :ios, IOS_MIN)
uitest_group = project.main_group.new_group(uitest_name, uitest_name)
uitest.add_file_references([uitest_group.new_reference('AirControlUITests.swift')])
uitest.add_dependency(target)
uitest.build_configurations.each do |c|
  bs = c.build_settings
  bs['TEST_TARGET_NAME'] = APP_NAME          # 被测的那个 app ✓
  bs['PRODUCT_BUNDLE_IDENTIFIER'] = "#{BUNDLE_ID}.uitests"
  bs['SWIFT_VERSION'] = '5.0'
  bs['CODE_SIGNING_ALLOWED'] = 'NO'          # 没账号也能跑 ✓（模拟器不需要签名 ✓）
  bs['CODE_SIGNING_REQUIRED'] = 'NO'
end

# ⚠️ **必须给它建 scheme** ✗✓（2026-09-30 踩到 ✓）：`new_target` 只建**目标** ✓，
#   而 `xcodebuild test -scheme …` 要的是 **scheme** ✓ —— 实测只建目标时
#   `xcodebuild -list` 里只有 `iosApp` 一个 scheme ✗，测试**跑不起来** ✓。
uitest_scheme = Xcodeproj::XCScheme.new
uitest_scheme.add_build_target(uitest)
uitest_scheme.test_action.add_testable(
  Xcodeproj::XCScheme::TestAction::TestableReference.new(uitest)
)
uitest_scheme.save_as(proj_path, uitest_name, true)

project.save
puts "✓ 生成 #{proj_path}"
puts "  bundle id = #{BUNDLE_ID}"
puts "  SPM 依赖  = #{KUIKLY_URL} @ #{KUIKLY_VER}（OpenKuiklyIOSRender）"
