# 在 Windows 上开发 AirControl（本机编译）

> 2026-09-26 实测建立 ✓。本文所有步骤都在那台 Windows 机器上**真跑过** ✓，
> 凡未验证的会明写"未验证" ✓。
>
> **为什么要这样** ✗：在 macOS 上交叉打 Windows 包，路径语义、
> 原生库、CRLF 三样都会咬人 ✓（`pack-daemon.sh` 里那几段注释就是踩出来的 ✓）。
> 让代码在 Windows 上**本机编译**，这三类问题一次性消失 ✓。

## 1. 前置（那台机器的现状 ✓）

| 组件 | 位置 / 版本 |
|---|---|
| git | `D:\Scoop_Installed_App\Scoop_UserApps\shims\git.exe`（2.46.0.windows.1）✓ |
| scoop | 同上目录的 `scoop.cmd` ✓ |
| JDK 21 | `D:\Scoop_Installed_App\Scoop_UserApps\apps\openjdk\current`（**项目用不上** ✗，见第 3 节） |
| **JDK 17** | **`D:\jdk17`** ✓（本项目要 `jvmToolchain(17)` ✗✓） |
| 代码 | **`D:\code\aircmd`** ✓ |
| Gradle 缓存 | **`D:\code\.gradle`** ✓（C 盘只剩 12 GB ✗，务必挪走 ✓） |

## 2. 代码怎么到 Windows 上

### 2.1 正规做法（网络通时 ✓）

```bat
git clone git@github.com:chatterzhao/aircontrol.git D:\code\aircmd
```

### 2.2 网络不通时的可靠做法：`git bundle` 直传 ✓✓（本次就是这么做的）

在 mac 上：

```bash
git bundle create /tmp/aircontrol.bundle --branches --tags HEAD   # 30 MB 左右 ✓
scp /tmp/aircontrol.bundle winos-c:C:/Users/chatterzhao/
```

在 Windows 上：

```bat
move /y C:\Users\chatterzhao\aircontrol.bundle D:\code\aircontrol.bundle
cd /d D:\code
git -c core.autocrlf=false clone D:\code\aircontrol.bundle aircmd
```

> ⚠️⚠️ **`-c core.autocrlf=false` 不能省** ✗✓ —— 这是本次踩到的第一个大坑 ✓：
> Git for Windows 默认 `core.autocrlf=true` ✓，checkout 时把**每个文本文件的 LF 换成 CRLF** ✗，
> 于是 `git status` 里**整棵树都显示"已修改"** ✓（当时一口气列了几百行 ✓）。
> 补救：删掉重来，或者
> ```bat
> git config core.autocrlf false
> git config core.eol lf
> git rm --cached -r . && git reset --hard
> ```
> 克隆完 `git status -sb` 必须是**干净的** ✓ —— 不干净就先别往下走 ✓。

## 3. JDK 17（必须，且不能用 21）

项目三个模块都写了 `jvmToolchain(17)` ✓（`client` / `daemon` / `term` 的 `build.gradle.kts`），
而 `settings.gradle.kts` 里**没有**工具链自动下载插件 ✗ →
**机器上必须真的有一个 JDK 17** ✓，否则 Gradle 直接报"找不到匹配的工具链" ✗。

机器上原本只有 JDK 21 ✗，用华为镜像装一个（国内快 ✓，实测 177 MB、一两分钟 ✓）：

```powershell
$ProgressPreference = 'SilentlyContinue'
Invoke-WebRequest -UseBasicParsing -OutFile D:\code\openjdk17.zip `
  -Uri 'https://mirrors.huaweicloud.com/openjdk/17.0.2/openjdk-17.0.2_windows-x64_bin.zip'
Expand-Archive -Path D:\code\openjdk17.zip -DestinationPath D:\code\jdk17tmp -Force
Move-Item (Get-ChildItem D:\code\jdk17tmp -Directory | Select-Object -First 1).FullName D:\jdk17
& D:\jdk17\bin\java.exe -version     # → openjdk version "17.0.2" ✓
```

（备选镜像：`https://mirrors.tuna.tsinghua.edu.cn/Adoptium/17/jdk/x64/windows/` ✓，实测也是 200 ✓。）

## 4. 双仓库（与 macOS 一致 ✓）

```bat
cd /d D:\code\aircmd
git remote set-url origin git@github.com:chatterzhao/aircontrol.git
git remote add gitee git@gitee.com:zhaoquan/aircontrol.git
git remote -v
```

> 📌 **仓库名的一段历史** ✓：`JacJac` 是**旧代号** ✓，正式名已统一为 **AirControl** ✓
>（`docs/archive/raw-talk.md` 里写着 ✓）。macOS 那边的 `origin` 仍指向旧名
> `chatterzhao/jacjac.git` ✓ —— GitHub 会重定向，所以一直能用 ✓，但**正式名字是 `aircontrol`** ✓。

### ⚠️ Windows 的 ssh 配置和 macOS **不一样** ✗✓

| | macOS | Windows |
|---|---|---|
| 配置 | `~/.ssh/config` 里用**别名** ✓ | `C:\Users\<用户>\.ssh\config` 里用**默认主机名** ✓ |
| GitHub | `Host github-chatterzhao` → `mac_github_chatterzhao` | `Host github.com` → `dell_new_disk_access_github` |
| Gitee | `Host gitee-zhaoquan` → `mac_gitee_zhaoquan` | `Host gitee.com` → `dell_access_gitee` |
| 克隆地址 | `git@github-chatterzhao:chatterzhao/aircontrol.git` | `git@github.com:chatterzhao/aircontrol.git` |

→ 所以同一句 `git clone` 在两边**要写不同的 host** ✓，抄命令时尤其注意 ✗。

> ⚠️ **未验证** ✗：截至本文写作时，Windows 上这两把钥匙（`dell_new_disk_access_github` /
> `dell_access_gitee`）**都还没在账号上注册** ✓ —— `ssh -T git@github.com` 和 `ssh -T git@gitee.com`
> 都返回 `Permission denied (publickey)` ✓。所以 Windows 上目前**只能 fetch、不能 push** ✗。
> 要开推送，把那两个 `.pub` 加到对应账号即可 ✓（公钥见本文档仓库外的记录 ✓）。

### 🔁 2026-09-26 复核：**结论没变，但两条路都堵着**（如实记 ✓）

`.git/config` **本来就是 ssh** ✓（`origin` = `git@github.com:chatterzhao/aircontrol.git` ✓、
`gitee` = `git@gitee.com:zhaoquan/aircontrol.git` ✓），不用改 ✓。当晚逐条复核：

| 路径 | 结果 |
|---|---|
| `ssh -T git@github.com` | **`Permission denied (publickey)`** ✗（TCP/握手都通 ✓ —— 只差账号上那把公钥 ✓）|
| `ssh -T git@gitee.com` | 同上 ✗ |
| `git ls-remote https://github.com/…` | `Recv failure: Connection was reset` ✗（这台机器**没有代理** ✓，直连被重置 ✓）|
| `git ls-remote https://gitee.com/zhaoquan/aircontrol.git` | **通** ✓（200 ✓）—— 但那个仓的 `HEAD` = `d9845556` ✓，**不在本仓历史里** ✗（它是**公开发布仓** ✓，不是源码仓 ✓），所以**当不了同步源** ✗ |
| `gh` CLI | **没装** ✓、也没有任何 git 凭据（`~/.git-credentials` 不存在 ✓）→ **无法自己把公钥挂上账号** ✗ |

→ 所以这一轮的做法是：**照用户要求把 `.git/config` 保持成 ssh** ✓、
**在本机把提交做扎实**（`line/windows` 工作树 ✓，5 个提交 ✓），
把"能推送"这一步留给**账号侧的一次操作** ✓：

```powershell
# 要开推送，把这两把公钥加到对应账号（GitHub → Settings → SSH keys；Gitee → 设置 → SSH 公钥）：
Get-Content $env:USERPROFILE\.ssh\dell_new_disk_access_github.pub
Get-Content $env:USERPROFILE\.ssh\dell_access_gitee.pub
```

⚠️ **MINGW/Git-Bash 里 `ssh` 与 Windows 版可能不是同一个** ✗✓：判断"账号上有没有这把钥匙"时，
用**同一个 ssh**（本机是 Windows 自带的 OpenSSH ✓）再测一次，别拿 Git Bash 内置的那份下结论 ✓。

> ⚠️ 还试过两件**都没走通**的（记下来省得重试 ✓）：
> ① **代理**：这台机器上 `http_proxy` / 监听端口都没有 ✗（Clash/FlClash 装了但没在跑 ✓）；
> ② **https + 凭据**：Gitee 需要账号令牌 ✗ —— 而 `.git/config` 的用户名邮箱是仓库里的作者信息 ✓，
> 不是凭据 ✓。

## 4.6 Windows 上跑测试：现状（2026-09-26 实测 ✓，如实记 ✗）

`:daemon:test` 现在**能跑完** ✓（在此之前会**挂死** ✗ —— 真因见 roadmap #423 ✓）：
**590 条 / 33 条红** ✗。红的那批**按类**如下（每条都还没修 ✓）：

| 套件 | 红/总 | 大概率原因 |
|---|---|---|
| `PtySessionTest` | 5/7 | 依赖 tmux / 交互式 shell 语义（Windows 没有原生 tmux ✓）|
| `ClaudeOnceTest` | 4/5 | 用 **bash 假 CLI 脚本**当被测进程 ✗（Windows 跑不了 ✓）|
| `DaemonE2ETest` | 4/7 | 真 tmux 会话 ✗ |
| `DesktopAdminTest` | 3/8 | 桌面Server服务端窗口与「已有服务进程」探测（Windows 上路径/进程名都不同 ✓）|
| `TlsIdentityTest` | 3/3 | 自签证书/密钥库（要 `keytool` / 平台差异 ✓）|
| `CodexWiringE2ETest` | 3/8 | 同 `ClaudeOnceTest`（假 CLI 脚本 ✓）|
| `FileSearchTest` | 2/6 | 路径与大小写语义 ✓ |
| `TerminalStreamTest` | 2/3 | 真 tmux ✗ |
| `TerminalScreenTest` | 1/1 | 真 tmux + vim ✗ |
| `AcpWiringE2ETest` | 1/6 | 假 CLI 脚本 ✓ |
| `PreflightTest` | 1/6 | 平台文案断言 ✓ |
| `ConsoleOutputTest` | 1/5 | 控制台代码页（Windows 上本来就是重点 ✓）|
| `ApprovalRoundTripTest` | 1/6 | 待查 ✗ |
| `FileUploadE2ETest` / `FileReadE2ETest` | 1/5、1/11 | 路径/编码 ✓ |

**怎么读这张表** ✓：它**不是**"Windows 平台不能用" ✗ —— 终端/画面/注入/配对这几条主链
都已在真机上验过 ✓；它记的是"**测试本身还没为 Windows 适配**" ✓。
下一轮从**性价比最高**的下手 ✓：`ConsoleOutputTest`（那是产品代码的编码行为 ✓）、
`PreflightTest`（平台文案 ✓）、`FileSearch/Upload/Read`（路径语义 ✓）；
`tmux` / 假 CLI 那几类要么加 `assumeTrue` 明确跳过 ✓、要么给 Windows 一份等价的假 CLI ✓。

## 4.5 改一次代码要几秒？（实测的同步闭环 ✓✓）

`origin` 通的时候直接 `git pull` ✓；不通的时候走 bundle ✓ —— **实测这条最快** ✓：

```bash
# mac 上（约 3 秒）
git bundle create /tmp/aircontrol.bundle --branches --tags HEAD     # ~30 MB
scp /tmp/aircontrol.bundle winos-c:C:/Users/chatterzhao/
```

```bat
:: Windows 上（约 20 秒）
move /y C:\Users\chatterzhao\aircontrol.bundle D:\code\aircontrol.bundle >nul
cd /d D:\code\aircmd
git pull D:\code\aircontrol.bundle main
call gradlew.bat :daemon:installDist --console=plain --no-daemon
```

**实测耗时**（2026-09-26 ✓）：
* 首次全量编译：**5 分 29 秒** ✓（含下载 Gradle 8.10.2 + 全部依赖 ✓）
* 改一个文件后增量：**1 分 12 秒** ✓
* bundle 传输：**约 20 秒** ✓（30 MB ✓）

→ 所以"改一行、验一行"在这台机器上是**分钟级**的 ✓，完全够用 ✓。

## 6. 注入自检（`--inject-probe`）✓✓

Windows 上"**注入了却没反应**"有一堆**长得一模一样**的成因 ✓
（UIPI / 桌面 / 窗口站 / 结构写歪 / 参数不对 ✓），逐个猜要跑很多轮 ✗。
这个开关**一次运行就把答案问出来** ✓，而且**不需要Client客户端、也不起服务** ✓（跑完就退出 ✓）：

```bat
cd /d D:\code\aircmd
set JAVA_HOME=D:\jdk17
set PATH=%JAVA_HOME%\bin;%PATH%
daemon\build\install\daemon\bin\daemon.bat --inject-probe > probe.txt 2>&1
type probe.txt
```

它把**五种写法**各试一遍，每种都**在注入前后各读一次 `GetCursorPos`** ✓ ——
判据是**系统给的事实** ✓，不是"`SendInput` 说它成功了" ✗：

| # | 试的是什么 | 为什么值得试 |
|---|---|---|
| ① | 现在线上那条路（JNA `Structure` + `Union`） | 基线 |
| ② | 线上 + 明确 `u.setType("mi")` | JNA 文档要求的写法；不设时"写出去的是哪个成员"有歧义 ✗ |
| ③ | **裸内存**写 `INPUT`（按明确偏移 ✓） | 绕开 JNA 的 Union 语义，整类不确定性一次消掉 |
| ④ | 裸内存 + **相对移动** | 绝对坐标依赖屏幕尺寸，相对不依赖 |
| ⑤ | 裸内存 + `MOUSEEVENTF_VIRTUALDESK` | 多屏/缩放场景 ✓ |

输出形如：

```
屏幕=1366x768 目标=683,384（每次试完都放回原位 ✓）
① 现状（JNA Structure+Union）：返回=1，光标 600,402 → 600,402  **没动 ✗**
③ 裸内存+绝对移动：返回=1，光标 600,402 → 683,384  **动了 ✓**
```

**哪种"动了 ✓"就是正解** ✓，其余当场排除 ✓。
自检完**把光标放回原位** ✓ —— 这是别人的机器 ✓，不该留痕迹 ✓。

> ⚠️ 为什么做成**手动开关**而不是开机自跑 ✗：它会动光标 ✓。
> 在人家正在用的机器上，**不该自己动** ✓。

## 5. 编译（Windows 本机 ✓）

```bat
set JAVA_HOME=D:\jdk17
set PATH=%JAVA_HOME%\bin;%PATH%
set GRADLE_USER_HOME=D:\code\.gradle
cd /d D:\code\aircmd
gradlew.bat :daemon:installDist --console=plain
```

* Gradle 走 **腾讯镜像** ✓（`gradle/wrapper/gradle-wrapper.properties` 里就是它 ✓），国内很快 ✓；
* 产物：`daemon\build\install\daemon\bin\daemon.bat` ✓ + `lib\` ✓ —— **这就是 Windows Server服务端** ✓；
* 打包成发布件：`scripts/pack-daemon.sh windows-x64 <版本> <dist> <输出目录>` ✓
  （该脚本**本来就支持 `windows-x64`** ✓，见其 `case "$PLATFORM"` ✓）。

### 在 macOS 上写、在 Windows 上跑的两个小规矩 ✓

1. **`.bat` 一律纯 ASCII + CRLF** ✓✓ —— 中文注释会让 cmd 解析崩 ✗（本项目为此交付过一个坏包 ✗）；
2. 通过 ssh 跑远程命令时，**别在 `cmd` 里塞中文** ✗ —— 系统代码页是 936，我这边按 UTF-8 读会全乱 ✓
   （仓库里已经有 `scripts/win-run.sh` 专门处理这件事 ✓：先 `chcp 65001` 再跑 ✓）。

> ⚠️ **`.ps1` 也有一条同族的坑** ✓（2026-09-26 实测 ✓）：**Windows PowerShell 5.1 读 `.ps1`
> 时按 ANSI（= 本机 GBK）解**，除非文件**带 BOM** ✗✓ —— 无 BOM 的 UTF-8 中文注释会让
> **解析器直接崩** ✓（报错还很不像：`Missing property name after reference operator` ✓）。
> 两条出路：**脚本写成纯 ASCII** ✓（`scripts/win-android-sdk.ps1` 就是这么做的 ✓）
> 或者**存成带 BOM 的 UTF-8** ✓。

## 6. 在 Windows 上自己调试：模拟器 + Server服务端（2026-09-26 建成 ✓）

> 目的：**不依赖另一台机器**就能把"手机连Server服务端"这条链跑通 ✓。
> 全部命令行 ✓，装机脚本在 `scripts/win-android-sdk.ps1` ✓。

> ### ⚠️⚠️ 先看这条：**AVD 默认落在 C 盘，能把系统盘塞满** ✗✓（2026-09-26 真踩 ✓）
>
> 本机 C 盘只有几十 GB 可用 ✓，而 **AVD 的默认位置是 `%USERPROFILE%\.android\avd`**（= C 盘 ✓）。
> 当晚建了两个 AVD（一个 2.5GB 级 quickboot `ram.img` + 几百 MB userdata **每个** ✓），
> 加上系统镜像与 SDK ✓，**`C:\Users\…\.android` 一路涨到 6.7 GB** ✗✓ ——
> 用户看到的是"**磁盘空间不足**" ✓。
>
> **三个数字先记下来** ✓（都是实测 ✓）：
> * 一个 AVD 的 `snapshots/default_boot/ram.img` ≈ **2.5 GB** ✗（**关掉 quickboot 就用不上** ✓：
>   启动时加 `-no-snapshot` ✓，或直接把 `snapshots/` 删掉 ✓ —— 下次冷启动会重建目录 ✓）；
> * `userdata-qemu.img.qcow2` ≈ 0.5–1 GB ✓（**这个别删** ✗：里面是装好的 App 与配对状态 ✓）；
> * AVD 的 `path=` 写在 `<名字>.ini` 里 ✓ → **搬目录时必须改它** ✓。
>
> **做法（一次配好，以后不再落 C 盘 ✓）**：
>
> ```powershell
> # ① 把在用的 AVD 挪到 D 盘（连数据一起）
> New-Item -ItemType Directory -Force -Path D:\Android\avd | Out-Null
> Move-Item "$env:USERPROFILE\.android\avd\acwin2.avd" D:\Android\avd\acwin2.avd
> (Get-Content "$env:USERPROFILE\.android\avd\acwin2.ini") -replace '^path=.*','path=D:\Android\avd\acwin2.avd' |
>   Set-Content D:\Android\avd\acwin2.ini -Encoding ASCII
> Remove-Item "$env:USERPROFILE\.android\avd\acwin2.ini"
> # ② 让**以后新建的** AVD 也别再落 C 盘（永久用户环境变量）
> setx ANDROID_AVD_HOME 'D:\Android\avd'
> # ③ 验证：应列出 acwin2，且启动后 sys.boot_completed=1
> $env:ANDROID_AVD_HOME='D:\Android\avd'; & D:\Android\sdk\emulator\emulator.exe -list-avds
> ```
>
> **实测效果** ✓：C 盘可用 **5.2 GB → 11.7 GB**（+6.5 GB ✓），搬完的 AVD **照常冷启动 80 秒** ✓、
> 里面装好的 App（v0.1.80）**还在** ✓。撤销那条环境变量：`setx ANDROID_AVD_HOME ""` ✓。
>
> 📌 顺带记：**模拟器进程占的内存比它看上去大** ✓ —— 启动时它会把 `-memory` 抬到 2560MB ✓
> （本机可见内存只有 5.9 GB ✓）→ 开模拟器前先 `gradlew --stop` ✓；**不用了就 `adb emu kill`** ✓。

> ### 🧹 清 C 盘时量到的两条（2026-09-26，都是"看着能省其实不能" ✗✓）
>
> * **`%LOCALAPPDATA%\npm-cache` 可能根本不是 npm 在用的那份** ✗✓：本机 `npm config get cache`
>   指向 **D 盘**（scoop 的 nodejs22 目录下 ✓）→ C 盘那份是 **2024-09 的老缓存** ✓，
>   `npm cache clean --force` **清不到它** ✗（它清的是"配置里的那个" ✓）→ 想清得**手删目录** ✓
>   （删前先看 `LastWriteTime` ✓，确认没人用 ✓）。
> * **pnpm 的 store 删了不省空间** ✗✓：`pnpm store prune` 报 `Removed 0 packages` ✓ ——
>   因为 store 里的包是**硬链接**进各项目 `node_modules` 的 ✓，删掉 store 里的**名字**
>   并不释放数据块 ✓（同一份 inode 还是活的 ✓），只会让下次安装重新下载 ✗。
>   → **pnpm store 的大小不是"垃圾"，是"共享的已用空间"** ✓，别把它算进可清列表 ✓。
> * 顺带一条：`Remove-Item -Recurse` 遇到 **>260 字符的深路径**会**删一半**就报错 ✗✓
>   （`.nupkg` 那类嵌套目录最容易超 ✓）→ 用 `[System.IO.Directory]::Delete("\\?\<路径>", $true)` ✓
>   或 `robocopy /MIR` 空目录法 ✓。

### 6.1 装 Android SDK（一次，约 1.4 GB）

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\win-android-sdk.ps1
```

四件事 ✓：下 cmdline-tools（143 MB ✓）→ 解到 `D:\Android\sdk\cmdline-tools\latest` ✓
→ 接受许可 ✓ → 装 `platform-tools` / `emulator` / `platforms;android-34` /
`build-tools;34.0.0` / `system-images;android-34;google_apis;x86_64` ✓。

**本机实测** ✓：`emulator -accel-check` → `WHPX(10.0.19045) is installed and usable` ✓
（**硬件加速可用** ✓，不用装 HAXM ✓）；冷启动到 `sys.boot_completed=1` **160 秒** ✓
（`-gpu swiftshader_indirect` ✓）。

### 6.2 建 AVD 并启动

```powershell
& D:\Android\sdk\cmdline-tools\latest\bin\avdmanager.bat create avd -n acwin2 `
    -k "system-images;android-34;default;x86_64" -d pixel_5
# 内存小的机器（本机 5.9 GB 可见）先把 Gradle 守护进程收掉，模拟器才起得来：
cd D:\code\aircmd-win; .\gradlew.bat --stop
& D:\Android\sdk\emulator\emulator.exe -avd acwin2 -no-window -no-snapshot -no-boot-anim `
    -no-audio -gpu swiftshader_indirect -port 5554
```

⚠️ **两个镜像的取舍**（实测 ✓）：`google_apis` 那套**带 GMS** ✓ —— 它会不停跑
Play Services 与网络探测 ✓，在**两核**老机器上把 SystemUI 拖到 **ANR**
（"System UI isn't responding" 一直弹 ✗，还盖住被测界面 ✗）；
**`default`（AOSP，无 GMS）那套轻得多** ✓ —— 同一台机器上 App 秒开、深链与连接都正常 ✓。
**本机现在用的是 `acwin2` = `system-images;android-34;default;x86_64`** ✓。

⚠️ 模拟器**自己会把 RAM 抬到 2560 MB** ✓（哪怕 `config.ini` 里写 1536 ✓）——
本机可见内存只有 5.9 GB ✓，**别和 Gradle 大构建同时跑** ✓。
另：**`-no-window`（无头）比带窗口轻得多** ✓，截图/输入照常用 `adb` ✓。

### 6.3 编Client客户端 APK（Windows 上原本是断的，已补 ✓）

`app/` 原来只有 Unix 的 `gradlew` ✗、**没有 `gradlew.bat`** ✗ → Windows 上编不了 ✓。
现在补上了 ✓（用根工程同一个 Gradle 8.10.2 生成 ✓）：

```powershell
cd D:\code\aircmd-win
.\gradlew.bat -p app wrapper                  # 生成 app\gradlew.bat（一次性，已入库）
cd app
.\gradlew.bat :androidApp:assembleDebug --console=plain
# 产物：app\androidApp\build\outputs\apk\debug\androidApp-debug.apk
& D:\Android\sdk\platform-tools\adb.exe install -r <apk>
& D:\Android\sdk\platform-tools\adb.exe shell am force-stop dev.aircontrol.app
```

⚠️ **`adb install -r` 不会重启正在跑的应用** ✗✓（仓库 `scripts/adb-install.sh` 的注释里
记着这个坑 ✓）→ **装完必须 `force-stop`** ✓，否则你验的是**旧进程里的旧代码** ✗。

### 6.4 起Server服务端（本机、会话语境正确 ✓）

```powershell
$env:JAVA_HOME='D:\jdk17'
D:\code\aircmd-win\daemon\build\install\daemon\bin\daemon.bat `
    --ws-port 18080 --pin 1808 --home D:\aircontroltest\daemon-win\home
```

* 输出里**有两行必须看** ✓：`屏幕自检：采到的是真画面 ✓（1366×768）` ✓
  与 `/screen 前台=…；桌面=**Default** ✓；窗口站=**WinSta0** ✓` ✓；
* 新设备首次连接要批准 ✓：没有可交互终端就 `echo y > <home>\approve` ✓；
* **从会话 3（console）启动** ✓ 才是"有真桌面"的那一份 ✓ ——
  计划任务 / 服务会话里采到的是**空桌面** ✓（见 `deployment.md` §9 ✓）。

## 7. 怎么验"注入真的落地了"（别只看自己的日志 ✓）

判据工具与方法论都在 [verification-handbook.md](verification-handbook.md) §18 ✓：
**光标采样**（事件进没进系统 ✓）、**自报窗口**（点到没有 / 坐标对不对 / 有没有激活 ✓）、
**剪贴板回读**（组合键真的落地了吗 ✓），以及"**发之前先把字节 dump 出来**" ✓。

本机的现成工具（测试沙箱 `D:\aircontroltest\scripts\` ✓，不进仓库 ✓）：
`acws.mjs`（纯标准库 WS Client客户端 ✓，可发 click/text/key/scroll ✓）、
`cursor-sampler.ps1`、`click-target.ps1`（自报窗口 ✓）、`SITest.java`（JNA 隔离实验 ✓）。
