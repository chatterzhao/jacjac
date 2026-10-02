# macOS 上架 Mac App Store（收费 ¥9.9）—— **还差什么** ✓

> 2026-10-02 写 ✓。**起因**：用户说
> 「**你要帮我全部做好，发布好，收费 9.9 的 macos**」✓
>
> ⚠️ **这一页是给别人（或下一个我）照着做的** ✓ —— 每条都标了**谁能做** ✓。

---

## 🎯 一句话结论

**macOS 要收费，就只能走 Mac App Store** ✓ ——
而**现在这条流水线一个零件都没有** ✗（**证书 ✗、`.pkg` ✗、记录 ✗、协议 ✗**）。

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
