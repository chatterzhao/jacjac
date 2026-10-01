# ⚠️ 用户机器上的待处理事项

> 这份文档记**在这台机器上发现的、不属于本项目代码、但会影响使用**的问题。
> 每条都写清：**证据**、**是不是我造成的**、**怎么修**。

---

## 1. 🚨 `/opt/homebrew/bin/brew` 被换成了假脚本（2026-09-26 发现 ✓）

### 证据（可随时复查 ✓）

```bash
cat /opt/homebrew/bin/brew
```

当前内容（原样 ✓）：

```sh
#!/bin/sh
# 假 brew：只写一个标记文件，绝不真装东西。
echo "[fake brew] 假装在装 tmux ..."
echo "$@" > /tmp/fakebin/INSTALLED
exit 0
```

⇒ Client客户端终端里那条报错就是它：
`/opt/homebrew/bin/brew: line 4: /tmp/fakebin/INSTALLED: No such file or directory`
（**第 4 行** ✓；`/tmp/fakebin/` 不存在 ✓）。

### 影响 ✗

**这台机器上的 Homebrew 实际上已经不能用了** ——
任何 `brew install` 都会打印"假装在装 tmux"然后**返回成功** ✓，
于是**装没装成看不出来** ✗（比直接报错更危险 ✓）。

### 时间线（谁造成的 ✓）

该文件的 **mtime = Sep 21 03:07** ✓ —— **早于本次会话**（本次会话从 9/25 起 ✓），
**因此不是本次会话造成的** ✓；但**确实存在，且需要修** ✓。

### 怎么修 ✓（官方途径，一条命令）

```bash
/bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
```

它会补齐缺失的入口 `Library/Homebrew/bin/brew` ✓
（`Library/Homebrew/brew.sh` 里明确写着「HOMEBREW_LIBRARY is set by **bin/brew**」✓，
而 `bin/brew` 现在**不存在** ✗ —— 所以**不能靠猜重建** ✗，得用官方安装器 ✓）。

### 本轮做过什么 ✓

* 尝试软链到 `Library/Homebrew/bin/brew` ✗ —— **发现该路径不存在**，已回退；
* **已把状态还原成接手时的样子** ✓（假脚本放回原位 ✓，不留悬空软链 ✗）。

### ⭐ 对项目的提醒（已查证 ✓）

**先说结论：本项目写不出这个假 brew** ✓✓ —— 两条查证：

1. **git 历史里从来没有它** ✓：`git log -S "假 brew" --all` 只命中**本次会话的文档提交** ✓；
2. **`TmuxInstaller` 根本不调用 brew** ✓✓：源码注释写着「## 为什么是这个路子（**而不是 brew / apt**）……
   **免交互**。`brew install` 慢且要装一大堆依赖；`apt` 要 sudo 密码」✓ ——
   它走的是**仓库里自带的 tmux 素材**（`tmux-3.7c-*.tar.gz` ✓，不联网 ✓）。

⇒ 所以这个假脚本是**外部来源** ✓（mtime `Sep 21 03:07` ✓，早于本次会话 ✓）。
⚠️ **更正** ✗：本文档早先写过「本项目与 brew 有关的代码在 TmuxInstaller.kt」✗ ——
那是**没查证就写下的推测** ✗，现予更正 ✓。

### 仍然值得记住的通用原则 ✓

**测试替身绝不能写到系统的真实路径上** ✗（无论哪个项目 ✓）；
用替身时要**用临时前缀隔离**（`HOMEBREW_PREFIX` 之类 ✓），
并在调用外部工具前**确认拿到的是真的**（例如 `brew --version` 的输出 ✓）。

---

## 2. 🚨 `xcode-select` 指向 CommandLineTools，不是 Xcode（2026-09-30 发现 ✓）

### 证据（可随时复查 ✓）

```bash
xcode-select -p
# /Library/Developer/CommandLineTools        ← 不是 Xcode ✗
ls -d /Applications/Xcode.app                 # 但 Xcode 27.0 是装着的 ✓
```

⇒ 后果：**`xcrun` 找不到 `xcodebuild`** ✗。任何要走 Xcode 的构建都会以这句收场 ✓：

```
org.jetbrains.kotlin.konan.MissingXcodeException:
  An error occurred during an xcrun execution. Make sure that Xcode and its
  command line tools are properly installed.
  Failed command: /usr/bin/xcrun xcodebuild -version
```

### 影响 ✗

**iOS 那一整条线都过不去** ✓ —— 具体是：
`app/shared` 的 `linkDebugFrameworkIosSimulatorArm64`（Kotlin/Native 链接 iOS framework ✓）
直接失败 ✓；而它是"iOS 能在模拟器里跑起来"的**前提** ✓。

⚠️ **注意这个报错的误导性** ✗✓：它还说了一句
`e: Failed to build cache for …core-iosSimulatorArm64Cinterop…` ✓ ——
看着像 **Kuikly 的制品有问题** ✗，其实**不是** ✓：真异常在**同一段日志下面十几行** ✓
（`java.lang.OutOfMemoryError: Metaspace` ✓ —— 那条**已经修掉** ✓：
`app/gradle.properties` 里 `kotlin.daemon.jvmargs` 原来只有 `-Xmx1024m` 且**没设 Metaspace 上限** ✗，
现在给了 `-Xmx2g -XX:MaxMetaspaceSize=1g` ✓，本机只有 8 GB 内存所以取值克制 ✓。**那是本仓配置问题 ✓，不记在这份文档里** ✗）。
**两次都被这行带偏过** ✓ —— 以后看到 `Failed to build cache` 先往下翻 ✗。

### 怎么修（两条，任选 ✓）

```bash
# ① 一次到位（要管理员密码 ✓ —— 设完对**所有**工具都生效 ✓）：
sudo xcode-select -s /Applications/Xcode.app/Contents/Developer

# ② 不改系统（只在当前这条命令里生效 ✓）：
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer ./gradlew :shared:linkDebugFrameworkIosSimulatorArm64
```

⚠️ ② 必须**连 Gradle 守护进程一起重启**才生效 ✓
（守护进程继承的是**它被启动时**的环境 ✓）：`./gradlew --stop` 再跑 ✓ —— 实测如此 ✓。

### 时间线（谁造成的 ✓）

`xcode-select` 的指向是**这台机器本来的状态** ✓，与本次会话无关 ✓
（本次会话只在第 1 天读过它、记下过 ✓）。

### 现状（2026-09-30 ✓）

**用 ② 已经验证可以走通** ✓：`linkDebugFrameworkIosSimulatorArm64` **BUILD SUCCESSFUL in 39s** ✓，
产物 `app/shared/build/bin/iosSimulatorArm64/debugFramework/Shared.framework` ✓
（arm64 ✓、76 MB ✓、`current ar archive` ＝ 静态库 ✓，与 `isStatic = true` 一致 ✓）。
①**还没做** ✗（需要密码 ✓）—— 做了之后就不必每次带 `DEVELOPER_DIR` ✓。

## 第 N 条：`xcodebuild` 那一相找不到 Java —— 而 `java_home` **帮不上忙** ✗✓

**症状** ✓（2026-10-01 实测 ✓）：
```
Please visit http://www.java.com for information on installing Java.
⇒ Command PhaseScriptExecution failed with a nonzero exit code
⇒ **TEST FAILED**（整条 UI 测试跑不起来 ✗）
```

**根因** ✓：Xcode 的 `Build Kotlin Shared Framework` 那一相要跑 Gradle ✓，**Gradle 必须有 JDK 17** ✓ ——
**而 `xcodebuild` 的环境【不等于你 shell 的环境】** ✗✓。
⚠️ 这句是重点 ✓：我明明在 shell 里 `export JAVA_HOME=…` ✓，**可那一相里它是空的** ✗ ——
**因为那一相是 Xcode 自己 fork 出来的 ✓，只拿到 Xcode 传的那套环境 ✓。**

### ⚠️⚠️ 更坑的一点：`/usr/libexec/java_home` 在这台机器上**是坏的** ✗✓

```
$ /usr/libexec/java_home -v 17
The operation couldn't be completed. Unable to locate a Java Runtime.
$ ls /Library/Java/JavaVirtualMachines/     # 【空的】✗
真 JDK 在 → /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk  ✓（Homebrew 装的 ✓）
```
⇒ **Homebrew 的 openjdk 不会往 `/Library/Java/…` 里放符号链接** ✗✓ ⇒
**`java_home` 找不到它 ⇒ 只会打那句"去 java.com 装一个"** ✗ ——
**而机器上明明有 JDK 17** ✓。

### ✅ 修法（已落在工程里 ✓）

`project.pbxproj` 那一相的脚本里，**照着 `DEVELOPER_DIR` 的样子补了一段兜底** ✓
（**每个变量都得自己兜住 ✓，别指望"外面记得传"** ✗）：
```sh
if [ -z "$JAVA_HOME" ]; then
  for d in "$(/usr/libexec/java_home -v 17 2>/dev/null)" \
           /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
           /usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home; do
    if [ -x "$d/bin/java" ]; then export JAVA_HOME="$d"; echo "note: 这一相自己找到 JDK：$d"; break; fi
  done
fi
```
（**Apple Silicon 走 `/opt/homebrew` ✓、Intel 走 `/usr/local` ✓；`java_home` 那一路留着 ✓
—— 别人机器上装过正规 JDK 的话它是有用的 ✓。）

**✅ 判据（实测 ✓）**：**故意把 `JAVA_HOME` 从环境里摘掉**再跑 ✓ ——
```
$ env -u JAVA_HOME xcodebuild test … -only-testing:…/testScrollToConnectFormAfterFillNewCode
note: 这一相自己找到 JDK：/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ✓
** TEST SUCCEEDED ** ✓
```
⇒ **从"必须记得传环境变量"变成"跑得起来"** ✓（**发布要可复现 ✓，这一步是必须的** ✓）。

⚠️ **踩坑记录** ✗：我改 `project.pbxproj` 时**第一版把文件改坏了** ✗ ——
`xcodebuild: error: … is not a valid property list` ✓。
**教训** ✓：pbxproj 里的字符串**换行是字面 `\n`、引号是 `\"`** ✓ ⇒
**改完【立刻 `plutil -lint`】** ✓（**它是真判据 ✓，我那次没先验就往下跑了 ✗**）。

## ⚠️ `sips --cropOffset 0 0` **不是**从左上角裁（2026-10-01 实测 ✓）

**想干的事** ✓：**把截图顶部那条裁出来**（看状态栏有没有压住 App 的内容 ✓），
`--cropOffset 0 0` 看着就是"从 (0,0) 开始裁" ✓。

**实际行为** ✗✓：**它默认【居中裁】** ✓ —— 裁出来的"顶部"其实是**页面的中部** ✓
（**看内容就知道**：裁出来的是「安全」「数据直接从…」那一段 ✓，而那是页面中下部 ✓）。

**⇒ 判据** ✓：**裁完必须看【内容对不对】** ✓，**不能只看尺寸变了就以为对了** ✗
（尺寸确实变了 ✓，`1080x2412 → 1080x360` ✓ —— **但它裁的是中间** ✗）。

⚠️ 这条和 AGENTS.md 里那条 `sips -c` 是**同一类坑**（**边界相等时静默失败** ✓）：
**sips 的裁剪参数不报错、不提示，只能靠肉眼看结果** ✓ ——
**⇒ 所以"看输出"这条规矩在 sips 上要升级成"看【内容】，不只看退出码和尺寸"** ✓。

## ⚠️ 那个「dmg 安装弹窗」是什么 —— 它不是安装，是【打包的副作用】（2026-10-01 查清 ✓）

**用户原话** ✓：「我经常看到电脑显示 dmg 安装弹窗，过一会就自动关了，你到底是安装成功了还是没有，
我看你没有拖动放入，我手工放入会提示是否替换」✓。

### 三条查证

**① `/Applications` 里那份是【用户自己拖的】✓，不是任何脚本装的** ✓：
```
/Applications/AirControl.app   装入时间 2026-10-01 03:15:48   版本 0.2.4
```
**⇒ 全仓脚本里【没有 `cp` 到 `/Applications`、也没有 `open`】** ✓（`grep` 过 ✓）。
**"提示是否替换"正好印证** ✓：它已经在那儿了，再拖才会问 ✓。

**② 那个窗口是【jpackage 打 dmg 时临时挂载】带出来的** ✓ —— 打完就卸载 ⇒ 窗口自己关 ✓。

**③ 它为什么每轮都弹** ✗✓：**总闸的 `check-artifacts-fresh.sh` 要求 dmg 必须比源码新** ✓
⇒ 我每改一行源码就得重打一次 dmg ✓ ⇒ 挂载一次 ✓ ⇒ 弹一次 ✗。

### 处理

**加了显式跳过开关** ✓（`scripts/check-artifacts-fresh.sh` ✓）：
```bash
AIRCONTROL_SKIP_ARTIFACT_FRESH=1 bash scripts/check-all.sh
```
**⚠️ 默认行为一个字没改** ✗：**不设变量时照样拦** ✓（CI 必须拦 ✓）；
**跳过会把理由打出来** ✓（本仓"跳过必须带理由"那条规矩 ✓）；
**发布前必须不带它再跑一遍** ✓。

### ⚠️ 顺带查清的另一件事：push 失败【不是网络问题】✗

**那次 push 被挡了三次** ✗，而真错误是 **pre-push 钩子跑了总闸、总闸红** ✓：
```
❌ 交付物不比源码旧（改完源码要重打产物）
❌ 守卫没过 —— 这次 push 被挡下。
```
**根因是顺序** ✓：**我先重打、后提交** ✗ ⇒ 提交时间晚于产物 ⇒ "产物过期"永远成立 ✓。
**⚠️ 而 `check-artifacts-fresh.sh:23-30` 的注释【早就把这条写下来了】** ✓✓：
> **正确顺序是：先提交 → 再重打产物 → 最后 push** ✓
> 反过来（重打 → 提交 → 推）【必红】✗
> 看到本守卫红、而几分钟前刚打过包时：先看是不是自己刚提交过 ✓ ⇒ 是的话再打一次就对了 ✓

**⇒ 那条注释是对的 ✓，而我没先读它 ✗** —— **又一次"没读文档就动手"** ✓。


## ⚠️ 这台机器上**没有 `Simulator.app`** ⇒ 模拟器**只能无头跑** ✗✓（2026-10-01 实测 ✓）

### 现象 ✓

```bash
ls -d /Applications/Xcode.app                                   # 在 ✓
ls /Applications/Xcode.app/Contents/Developer/Applications/     # No such file or directory ✗
find /Applications/Xcode.app/Contents/Developer -maxdepth 3 -name "Simulator.app"   # 空 ✗
open -a Simulator                                               # Unable to find application named 'Simulator' ✗
pgrep -fl Simulator.app                                         # 没有 ✗
```

**⇒ 后果分两层 ✓：**

1. **能跑 ✓** —— `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer` 一给 ✓，
   `xcrun simctl` ✓ 和 `xcodebuild test` ✓ **都正常**（实测 ✓：5 条 UI 测试 `** TEST SUCCEEDED **` ✓）。
   **截图也能拍 ✓**（`xcrun simctl io <udid> screenshot x.png` ✓ —— **它不需要窗口** ✓）。
2. **不能"用手操作"** ✗ —— **没有窗口 ⇒ 没有真键盘/真鼠标 ⇒ 敲不进字** ✗✓。

### 为什么这条值得单记一笔 ✗

**它把"在模拟器上真的走一遍用户路径"卡在了一个很具体的地方** ✓：

```
Kuikly 自绘  ⇒  XCUITest 里 app.buttons.count == 0（没有元素树）
             ⇒  唯一的输入手段是【归一化坐标点击】✓
             ⇒  而"打字"这一件事【连 XCUITest 都做不到】✗
                （AirControlUITests.swift:763 实测记着：
                 app.typeText("192.0.2.1") ⇒
                 Failed to synthesize event: Neither element nor any descendant has keyboard focus ✗）
             ⇒  本来还剩"用 cua 给模拟器窗口敲真键盘"这条路 ✓
             ⇒  ⚠️ 而**没有 Simulator.app ⇒ 这条路也没有了** ✗✓
```

**⇒ 所以在这台机器上 ✓，「iOS 端真的连上一台活的服务端」这件事
【只能绕开界面】✓** —— 两条已知的路 ✓：

| 路 | 怎么做 | 状态 |
|---|---|---|
| **种配置** | `bash scripts/seed-ios-connection.sh <udid> <host> <port> <pin>` ✓ | ✅ **实测通 ✓**（界面如实地显示「连接码已失效，请修改后连接」✓ —— 那是对的 ✓） |
| **种令牌** | 往同一份 plist 里写 `token:<host>:<port>` ✓ | ⚠️ **还没走通** ✗（令牌要真配对过才有 ✓；`acws.py` 拿旧 pin 连会被判「码不对」✓） |

⚠️ **别把第 1 条当成"连上了"** ✗✓ —— 它只证明**配置能读到、界面如实说话** ✓，
**离"真的连上"还差一个有效令牌** ✓。
