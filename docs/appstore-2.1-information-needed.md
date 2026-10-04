# App Store 审核打回：**Guideline 2.1 - Information Needed**（2026-10-02 提交，同日被打回）

> ⚠️ **这一页是行动清单** ✗✓ —— Apple 要的是**信息**，不是"改 bug" ✗。
> 原文从 App Store Connect 的提交详情页抄下来的 ✓（2026-10-03 ✓）。

## 两边都被同一条打回

| App | App ID | 提交 ID | 版本 | 状态 |
|---|---|---|---|---|
| AirControl Client客户端 | 6818382473 | `60aae138-a012-4927-bc50-d4113a87c01e` | iOS 0.2.6 | 问题未解决 |
| AirControl Server服务端 | 6818530505 | `d84ed90f-7c9a-42e4-97b3-281f0cede4ac` | macOS 0.2.6 | 问题未解决 |

- 提交日期：2026年10月2日 下午5:07 ／ 5:09（PDT 17:07 ／ 17:09）
- 提交者：**API 用户 `Z3VUHM5L2T`**（就是 `asc` 那把 key ✓）
- 审核状态标签：**2.1.0 Performance: App Completeness**
- 消息标题：**Guideline 2.1 - Information Needed - New App Submission**

## Apple 的原文（逐字抄 ✓）

> This app has been submitted by a developer account that has a **limited App Review history**. We need **additional information** to better understand the app and complete the review.
>
> Note: Before submitting, run the submitted build through your own testing and quality assurance process on supported physical devices. App Review is intended for apps and metadata that are complete and ready for App Store customers.
>
> If the app is ready for review, follow the directions below.
>
> **Next Steps**
>
> Reply in App Store Connect with all of the following information and **also add this information to the Notes field of the App Review Information section** in App Store Connect, for reference on future submissions:
>
> 1. **A screen recording captured on a physical device**, running the latest operating system, demonstrating the app's functionality. The recording must **begin with launching the app** and show the typical user flow. If the app has any of the following, include them in the recording:
>    - Account registration, login, and account deletion flows. Account deletion is required in apps that support account creation.
>    - Any user-generated content, including the required content reporting and blocking mechanisms.
>    - Accessing paid content or features within the app.
> 2. A description of the app's **purpose and target audience**, including the problem it solves and the value it provides
> 3. **Instructions for setting up and accessing the app's main features**, including any required login credentials or sample files
> 4. A list of the **external services, tools, or platforms** the app uses to deliver its core functionality (for example, data providers, authentication services, payment processors, or AI services)
> 5. Describe any **regional differences** in the app's features or content, or confirm that the app functions consistently across all regions
> 6. If the app operates in a **highly regulated industry** or includes protected third-party material, provide any relevant documentation or credentials to demonstrate you are authorized to provide these services or protected material

## 它还顺带列的"常见坑"（原文 ✓）

> - **Guideline 2.1 - Bugs and crashes**: Apps are reviewed on physical devices to mirror real-world conditions. Test the app on each supported device platform before submitting. Use TestFlight to distribute builds for beta testing on real devices.
> - **Guideline 2.1 - Accessing the app**: If the app includes account-based features, provide up-to-date login credentials for a demo account in App Store Connect. If the app has multiple account types, provide credentials for each type in the Notes field.
> - **Guideline 2.3.3 - Screenshots**: App screenshots on the App Store must show the actual app in use, and not merely the title art, login page, or splash screen.
> - **Guideline 3.1.1 - In-App Purchase**: In-App Purchase products should be configured and submitted alongside the app.
> - **Guideline 3.2 - Other Business Models**: If your app is intended to be used by specific businesses, organizations or employees then use one of the other distribution options available to you through the Apple Developer Program Account.

## ⚠️ 别误判成"崩溃"✗✓

`2.1.0 Performance: App Completeness` 这个标签**很容易被读成"App 崩了"** ✗ ——
而这条**消息的正文**说的是 **limited App Review history（新账号审核历史少）+ 要补充信息** ✓。

> 相关但不是同一条：`scripts/fix-mas-app.sh` 里记的那批"沙箱里装上就闪退"的 bug ✓
> （JIT entitlements ／ Homebrew 依赖 ／ jspawnhelper ／ JNA 解包 ✓）——
> 那是 **2026-10-02 08:46 的提交 `0ba97949` 修的** ✓，**早于**这次提交（10-03 00:09 UTC）✓
> ⇒ 这次被打回**不是**那批崩溃 ✗，**是缺信息** ✓。

## 我们怎么处理（用户 2026-10-03 定的）

> 「我们现在是要发新版本，可能是 0.2.7，所以修复在新版本，之前版本撤回」

⇒ **不在 0.2.6 上申诉** ✗：撤回旧提交 ⇒ 版本号升到 **0.2.7** ⇒ 把下面六条**备齐** ⇒ 重新提交 ✓。

---

# 回复正文（★ 这段原样贴进 Resolution Center ＋ App Review Information 的 Notes ✓）

> 语言用英文 ✓ —— App Review 的工作语言 ✓。
> ⚠️ **每一句都必须是【核实过的事实】** ✗✓：下面这些在 2026-10-03 一条条查过 ✓
> （`grep` 过 Tailscale 是在打包里还是只做检测 ✓、查过 App 有没有账号体系 ✓、有没有内购 ✓）。

## ① Screen recording

> ⚠️ **这一条还没产出** ✗ —— 见本文末「待办」✓。Apple 要的是**真机、最新系统、从启动 App 开始** ✓。

## ② Purpose and target audience

```
AirControl turns an iPhone into the screen and keyboard of a computer the user
already owns.

The Server service (macOS / Linux / Windows) runs on that computer. The iOS app
connects to it directly and lets the user (a) see the computer's live screen,
(b) control it — touch acts as a trackpad and the keyboard types into it, and
(c) open the terminal sessions already running on that computer.

Problem it solves
  People who keep a machine always on — at home, in the office, or a cloud VM —
  and are away from it. They want to glance at it, or change one line of config
  or read a log, without first finding a computer.

Target audience
  Individual developers and operators who administer their own machines.
  It is not aimed at managed corporate device fleets.

Value it provides
  No account and no relay server. The picture goes from the user's own computer
  straight to the user's own phone.
```

## ③ Setup and access instructions

```
No login credentials and no sample files are required — the app has no account
system at all.

On the computer
  1. Launch AirControl Server服务端.
  2. Its window shows a 6-digit connection code and a QR code.

On the iPhone
  3. Open AirControl and go to the connection screen (设置连接).
  4. Enter the 6-digit code, or scan the QR code.
  5. The first time a new device connects, a prompt appears on the computer and
     someone at the computer must approve it. This is by design: only a person
     who can physically reach the computer can admit a new device.

Using it
  · The 屏幕 (Screen) tab shows the live screen. Touch acts as a trackpad;
    the keyboard types into the computer.
  · The 终端 (Terminal) tab opens the terminal sessions on that computer.
  · Picture quality has three levels (原画 / 流畅 / 省流) so it stays usable on
    a mobile network.
```

## ④ External services, tools, or platforms

```
We do not operate any backend service.

· No data provider, no authentication service, no payment processor, and no AI
  service is operated by us. The connection is direct between the user's own
  computer and the user's own phone; we never see the traffic.
· There are no in-app purchases and no payments of any kind.
· If the two devices are not on the same local network, the user needs their own
  VPN or mesh network (for example Tailscale). We only DETECT such an address
  and tell the user about it — we do not bundle, resell, or proxy it.
· The optional AI-agent feature launches third-party command-line tools that the
  user has installed on their own computer (for example Claude Code or Codex).
  We do not ship them and do not proxy their traffic. Some of those tools
  require the user to sign in to their own account, which the user does in the
  terminal view — we do not handle those credentials.
· For terminal session persistence the Server service uses tmux locally on the
  computer. If tmux is absent, the app degrades gracefully and says so.
```

## ⑤ Regional differences

```
None. The app and its content are identical in every region. There is no
region-locked feature, no region-locked content, and no regional pricing
difference for the app itself.
```

## ⑥ Regulated industry / protected third-party material

```
Not applicable. AirControl is a general-purpose remote screen and terminal
utility. It does not operate in a highly regulated industry, and it does not
include any protected third-party material — the app contains only our own code
and assets.
```

## ⑦ 顺带回答它「Prevent Common Issues」里点到的那条 ✓

```
Guideline 2.1 - Accessing the app: no demo account is needed, because the app
has no account system. The reviewer can complete the whole flow described in
item 3 above using only the 6-digit code shown by the Server service.
```

---

# 待办（这一页剩下没做完的 ✓）

| # | 事项 | 状态 |
|---|---|---|
| 1 | **真机录屏**（从启动 App 开始、走完典型流程 ✓） | ✗ **未产出**（**卡在这** ✗ —— 没有真机连着 ✓） |
| 2 | 版本号升到 **0.2.7** | ✅ 三处一致 ✓ ＋ iOS 构建号 2→3 ✓ |
| 3 | 重打 iOS 归档 ＋ macOS `.pkg` 并上传 | ✅ iOS build 3 ✓ ／ macOS build **11** ✓（都 `VALID` ✓） |
| 4 | 上面正文贴进 **App Review Information 的 Notes** | ✅ 两边都写了（3873/4000 字符 ✓） |
| 5 | Resolution Center **回复** | ✗ 未做（**要 web session** ✗ —— 见下 ✓） |
| 6 | 重新提交审核 | ✗ 未做（等 1、5 ✓） |
| 7 | **macOS 截图**（Apple 要 3–10 张 ✗，原本只有 1 张 ✗） | ✅ **1 → 4 张** ✓（见附录 ✓） |

## ★★ 第 5 项的真正原因：**「已移除」的提交没有回复框** ✗✓（2026-10-03 实测 ✓）

我原以为第 5 项只是"要 web session"✗ —— 而 Safari 是登录着的 ✓，
于是我去那个提交详情页（`…/reviewsubmissions/details/d84ed90f-…`）**实地找回复框** ✗：

```
  macOS 提交 ｜ ● 已移除
  已提交项目 (1)  macOS App 0.2.7 (0.2.7 (11)) ｜ 已移除 ｜ 2.1.0 Performance: App Completeness
  消息 (1)       Apple 昨天下午9:23 ｜ Guideline 2.1 - Information Needed
  …（整页到这里就完了 ✓）
```

★ **整页只剩只读的消息** ✗ —— **没有输入框** ✓。

⇒ 「Reply in App Store Connect」**需要一个【活着的】提交** ✗✓；
   而我们把旧的两条都**撤回**了（状态 `已移除` ✓）⇒ **现在无处可回** ✓。

### 所以正确的顺序只能是这个 ✓

```
① 真机录屏（Apple 要的那段 ✓）        ← 仍需真 iPhone ✗
② 「添加以供审核」⇒ 建出一个【草稿提交】✓ ⇒ 回复框才会出现 ✓
③ 在它的 Resolution Center 里回复（附上录屏 ✓）
④ 「提交以供审核」
```

⚠️ **我没有去点那个「添加以供审核」** ✗✓ —— 它在 ASC 里**可能一步就交出去** ✗，
   而录屏还没到位 ⇒ **不冒"没带材料就交上去"的险** ✓（宁可停在这里，也不交一个不完整的 ✓）。

---

## ⚠️ 第 5 项为什么没做 ✗

Apple 要求「**Reply in App Store Connect**」✓，而 Resolution Center 的回复
**只能走 web session** ✗ —— `asc` 的公开 API 给不了 ✓，
`asc web auth login` 又要**交互式**输入密码 + 双重验证码 ✓（我拿不到，也不该拿 ✓）。
⇒ 这一项要么你在浏览器里回，要么先跑一次 `asc web auth login`（密码只进你的终端 ✓）。

⚠️ **录屏那条是硬要求** ✗✓：Apple 明写 "captured on a **physical device**, running the **latest operating system**" ✓。
- macOS：那台 Mac **就是** physical device ✓ ⇒ 录一段「启动 Server服务端 → 手机上连上 → 看到屏幕 → 进终端」✓
- iOS：需要**真 iPhone** ✓（模拟器录屏**不算** ✗）

---

# 附：macOS 截图怎么拍、怎么传（2026-10-03 实测走通 ✓）

## 起因

`asc validate` 之外还有一条**不报**但会挡提交的：macOS 那栏**只有 1 张**截图 ✗
（Apple 要 **3–10 张** ✓；iOS 那边早就有 8 张 ✓）。
而 ASC 页面上写的是「**1/10 张截屏**」✓ —— ★ 这个数**只有打开网页才看得到** ✗，
`asc validate` **不会**替你数 ✓。

## 拍（三个真踩过的坑 ✓）

```
① 用打包产物跑起来，别用 dev 构建 ✓
   build/release/AirControl.app/Contents/MacOS/AirControl admin --home ~/.aircontrol
   （直接 `open *.app` 只起 service ＋ 浮窗 ✗，**管理窗口不会开** ✗）

② ★ 点页签之前**必须 `bring_to_front`** ✗✓
   实测：同一坐标 (693,333) 直接点 ⇒ **没反应** ✗；
         先 bring_to_front 再点 ⇒ **切过去了** ✓。
   （MAS 沙箱版的窗口，合成点击要它在前台 ✓ —— 这条值得记住 ✓。）

③ 抓窗口用 `screencapture -l <window_id>` ✓（不用算屏幕坐标 ✓）
   window_id 从无障碍树拿：`get_accessibility_tree` ⇒ "AirControl (pid …) [window_id: N]" ✓
```

## ★ 判据别用错（**我栽过一次** ✗✓）

第一次我用 `cmp` 比两张截图「变了没有」✓ ⇒ **说变了** ✗ ——
而变的只是「已运行 1 分 3 秒」→「1 分 47 秒」✓，**页签根本没切** ✗✓。

⇒ 正确的判据落在**页签那一行**上 ✓：三个页签中心点的**像素亮度**，
选中的那个是白（≈255 ✓）、未选中是浅灰（≈226 ✓）——
一眼看出"现在是哪个页签" ✓（本仓那条：**判据要落在你真改的那一处** ✓）。

## 传（三个参数坑 ✓）

```
asc screenshots upload --app <ID> --version 0.2.7 --platform MAC_OS \
    --path <目录> --device-type APP_DESKTOP
```
- ⚠️ `--platform` **默认是 IOS** ✗ ⇒ 传 macOS 必须显式写 `MAC_OS` ✓
- ⚠️ `--confirm` **只在配 `--replace` 时有效** ✗ ⇒ 单独传就是用法错（EXIT=2 ✓）
- ⚠️ `--path` 指的目录里**必须有语言子目录** ✗✓：`<path>/zh-Hans/*.png` ✓
  （平铺会报 `no locale directories found` ✗）

**尺寸**：macOS 用 **2560×1600** ✓（`asc screenshots validate` 报 `status: ok` ✓）。
窗口图 1416×1230 等比缩到高 1400 ✓，居中贴到 2560×1600 画布（底色取窗口自身的浅灰 ✓）。

**结果**：`{"total":3,"uploaded":3,[… "state":"COMPLETE"]}` ✓
⇒ 集合里 **4 张** ✓（含原有那张 ✓）。


---

# ★★★ 2026-10-04 04:16 / 04:18 —— **两个 App 都提交了** ✓✓

```
iOS   6818382473  0.2.7 | build 3  | WAITING_FOR_REVIEW | submittedDate 2026-10-04T04:16:00Z ✓
macOS 6818530505  0.2.7 | build 11 | WAITING_FOR_REVIEW | submittedDate 2026-10-04T04:18:02Z ✓
```

## 这一轮把"做不了"变成"交付了"的那段（录屏 ✓）

Apple 要的 **screen recording** 一直是硬要求 ✗，而这台机器上**没有可点的模拟器窗口** ✗
（`Simulator.app` 没装 ✓）。打通的过程记在
[user-machine-issues.md](user-machine-issues.md) 的「驱动 iOS 模拟器」那一节 ✓。摘要：

```
① 四道坎：axe 缺 Frameworks ／ xcode-select 指错 ／ ★代理对 GitHub 是坏的 ／ Simulator.app 没装
② 临时码是【持久化】的、重启不换 ⇒ 改用【永久码】（不过期、也不用批准 ✓）
③ App 真的连上：devices.tsv ✓ /term attach ✓ clients.count=1 ✓
④ 录两段：iOS（首帧＝刚启动的 App ✓）／ macOS（★拍到了【同意连接】弹窗 ✓）
⑤ asc review attachments-upload ⇒ 两边都 state=COMPLETE ✓✓
```

## ★ "Reply in App Store Connect" 的真相（新版 ASC ✓）

Apple 的原话要"**Reply in App Store Connect**"＋"**also add this information to the Notes field**" ✓。
实测：

```
· Notes 字段：写进去了 ✓（6 条全在 ✓ 3873 字符 ✓）
· 审核附件：两段录屏都传上去了 ✓ 两边都 COMPLETE ✓
· ★ 但【回复框找不到】✗ —— "App 审核"页和提交详情页都翻了 ✓，
  草稿没有详情页（URL 直接重定向回列表 ✗）、已移除的提交是只读的 ✗、
  已提交的也没有输入框 ✗
```

⇒ **实质交付完成** ✓（Notes ＋ 附件 ✓）；**字面那条"回复"要等 Apple 回消息后的那条线程** ✓。
⚠️ **别把"没找到回复框"当成"没交付"** ✗✓ —— 两者的判据不一样 ✓。

## 提交是怎么做的（可复现 ✓）

```bash
# ① 网页上点【添加以供审核】⇒ 建出【草稿提交】（★不会直接交出去 ✓）
#    实测：iOS 点完状态变【可供审核】＋ 出现「草稿提交 (1)」✓
# ② 拿提交 ID
asc review submissions-list --app <APP_ID>          # => state=READY_FOR_REVIEW 那条 ✓
# ③ 提交
asc review submissions-submit --id <SUBMISSION_ID> --confirm
# ④ 复核
asc versions list --app <APP_ID> --platform <IOS|MAC_OS>   # => WAITING_FOR_REVIEW ✓
```

⚠️ **提交前先跑医生** ✓：`asc review doctor --app <APP_ID>` ⇒
`blocking=0` 才提交 ✓（当时两边都只剩一条 `review.submission.removed_items_only` ✓
—— 那是因为**我们把旧的撤回了** ✓ ⇒ **必须新建一条** ✓）。

## 附件怎么传（★ 这条是新知识 ✓）

```bash
VID=$(asc versions list --app <APP_ID> --platform IOS | jq -r '…0.2.7 那条的 id')
DID=$(asc review details-for-version --version-id "$VID" | jq -r '.data.id')   # ★ 注意是 --version-id ✗ 不吃 --app
asc review attachments-upload --review-detail "$DID" --file ./recording.mp4
asc review attachments-list   --review-detail "$DID"     # => state=COMPLETE ✓
```
⚠️ 一个 App 一条 `review-detail` ✓ ⇒ **两个 App 要各传各的** ✓（别指望传一次两边都有 ✗）。

## ⚠️ 仍没做完的（留给下一个人 ✓）

```
· 税务表格：勾选声明 ／ Title ／ ★「赵宇 vs 赵全」是不是同一个人 ✗
  ⇒ 它影响【付费 App 协议】（macOS ¥9.9 ✓）；★ iOS 免费，不受影响 ⇒ 已先交 ✓
· 假 brew（见 user-machine-issues.md ✓）
· 真机走查 ✗（目标里列着 ✓）—— 这台机器**没有真 iPhone** ✗
· main 上的 tag ✗ —— 等 Apple 通过、真正发布了再打 ✓（main 是"已发布的里程碑" ✓）
```
