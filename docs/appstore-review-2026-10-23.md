# App Store 审核状态（2026-10-23）

> 这不是一份“计划”，是 `asc` 查到的**当时事实**。下次动 App Store 前先重跑 §1 的命令。

## 1. 两个 App 都在审

| App | App ID | 版本 | Build | 状态 | 提交时间（UTC） |
|---|---|---|---|---|---|
| AirControl Client客户端（iOS） | 6818382473 | 0.2.7 | 3 | **WAITING_FOR_REVIEW** | 2026-10-23 06:36:09 |
| AirControl Server服务端（macOS） | 6818530505 | 0.2.7 | 11 | **WAITING_FOR_REVIEW** | 2026-10-23 06:37:13 |

- `summary.health = yellow`，`nextAction = "Wait for App Store review outcome."`
- `submission.blockingIssues = []`，`review.state = WAITING_FOR_REVIEW`
- 说明：**10 月那两条自动拒绝已经回复并重新提交**，现在不是“被拒未处理”，而是在排队。
- 既然提交已被接受，**Developer Program License Agreement 那道门已经过了**（否则提交会被挡住）。

复核命令：

```bash
export PATH="$HOME/.local/bin:$PATH"
ascq() { env -u http_proxy -u https_proxy -u all_proxy asc "$@"; }
ascq status --app 6818382473 --pretty
ascq status --app 6818530505 --pretty
```

## 2. 现在**不要**做什么

- **不要**再点“重新提交”：`WAITING_FOR_REVIEW` 期间重复提交只会把自己排到队尾。
- **不要**改 0.2.7 的 metadata / What's New：in flight 时 `whatsNew` 会被锁
  （`Attribute 'whatsNew' cannot be edited at this time`）。
- **不要**为了“催审”重建 0.2.8：这次是**信息类**拒绝，已用同一 build 重提；
  重建是新排队，不是加速。

## 3. 等的时候做什么

- 每天一次 `ascq status`；只有状态变成 `REJECTED` / `METADATA_REJECTED` 才行动。
- 若被拒：Resolution Center 的消息**只在网页里**，API 不暴露正文。
  按 `aircontrol-appstore-release` skill §2–§3 读消息、回复、必要时 `items update --resolved true` 再提交。
- 回复模板在 `my-aircmd/.asc/reply-ios.txt` / `reply-mac.txt`；回复内容同时写进
  App Review Information → Notes（审核员下一次先看那里）。
- 两个已知自动检查陷阱（VPN 字样 / `network.server` 无匹配功能）的答法见 skill §4；
  **当前 0.2.7 已提交的 store description 与 App 内帮助仍含 Tailscale/100.x**，
  审核中不能改；**0.2.8 源码已清掉**（`ConnectDiagnosis.kt` 与
  `docs/appstore-copy-ios.md` 改成“你自己已有的组网/远程访问工具”，
  并加了 `地址错误诊断不出现 VPN 产品名` 回归测试）。

## 4. 版本链

- 源码 `CLIENT_VERSION` / daemon 版本：**0.2.7**
- iOS build 3、macOS build 11 都是 0.2.7，`processingState=VALID`
- `dist/public-repo/latest.json` 已到 client **0.2.7** / daemon **0.2.6**
  （Android 客户端 0.2.7 已单独发；Server 包仍 0.2.6）——这是**另一条发布线**，
  不影响 App Store 审核。
- 只有 Apple 拒绝**二进制本身**、或需要改 entitlement / 崩溃，才做 0.2.8；
  否则同一 build 重提。

## 4.1 公开版更新链实测（2026-10-23）

`dist/public-repo/latest.json` 已从 0.2.5 补到 **0.2.6**，并同步到 GitHub/Gitee 公开仓。
真机（API34 模拟器）实测：

| 安装版本 | 点「检查更新」看到 |
|---|---|
| 0.2.5 APK（v0.2.5 release 原件） | **「有新版本 0.2.6（当前 0.2.5）」＋「下载新版本」按钮** |
| 0.2.6 APK（v0.2.6 release 原件） | **「已是最新（0.2.6）· 来自 gitee」** |

⇒ 0.2.5 的用户现在真的能被推到 0.2.6，不再卡在旧的 0.2.5 `latest.json`。
公开仓 branch raw（GitHub/Gitee）已复核：`0.2.6 / minOs 24`，CDN 缓存也已更新。

注意：
- 0.2.7 目前只在 App Store 审核中，**公开包还没发**，所以 latest.json 仍停在 0.2.6；
- 0.2.5 的更新提示右侧文字会被截断（「· 来…」）——功能正常，但这是 0.2.5 老版本的布局问题，
  0.2.6/0.2.7 已改成换行显示；
- 0.2.5 的「下载新版本」会先测速、再打开 release 直链（浏览器），
  **不是应用内直接安装**；这是 0.2.5 老行为，做「下载/安装」全自动要走 0.2.6+。

## 4.2 0.2.7 预检（2026-10-23）

等审核时跑了两条只读检查，确认没有“等错了才发现”的元数据问题：

- `scripts/check-version-chain.sh`：源码 0.2.7、商店 iOS/macOS 都是 0.2.7；
  MAS pkg / iOS 归档本机没有，**如实标“跳过”，不算核过**；v0.2.7 tag 还没打（发版前正常）。
- `asc validate`：
  - iOS 6818382473 / macOS 6818530505 都只有 **1 个 error**：
    `version.state.editable` —— 版本在 `WAITING_FOR_REVIEW`，本来就不能编辑，**预期**；
  - warning：zh-Hans `whatsNew` 为空（审核中不能改；skill §6 说这是 warning，不是 blocker）；
  - info：App Privacy 发布状态 API 查不到，需在网页确认（不影响已提交的审核）。

⇒ 没有发现新的**元数据阻塞项**；0.2.7 继续等审核，不重提。

**守卫（2026-10-23 加）**：`scripts/check-appstore-vpn-copy.sh` 扫
`docs/appstore-copy-ios.md` 与 `ConnectDiagnosis.kt`，出现 `VPN / Tailscale / 100.x`
就红；已接进 `check-all`（33 → 34 项）。自测：正常文案 0、塞一行
`你自己搭的 VPN（比如 Tailscale）` 返回 1。

## 4.3 0.2.8 的构建已经备好（2026-10-23 晚）

| 平台 | 版本/构建 | 状态 |
|---|---|---|
| iOS | 0.2.8 / 6 | VALID / APP_STORE_ELIGIBLE |
| macOS | 0.2.8 / 12 | VALID / APP_STORE_ELIGIBLE |

- iOS 6 含对比度修复 + TalkBack 按钮标签；
- macOS 12 含 MAS 体检（沙箱启动 / 真画面 / 输入注入）；
- **没有**创建 0.2.8 版本：0.2.7 还在 `WAITING_FOR_REVIEW`，
  Apple 不允许队列里同时有第二个版本。

0.2.7 出结果后再做：

```bash
# 过审：建 0.2.8 版本 → 挂 iOS 6 / macOS 12 → 提交
# 被拒：先按 Resolution Center 回复，同一 build 重提，不要为了“催”重建
```

复核构建：

```bash
ascq builds info --app 6818382473 --version 0.2.8 --latest --platform IOS --pretty
ascq builds info --app 6818530505 --version 0.2.8 --latest --platform MAC_OS --pretty
```

## 5. 相关文件

- 运行手册：`~/.dsh/skills/aircontrol-appstore-release/SKILL.md`
- 回复模板：`my-aircmd/.asc/reply-ios.txt`、`.asc/reply-mac.txt`
- 版本链守卫：`scripts/check-version-chain.sh`
- 发版脚本：`scripts/publish-appstore.sh`、`scripts/pack-mas-pkg.sh`


## 6. 2026-10-24：撤回 0.2.7，改提 0.2.8

两个 0.2.7 提交在 `WAITING_FOR_REVIEW` 超过 24h 后主动撤回（`submissions-cancel`），
版本原地改名 `0.2.7 → 0.2.8`，挂新构建重新提交：

| App | 版本/构建 | submission | 状态 |
|---|---|---|---|
| iOS Client | 0.2.8 / 7 | `0eaa66b9-1a9e-4d72-bec8-44dad8557ad3` | WAITING_FOR_REVIEW |
| macOS Server | 0.2.8 / 13 | `0b031b72-9204-4a6d-aa77-294379b380e5` | WAITING_FOR_REVIEW |

0.2.8 包含：

- 连接方式分段控件（主蓝色只留给「打开相机扫码」）；
- TalkBack 按钮标签；
- 黑边点击 Toast；
- 对比度 4.71:1；
- 早期 0.2.8 功能（重连输入暂停、授权撤销等）。

⚠️ 撤回会丢队列位置，0.2.8 从现在重新排队；审核期间不要再动版本/构建。

## 7. 2026-10-24：0.2.8 撤回，改发 0.2.9

0.2.8 在 `WAITING_FOR_REVIEW` 约 1 小时后撤回，版本原地改名 0.2.9，
挂新构建重新提交：

| App | 版本/构建 | submission | 状态 |
|---|---|---|---|
| iOS Client | 0.2.9 / 8 | `241d0133-0ed4-42b7-8653-12fababecd2e` | WAITING_FOR_REVIEW |
| macOS Server | 0.2.9 / 14 | `9e87f4b6-6917-41a0-bd4c-94ce4634fc68` | WAITING_FOR_REVIEW |

0.2.9 相对 0.2.8 增加：

- 连接区完整卡片（扫码 / IP / 连接串都在卡内）；
- 通知条收成 42dp 单行；
- 主界面根节点读屏状态摘要；
- 设置页「连接 / 更多 / 关于」读屏标签。

⚠️ 仍是重新排队，审核时间从 08:54 UTC 重新计算。
