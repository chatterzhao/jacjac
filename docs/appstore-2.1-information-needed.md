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
| 1 | **真机录屏**（从启动 App 开始、走完典型流程 ✓） | ✗ **未产出** |
| 2 | 版本号升到 **0.2.7**（`scripts/bump-version.sh 0.2.7` ✓） | ✗ 未做 |
| 3 | 重打 iOS 归档 ＋ macOS `.pkg` 并上传 ✓ | ✗ 未做 |
| 4 | 把上面正文贴进 **App Review Information 的 Notes** ✓ | ✗ 未做 |
| 5 | Resolution Center **回复** ✓ | ✗ 未做 |
| 6 | 重新提交审核 ✓ | ✗ 未做 |

⚠️ **录屏那条是硬要求** ✗✓：Apple 明写 "captured on a **physical device**, running the **latest operating system**" ✓。
- macOS：那台 Mac **就是** physical device ✓ ⇒ 录一段「启动 Server服务端 → 手机上连上 → 看到屏幕 → 进终端」✓
- iOS：需要**真 iPhone** ✓（模拟器录屏**不算** ✗）

