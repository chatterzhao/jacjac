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
这个开关**一次运行就把答案问出来** ✓，而且**不需要客户端、也不起服务** ✓（跑完就退出 ✓）：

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
* 产物：`daemon\build\install\daemon\bin\daemon.bat` ✓ + `lib\` ✓ —— **这就是 Windows 服务端** ✓；
* 打包成发布件：`scripts/pack-daemon.sh windows-x64 <版本> <dist> <输出目录>` ✓
  （该脚本**本来就支持 `windows-x64`** ✓，见其 `case "$PLATFORM"` ✓）。

### 在 macOS 上写、在 Windows 上跑的两个小规矩 ✓

1. **`.bat` 一律纯 ASCII + CRLF** ✓✓ —— 中文注释会让 cmd 解析崩 ✗（本项目为此交付过一个坏包 ✗）；
2. 通过 ssh 跑远程命令时，**别在 `cmd` 里塞中文** ✗ —— 系统代码页是 936，我这边按 UTF-8 读会全乱 ✓
   （仓库里已经有 `scripts/win-run.sh` 专门处理这件事 ✓：先 `chcp 65001` 再跑 ✓）。
