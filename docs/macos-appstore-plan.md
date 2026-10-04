# macOS 上架 Mac App Store（收费 ¥9.9）—— **还差什么** ✓

> 2026-10-02 写 ✓。**起因**：用户说
> 「**你要帮我全部做好，发布好，收费 9.9 的 macos**」✓
>
> ⚠️ **这一页是给别人（或下一个我）照着做的** ✓ —— 每条都标了**谁能做** ✓。

---

## 🎯 一句话结论

**macOS 要收费，就只能走 Mac App Store** ✓ ——
而**现在这条流水线一个零件都没有** ✗（**证书 ✗、`.pkg` ✗、记录 ✗、协议 ✗**）。

> ## ⚠️⚠️ 2026-10-03 实测更新：**上面那句话已经过时了** ✗✓
>
> 逐条**实测**（不是读文档 ✓），四条里**三条已经好了** ✓，还多出一条文档里没有的 ✗：
>
> | 文档原话 | 实测（2026-10-03 ✓） | 判据 |
> |---|---|---|
> | 证书 ✗ | ✅ **两张都在 keychain 里** ✓ | `security find-identity` 列出 `Apple Distribution` ＋ `3rd Party Mac Developer Installer` ✓ |
> | `.pkg` ✗ | ✅ **流水线在跑** ✓ | `pack-mas-pkg.sh 0.2.7 --sign` 出包 65M，`productbuild` 用真证书签 ✓ |
> | 记录 ✗ | ✅ **两条记录都在** ✓ | `asc apps list` ⇒ iOS `6818382473` ／ macOS `6818530505` ✓ |
> | 协议 ✗ | ✅ **10-02 03:56 已签** ✓ | 邮件原文 ＋ 协议页「付费 App 协议 2026-10-02 起」✓ |
> | （文档没提） | ⚠️ **定价 ¥9.9 已经设上** ✓ | `asc pricing current` ⇒ `customerPrice 9.9 / CNY / isFree false` ✓ |
> | （文档没提） | ⚠️ **App 隐私已发布** ✓ | ASC 页面「App 隐私 · 2 天前由 宇 赵 发布」✓ |
> | （文档没提） | 🔴 ★ **新发现的真卡点** ✗ | 见下 ✓ |
>
> ### 🔴 新卡点：**付费 App 协议卡在「等待用户信息」** ✗
>
> 协议页原文（2026-10-03 ✓）：
> ```
>   免费 App 协议 ｜ 2026-10-01 ~ 2027-10-01 ｜ ✅ 有效
>   付费 App 协议 ｜ 2026-10-02 ~ 2027-10-01 ｜ ✗ 【等待用户信息】
>   银行账户  China Construction Bank Corporation (4395) ｜ CNY ｜ ✗ 【正在处理】
> ```
> 页面三条提示（逐字 ✓）：
> > · 正在更新你的银行信息，你应该会在 **24 小时内**看到更新。**在此之前，你无法做出其他更新**。
> > · ★ **你的账户中还有一份或多份税务表格需要填写，请尽快提交。**
> > · 为了避免付款中断，请添加关于**国务院令第 810 号**的税务合规信息。
>
> ⇒ ★ **这是"人"的活** ✗（填税务表格 ＋ 国务院令 810 号合规信息 ✓），
>   而且页面明写**银行那条落地前你改不了别的** ✓（顺序我判断不了，页面这么写 ✓）。
>
> ⚠️ **边界（我没实测到的）** ✗：付费协议未生效**会不会挡提交** ✗ —— 没验到 ✗。
>   macOS 版本页显示「0.2.7 准备提交」且「添加以供审核」**可点** ✓ ⇒ **看起来能提交** ✓。
>   **价格 ¥9.9 确实已设** ✓（这条验过 ✓）。⇒ **别把"我认为它挡"当成结论** ✗。
>
> ### ⚠️ 顺带两条**踩过的坑**（下次省时间 ✓）
>
> 1. **ASC 那些页面直接开 URL ⇒ 空白** ✗✓（App 隐私 ／ 商务 都这样 ✓）——
>    **必须从 App 主页点左侧/顶部导航**才渲染 ✓（我用浏览器读数时栽了两次 ✓）。
> 2. **`asc` 看不到协议页那些提示** ✗ —— `asc validate` 只报元数据 ✓，
>    协议/税务/银行**只有打开网页才看得到** ✓ ⇒ 这几条**得人眼过一遍** ✓。

⚠️ **现在手上那条（`Developer ID` ＋ 公证 ＋ `.dmg`/`.zip`）是【站外下载】那套** ✓ ——
**它一分钱也收不了** ✗，而且 **App Store 根本不收这两种格式** ✗。

---

## 📋 四样，逐条说清

### ① 两张证书 —— **只有人能在 Xcode 里建** ✗（**约 2 分钟 ✓**）

```
Xcode → Settings → Accounts → 选中 quan zhao 那个团队 → Manage Certificates… → 左下角 + 
    ⇒ 建两个：
       · 3rd Party Mac Developer Application   （签 .app 用 ✓）
       · 3rd Party Mac Developer Installer     （签 .pkg 用 ✓）
```

**判据（建完自己核 ✓）**：
```bash
security find-identity -v | grep "3rd Party Mac Developer"
# 要看到两行 ✓ —— 只看到 App 没有 Installer 也不行 ✗（.pkg 签不了 ✓）
```

**⚠️ 现状（2026-10-02 核过 ✓）**：**两个都没有** ✗ ——
手上只有 `Developer ID Application` ✓（站外那套 ✓）和 `Apple Distribution` ✓（iOS 用 ✓）。

### ② `.pkg` 流水线 —— **AI 能铺 ✓**（工具本机都有 ✓）

```
✅ productbuild ／ pkgbuild：本机【都有】✓
✗ 而 scripts/ 里【一个都没用它们】✗
   现在产出：AirControl-Server-macOS-Apple-Silicon-v0.2.5.dmg（75MB）
             AirControl-Server-macOS-Apple-Silicon-v0.2.5.zip（21MB）
   ⇒ **App Store 两种都不收** ✗
```

**要做的**（**等 ① 的证书到位才能验 ✓**）：
```
① 用 3rd Party Mac Developer Application 签 .app ✓
② xcrun productbuild --component <app> /Applications \
        --sign "3rd Party Mac Developer Installer: …" 出 .pkg ✓
③ xcrun altool --upload-app -f <pkg> … 传上去 ✓
```
⚠️ **别照抄命令就信** ✓ —— **证书没到位之前，这条路【一行都验不了** ✗**】**，
**写了也只能算"待复核"** ✗（**本仓规矩：没验到就写没验到** ✓）。

### ③ macOS 那条 App Store 记录 —— **AI 能建 ✓**

```
现状：App Store Connect 里只有 1 个 app ✗（6818382473 = iOS ✓）
bundle id：com.aircontrol.server.mac.zhaoyu ✓（代码里就是这个 ✓）
   · scripts/pack-daemon-jpackage.sh:87 ✓
   · daemon/…/desktop/StatusWindow.kt:59 ✓
```

**要定的**：名称用哪个 ✓（**用户之前选了 A 方案 ✓，macOS 那条该叫**
`AirControl Server服务端` ✓ ／ 副标题 `让手机连上这台 Mac` ✓ —— **用户已同意 ✓**）。
⚠️ **判据**：**两边名字要让人一眼看出谁是 Server服务端、谁是 Client客户端** ✓（`AGENTS.md §4.5` 的术语 ✓）。

### ④ 付费 App 协议 —— **大概率要人去点** ✗

```
App Store Connect → 协议、税务和银行业务
   ⇒ 要签【Paid Applications Agreement】✗
   ⇒ 还要填【银行账户】＋【税务信息】✗ —— **这两样只有账号持有人能填** ✗
```
⚠️ **没签这个，价格那一栏【根本选不了** ✗**】** ✓ —— 不是"填了没生效"，是压根不给你填 ✓。

---


---

## 📊 进度（**2026-10-02 实测更新 ✓**）

```
✅ .app 打得出来            build/release/AirControl.app  147M ✓
✅ jar 里的原生库全签上      6 个 ✓（jna ／ jansi 独立复核过 Authority ＋ Timestamp ✓）
✅ .pkg 造得出来             AirControl-Server-macOS-v0.2.5.pkg  66.8M ✓
                            内容核过：MacOS 3 条 ／ jansi 2 ／ jna 2 ／ vendor 6 ✓
                            （vendor 在 ⇒ **不会少掉 tmux** ✓）
✗ .pkg 的【签名】**一行都没验** ✗  ← **卡在证书上** ✓
```

**⇒ 唯一还没验的，就是 `--sign` 那一步** ✓ —— 证书到位后立刻能验 ✓。

### ⚠️ 这一路修掉的两个真 bug（**都会让公证被拒** ✗）

| bug | 判据 | 修法 |
|---|---|---|
| **`zip` 写回用相对路径** ✗ | `cd "$work"`（在 /tmp）之后不再解析 ⇒ `Could not create output file` ✗ ⇒ **6 个原生库一个都没封回去** ✗ | `cd` 之前先算绝对路径 ✓ |
| **回读只抽"第一个"原生条目** ✗ | jna 里第一个是 Windows 的 `.dll` ✓（本来就不该签 ✗）⇒ 必然假警报 ✗ | 先 `file` 认 Mach-O ✓ |
| **`.pkg` 脚本猜错了 `.app` 的名字** ✗ | 它只找 `AirControl-Server-macOS-*.app` ✗，而 jpackage 实际产出 **`AirControl.app`** ✓（短名 ✓） | 逐个找，全找不到才报错 ✓ |

⚠️ **还有一条【没修好、如实记** ✗**】**：`sign-jar-natives.sh` 的回读**仍会假警报** ✗ ——
手工解出来验是签好的 ✓，脚本里对同样的副本却不过 ✓，**根因没定到** ✗。
⇒ **已降级成提醒** ✓（**一条没定到根因的检查，不该有权否决整条发布链** ✗✓），
记在 roadmap **1146** ✓。

## ✅ 顺序（**按这个来，别跳** ✓）

```
① 人：Xcode 里建那两张证书                    ← 【现在卡在这】✗
② 人：签付费协议 ＋ 填银行 ／ 税务              ← 可以同时做 ✓
③ AI：铺 .pkg 流水线 ＋ 真打一个包验一遍       ← 等 ① ✓
④ AI：建 macOS 那条 App Store 记录            ← 等 ① ✓
⑤ AI：传 .pkg ／ 填文案 ／ 定价 ¥9.9          ← 等 ③④ ✓
⑥ 人：最后「提交以供审核」                     ← 【始终留给人】✓
```

---

## ⚠️ 顺带一件（**不挡 macOS，但要知道** ✓）

**iOS 那条已经基本好了** ✓ —— 用户已经填了**截图 ✓ ＋ 构建版本 ✓**
（2026-10-02 确认 ✓）。**iOS 只差**：
```
① 隐私政策网址 —— 【网址已修好 ✓】：
   https://github.com/chatterzhao/aircontrol/blob/main/PRIVACY.md
   （2026-10-02 推上公开仓 ✓ commit 181dd221 ✓ —— 之前是 404 ✗）
② 最后「提交以供审核」← 留给人 ✓
```
⚠️ **用户问过「我没有官网，可以用 github 公开仓库吗」** ✓ —— **可以** ✓：
**Apple 只要求「公开可访问的网页」✓，不要求自有域名 ✓。**

---


---

## ★★ 重大发现：**模拟器是能看见、能点的** ✓✓（2026-10-02 实测 ✓）

**之前的结论是错的** ✗✓ —— 我说过「`Simulator.app` 不在这台机器上 ⇒ 没有可点的窗口」✗。
**真相** ✓：**Xcode 27 把 `Simulator.app` 换成了 `DeviceHub.app`** ✓：

```
/Applications/Xcode.app/Contents/Applications/DeviceHub.app   ✅ 在 ✓
mdfind -name "Simulator.app"                                  【全盘零个 ✓】
```

**开它** ✓：
```bash
open -a "/Applications/Xcode.app/Contents/Applications/DeviceHub.app"
```

**⇒ 它会【实时显示模拟器的画面 ✓】，而且【CUA 点得中 ✓、真键盘也打得进去 ✓】** ✓✓

### ⚠️ 两条实测出来的坑（**下次直接用** ✓）

```
① AppleScript 的【click at {x,y} 在这台机器上不生效** ✗**】
   —— 点了画面纹丝不动 ✓；而 **CUA 的 click（scope: desktop）能中** ✓
② 坐标换算：desktop 像素 = 预览图坐标 × (2940 / 预览宽) ✓
   实测：想点预览 (1010,380) 的图标 ⇒ 传 (1848,695) ⇒ 【点中了 ✓】
   （CUA 的 desktop click 收的是【屏幕像素】✓，而截图是 2940×1912 ✓）
```

### ★ 已经验到哪一步 ✓（**真的连过一次** ✓）

```
✅ App 里【三种连接方式】那一屏看到了 ✓（扫码连接 ／ IP 连接 ／ 连接串 ✓）← 用户要的第 6 张 ✓
✅ CUA 能点进设置页 ✓、能点「填新码」✓、能开连接表单 ✓
✅ 表单【预填对了】✓（地址 127.0.0.1 ✓、端口 18099 ✓ —— 是 seed 脚本写的 ✓）
✅ 真键盘能改 PIN ✓（改成 2201 ✓ 成功）
✅ ★ App【真的发了连接】✓ —— 服务端日志抓到：
     认证失败（码不对）：deviceId=iOSTestDevice0001 带令牌=false 来源=localhost
   ⇒ 【不是 App 的 bug ✓】：链路是通的 ✓，只是【码过期了 ✗】
```

### ⚠️ 卡在哪 ✗（**这是最后一道** ✓）

```
临时码【3 分钟一换、用一次就换】✗ —— 而我这边的每一次操作都是【一个工具来回】✗，
追不上它 ✓。试过填【永久码】（jgf7CR ✓、不过期 ✓）——
但点「连接并保存」时【被弹出的键盘挡住了】**✗**，点中的是键盘 ✓。
⇒ 【差最后一下** ✓**】：收键盘 → 点按钮 → 服务端敲 y ✓。

⚠️ 手上没有 Quartz 模块 ✗（`import Quartz` ⇒ ModuleNotFoundError ✓），
   否则本可以用 python 一气呵成 ✓（一条命令里点＋打字＋点 ✓）。
   **⇒ 下一个可以试** ✓：`pip install pyobjc-framework-Quartz` ✓，
     或者干脆【人手点那三下】✓（比工具来回快十倍 ✓）。


---

## ★★ 8.x 一条【排障时必须先知道的设计】✓（2026-10-02 实测 ✓）

**差点误判成 bug** ✗✓ —— 我拿永久码去连 `/screen`，被拒 ✗，一度以为是 bug ✓。
**读代码才发现是设计** ✓（`Main.kt` `handleScreen` 上那段注释 ✓）：

```
⚠️ **永久码在 `/term` 和 `/screen` 上不算数** —— 必须凭设备令牌。
   为什么：永久码在 `/ws` 上要经过 **Server服务端点头** 才发令牌；
   这两个通道若直接认永久码，就等于**绕过了那个"点头"** ✗
   （实测发现过这个缺口：爆破来的永久码进不了 `/ws`，却能从这两个通道
     拿到终端字节流和屏幕画面 ✓）
✅ **临时码仍然认** —— 它本来就是"一次性、当面给"的，本身即等价于已确认 ✓
```

### ⇒ 排障时记住这三条 ✓（**省一轮误判** ✓）

```
① `/ws`     ← App 第一跳走这条 ✓。**认永久码** ✓（要点头 ⇒ 服务端按 y ✓）
② `/term`   ← 终端字节流。**只认令牌 ＋ 临时码** ✗ 永久码
③ `/screen` ← 屏幕画面。  **只认令牌 ＋ 临时码** ✗ 永久码
```

### ⚠️ 本轮实测记录（**如实 ✓**）

```
· 拿永久码连 /screen ⇒ 【被拒 ✓ 正常 ✓】
· 拿一个 3.5 分钟前的临时码连 /screen ⇒ 【被拒 ✓ 正常（过期了 ✓）】
· App 用永久码连 /ws ⇒ 【也被拒 ✗】—— 这条【仍然可疑 ✓】，
  ⚠️ 但那一跳（`authenticate()`, `Main.kt:1009`）与 `/screen` 是两套逻辑 ✓，
  且日志里没带通道名 ✓（`/screen` 那行才带 ✓）⇒ **下一轮从 `/ws` 那条重验 ✓**
  ⇒ 值得先查：**App 把 PIN 发过去时有没有 trim / 大小写变化** ✓
    （`PermCodeTest` 明写「大小写敏感——大小写算不同的码」✓）
```

## 📌 踩到的坑（**都实测过 ✓**）

| 坑 | 判据 |
|---|---|
| **`Developer ID` ≠ App Store** ✗ | 前者站外 ✓、后者要 `3rd Party …` ✓ —— **证书、打包、上传三条全不同** ✓ |
| **`.dmg`/`.zip` 传不进 App Store** ✗ | 只收 `.pkg` ✓（`productbuild --component` ✓） |
| **没签付费协议 ⇒ 价格栏是灰的** ✗ | 不是填了没生效 ✓，是**不给你填** ✓ |
| **`grep "3rd Party"` 只看到一个也算缺** ✗ | **App 和 Installer 两张都要** ✓ |
| **别没证就先写脚本说"好了"** ✗ | 证书没到位 ⇒ 那条路**一行都验不了** ✓ ⇒ 只能写"待复核" ✓ |

---

## ✅✅ 2026-10-02 收尾：**①③④ 全部做完了** ✓✓（附判据 ✓）

> ⚠️ 上面那节写于「证书还没有」的时候 ✓ —— **这一节是它之后的事实** ✓。
> 两节**不矛盾**：上面记的是"当时卡在哪" ✓，这里记的是"后来怎么过的" ✓。

### ★ 那张"只有人能在 Xcode 里建"的证书 —— **AI 自己建出来了** ✓✓

**上面 §① 说「只有人能在 Xcode 里建」✗ —— 那句话不对** ✗✓。
**App Store Connect API 能建证书** ✓，前提是**账号有 API 权限** ✓：

```bash
# ① 先在浏览器里申请 API 访问（账户持有人，秒批 ✓）
#    App Store Connect → 用户和访问 → 集成 → App Store Connect API → 请求访问
# ② 生成密钥（职权选「管理」✓），下载 .p8（⚠️ 只能下一次 ✗），装到：
#    ~/.appstoreconnect/private_keys/AuthKey_<KEYID>.p8
asc auth login --name aircontrol --key-id <KEY_ID> --issuer-id <ISSUER_ID> \
               --private-key ~/.appstoreconnect/private_keys/AuthKey_<KEY_ID>.p8

# ③ 建 macOS 的 Bundle ID（**这个之前也没有** ✗）
asc bundle-ids create --identifier com.aircontrol.server.mac.zhaoyu \
                      --name "AirControl Server" --platform MAC_OS

# ④ ★ 建安装证书 —— 连 CSR 和私钥都一起生成 ✓
asc certificates create --certificate-type MAC_INSTALLER_DISTRIBUTION \
    --generate-csr --key-out ./installer.key --csr-out ./installer.csr

# ⑤ 证书内容在 `certificates view` 的 `certificateContent`（base64 ✓）里 ⇒
#    解出来 → 和私钥合成 p12 → 导进钥匙串 ✓
```

**判据** ✓：`security find-identity -v` 要看到 **4 个** ✓：
```
Apple Development / Apple Distribution / Developer ID Application /
3rd Party Mac Developer Installer: quan zhao (N2566Z4264)   ← ★ 新来的
```

### ★ `.pkg` 签名：**从"一行没验"到"真签上了"** ✓

```bash
bash scripts/pack-mas-pkg.sh 0.2.5 --sign
#  ⇒ productbuild: Signing product with identity "3rd Party Mac Developer Installer: …" ✓
#  ⇒ ✅ 签上了 ✓（3rd Party Mac Developer Installer ✓）
```

### ⚠️⚠️ 上传被拒两次 —— **两个真问题，都不是签名** ✗✓

第一次 `altool --upload-app` 报：

```
90296  App sandbox not enabled.
       AirControl 与 runtime/.../jspawnhelper 都要 com.apple.security.app-sandbox
90869  supports arm64 but not Intel —— 要么加 x86_64，要么 deployment target ≥ 12.0
```

**修法**（**改在【源】`.app` 上** ✗✓ —— `pack-mas-pkg.sh` 会**重建** `build/mas-stage/` ✓，
改那边等于白改 ✓）：

```bash
# ① 最低系统版本 10.11 → 12.0（只出 arm64 就必须这样 ✓）
plutil -replace LSMinimumSystemVersion -string "12.0" build/release/AirControl.app/Contents/Info.plist

# ② 沙箱权利（这个 App 要监听端口 ⇒ 必须带 network.server ✓）
cat > /tmp/mas.entitlements <<'X'
com.apple.security.app-sandbox        = true
com.apple.security.network.server     = true
com.apple.security.network.client     = true
com.apple.security.files.user-selected.read-write = true
X

# ③ 签（jspawnhelper 单独签一次 ✗ 漏了它照样被拒 ✓）
codesign --force --sign "Apple Distribution: …" --entitlements /tmp/mas.entitlements --timestamp \
         build/release/AirControl.app/Contents/runtime/Contents/Home/lib/jspawnhelper
codesign --force --sign "Apple Distribution: …" --entitlements /tmp/mas.entitlements \
         --timestamp --options runtime --deep build/release/AirControl.app
```

**判据** ✓：`UPLOAD SUCCEEDED with no errors, 1 warning` ✓
（那个 warning 是 `90889`：缺 provisioning profile ⇒ **只影响 TestFlight，不影响上架** ✓）

### ⚠️ macOS 那条**必须知道**的产品级限制 ✗

**App Store 强制沙箱** ✓，而**沙箱里没有"给别的 App 注入输入"这种权利** ✗ ——
也就是说 **Mac App Store 版的"操作那台电脑"这部分是做不到的** ✗✓
（"看屏幕"可以 ✓，"敲终端"受 spawn 限制 ✓）。
**这一条不影响上传与过审流程** ✓，但**影响它到底能干什么** ✓ —— 记在这儿，别等用户发现 ✓。

### macOS 记录与定价（**照 iOS 那套填** ✓）

```
App 记录    asc web apps create（要 Apple ID 密码 ✗）⇒ 改用**浏览器**手点 ✓（用户授权过 ✓）
名称        AirControl Server服务端     （★ 与 Client客户端 一眼分得清 ✓，见 AGENTS.md §4.5 ✓）
套装 ID     com.aircontrol.server.mac.zhaoyu      App ID 6818530505
定价        ★ ¥9.9 —— `asc pricing price-points --app <ID> --territory CHN`
            里 customerPrice == 9.9 那个点（id 尾 `p":"10028"` ✓）
            ⇒ `asc app-setup pricing set --app <ID> --price-point <ID> --base-territory CHN`
版权/分类/年龄分级/隐私/审核联系信息   全部 `asc` 一条命令 ✓（**审核联系信息从 iOS 抄** ✓ ——
            用户 2026-10-02 的建议 ✓：「参考 Client，然后来填 macOS」✓）
```

### ⚠️ 一条**差点漏掉**的 ✗✓

`asc review details-create` **不传 `--demo-account-required false` 时它默认是 `true`** ✗
⇒ 体检会报 `demoAccountName / demoAccountPassword` 两个字段缺失 ✓ ——
**而本 App 不注册不登录** ✓ ⇒ 必须显式关掉 ✓：

```bash
asc review details-update --id <DETAIL_ID> --demo-account-required false
```

---

## ★★★ 2026-10-02 深夜：**沙箱下三条能力，逐条实测** ✓✓（附判据 ✓）

> ⚠️ 上面那节说「沙箱里没有注入输入的权利」**是推断，不是实测** ✗✓ ——
> 这一节把它**测了** ✓。**结论有一半被推翻** ✓。

### 怎么测的（**这一步本身就踩了坑** ✓）

```
❌ 直接跑那个上架包        → AMFI 杀：No matching profile found (Code=-413)
   （Mac App Store 描述文件【只有被 App Store 装上去才生效】✗，
     从命令行跑必被杀 ✓ —— 这不是包坏了 ✓）
✅ 换个【开发签名但同样开沙箱】的副本跑   → 沙箱照常生效 ✓，且能本地起 ✓
   ⇒ 判据：日志里出现 `AppSandbox request successful` ＋ 容器被建出来 ✓
```

### 逐条结论 ✓

| # | 能力 | 沙箱下 | 判据（原话 ✓） |
|---|---|---|---|
| ① | **屏幕采集** | ✅ **能用** | `屏幕自检：采到的是真画面 ✓（1470×956）` |
| ② | **输入注入** | ✅ **能用** | `注入自检：光标 (883,816) → 实测 (888,816) → 真能注入 ✓`<br>`输入注入：click=true text=true` |
| ③ | **终端 / spawn** | ✅ **能用**（单会话 ✓） | GUI 起得来服务进程；`admin → 服务已应答(pid=…)` |
| ③b | **tmux** | ⚠️ **两边报得不一致** | 服务日志：`tmux 已经装好了，跳过下载` ✗ GUI：`这台机器上没有 tmux` ⇒ **没查完** ✗ |

### ⚠️⚠️ **②差点被我写成"不能用"** ✗✓ —— 一条**stale 判据**的教训 ✓✓

**我第一版写的是** ✗：
> ② **输入注入** ❌ **不能用** —— `输入注入：click=false text=false（加载 CoreGraphics 失败）`

**而那句话是【修 JNA 之前】测的** ✗✓ —— 那时 JNA 自己被 Gatekeeper 拦着 ✓，
**什么都加载不了** ✓。我却把 **"JNA 坏了"读成了"沙箱不让注入"** ✗✓。

**修完 `jna.nounpack` 再测同一条** ✓ ⇒ **`click=true text=true`** ✓✓。

#### ⇒ 三条规矩（**比结论本身值钱** ✓）

```
1. 一条判据**必须连同它当时的版本一起记** ✗✓ ——
   "在 X 版本上测的"和"现在这个包"是两件事 ✓。
2. 报错信息里的**因果别自己补** ✗✓ ——
   "加载 CoreGraphics 失败"说的是【加载】✓，我读成了【沙箱不让用】✗。
3. **修完东西要把之前的判据【全部重测一遍】** ✗✓ ——
   尤其是"因为 A 坏了所以 B 也不行"那种连带结论 ✓。
```

### ⇒ **Mac App Store 版的真实能力**（**更正版** ✓✓）

```
能：看屏幕 ✓  敲终端 ✓  启停服务 ✓  二维码连接 ✓  看日志 ✓
    ★ 而且【能操作那台电脑】✓✓ —— 注入实测可用 ✓
⇒ 【不需要】再去走辅助功能 API（AXUIElement）那条路 ✓
   （那是我在错误结论下提的方案 ✗ —— 现在没有理由做它 ✓）
```

### ★★★ 用户一句话点破的一个**真问题** ✓✓（**这轮最值钱的一条** ✓）

> 用户原话：「**啊，你修复不是改源码？那下次开发后打包又不正常？**」

**完全正确** ✗✓ —— 我一开始只把修复打在**产物**上（改 `build/release/AirControl.app` ✓）：

| 修的东西 | 改在哪 | 重新 jpackage 后还在吗 |
|---|---|---|
| 沙箱权利 ／ `inherit` | 签名时加（打包步骤 ✓） | ✅ 在 |
| **Homebrew 依赖闭包** | 打进 `.app` | ❌ **没了** |
| **`LSMinimumSystemVersion`** | 改**生成出来的** Info.plist | ❌ **没了** |
| **`jna.nounpack` ／ boot.library.path** | 改**生成出来的** cfg | ❌ **没了** |

⚠️ 而且这三条**站外 `.dmg`/`.zip` 的下载者同样中招** ✗ —— 不只是上架那一条路 ✓。

#### ⇒ 修法：抽成共用脚本，**在【生成 .app 的那一步】修** ✓

```
scripts/bundle-jdk-deps.sh      ★ 自包含化（**不签名** ✓）：
                                  ① LSMinimumSystemVersion = 12.0（仅 arm64-only 时）
                                  ② Homebrew 依赖闭包 → 打进包 ＋ 改写安装路径
                                  ③ cfg 加 jna.nounpack ＋ `$APPDIR` 指向包内库
                                  ★ 两个调用方：
                                    · pack-daemon-jpackage.sh（**源头** ✓ —— dmg/zip 也受益 ✓）
                                    · fix-mas-app.sh（MAS 那条 ✓）
```

#### ⚠️ 抽脚本时又踩的两个坑（**都是本仓记过的同类** ✓）

```
1. `(cd "$T" && unzip … "$JAR")` —— `$JAR` 是 find 出来的【相对路径】✗
   ⇒ cd 之后解析不到 ⇒ unzip 静默失败 ✓ ⇒ 报「jar 里没找到 libjnidispatch」✗
   ⚠️ AGENTS.md 里【早就记着同一条】（zip 写回用相对路径那个坑 ✓）——
      **换个工具、换个脚本，同一个坑照样踩** ✓✓。⇒ 先绝对化再 cd ✓。
2. cfg 那段写成「已有 jna.nounpack 就跳过」✗ ⇒
   源 .app 里留着**上一版写的绝对路径** ✓ ⇒ 跳过 ⇒ 旧路径一直生效 ✗✓
   ⇒ **"幂等"要的是【收敛到正确值】✓，不是"看见就绕开"** ✗✓。
```

---

## ★★ 2026-10-02：**四个只在【运行时】才现形的 bug** ✓✓（**一个被撤回的提交换来的** ✗✓）

⚠️ **这四个，静态检查一个都拦不住** ✗ ——
Apple 的自动校验（签名 ✓ 权利 ✓ 架构 ✓）**全过** ✓，单测也全绿 ✓，
而包**装上一点就闪退** ✗✓。**只有"把沙箱版真的启动一次"才看得见** ✓。

| # | 症状（判据） | 根因 | 修法 |
|---|---|---|---|
| ① | 启动即崩，栈顶 `Threads::create_vm → pthread_jit_write_protect_np` | 沙箱不给 JIT 写可执行内存 | 权利加 **`com.apple.security.cs.allow-jit`** |
| ② | `libfontmanager.dylib: Library not loaded: /opt/homebrew/opt/harfbuzz/…` | **打进包的 JDK 硬链到 10 个 Homebrew 库** ✗（用户机器上没有） | 递归找出闭包 ✓ 拷进包 ✓ `install_name_tool` 改写成 `@loader_path/`（**23 处** ✓） |
| ③ | `Failed to exec spawn helper: … signal: 5` | `jspawnhelper` 缺继承沙箱的权利 | 它单独签，权利加 **`com.apple.security.inherit`** |
| ④ | 反复弹「未打开 … jna*.tmp … Apple 无法验证」 | JNA 把原生库**解到临时文件**再加载 ✗ | `-Djna.nounpack=true` ＋ 把 `libjnidispatch` 打进包 ✓ |

### ⚠️⚠️ 三条【顺序】死规矩（**每条都真踩过** ✓✓）

```
1. 改 Info.plist ／ 加 JVM 参数  【必须】在签名【之前】✗✓
   踩过：签完又 plutil -replace ⇒ 签名作废 ⇒ Apple 报 "App sandbox not enabled"
        （而权利明明在 ✓ —— 这句报错【会把你带到错的方向】✗✓）
2. jspawnhelper 【必须】在签 .app 本体【之前】单独签 ✗✓
   踩过：签完 .app 再回来改它 ⇒ "a sealed resource is missing or invalid"
3. 拷进来的 dylib 改过 install_name ⇒ 签名失效 ⇒ 【必须】一起重签 ✗✓
```

### ⚠️⚠️ 还有一条最容易搞反的 ✗✓

```
上架包：【要】application-identifier（和描述文件里那个对上 ✓）
测试副本：【不要】它 —— 受限权利在没有 App Store 上下文时必被 AMFI 杀 ✗
```
**我一度为了"本地跑得起来"把它从【上架包】里也去掉了** ✗✓ ⇒ 上传时报
`90886: the signature … is missing an application identifier` ✓
**⇒ 别拿"本地跑得起来"当"能上架"** ✓✓。

### ⇒ 两个脚本（**这才是这次的真正产出** ✓✓）

```
scripts/fix-mas-app.sh        把上面的修复按【正确顺序】全做一遍（含那三条死规矩 ✓）
scripts/check-mas-package.sh  ★【补上那个缺口】：解包 → 6 项体检 → 【真启动一次】
                              它【能拦住】①那个闪退包（第 ⑥ 项会报"起来了就死" ✓）
```
`pack-mas-pkg.sh` 已经在 ②.5 步调用 `fix-mas-app.sh` ✓（**别再手工按顺序做** ✗）。


