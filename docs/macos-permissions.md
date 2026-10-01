# macOS 权限：行业怎么做（RustDesk 源码级对照）

> 2026-09-26 ✓。起因：用户问「**权限这么难做吗？看看 rustdesk 怎么做的**」✓、
> 「**权限应该是按应用级别的，不是进程级别的吧** —— 这个应用授权了就有权限了」✓。
> 结论：**用户说得对** ✓ —— 而且难的不是权限本身 ✓，是**我们一直在用"裸 java"跑** ✗（见 §4 ✓）。

## 1. 一句话：TCC 是**应用级**的 ✓（按 bundle id / 代码签名 ✓）

**判据有两条，都是我们自己的** ✓✓：
- **系统日志原话** ✓：`Failed to match existing code requirement` ✓
  （2026-09-26 实测 ✓，见 [roadmap.md](roadmap.md) 第 284 条 ✓）——
  它说的是"**匹配不上那条代码要求**"✗ ⇒ **记账单位就是【代码身份】** ✓，不是进程 ✓；
- **`tccutil` 的用法** ✓：`tccutil reset ScreenCapture <bundle-id>` 是按 **bundle id** 整包重置的 ✓
  ⇒ 记账单位是 bundle id ✓。

⇒ 所以**一个应用授权了，它的进程就都有权限** ✓✓
（用户的原话 ✓）。**前提是它得是个"应用"** ✓ —— 有 bundle id 的 `.app` ✓，
而不是一个**裸可执行文件** ✗（裸 `java` 没有稳定身份 ✗，系统只能按"**谁启动的**"归因 ✓ → 于是出现
"设置里 AirControl 那条关着、进程却能用" ✗ 这种看着自相矛盾的现象 ✓）。

## 2. RustDesk 查三条权限的方式 ✓（比我们多一条 ✓）

| 权限 | 它用的 API | 备注 |
|---|---|---|
| 辅助功能 | `AXIsProcessTrustedWithOptions({kAXTrustedCheckOptionPrompt: prompt})` ✓ | **带 prompt 就会弹系统框** ✓（不用自己开设置页 ✓） |
| 输入监控 | `InputMonitoringAuthStatus(prompt)` ✓ | **我们没这条** ✗（我们只注入、不监听输入 ✓，暂时不需要 ✓） |
| 录屏与系统录音 | `IsCanScreenRecording(prompt)` ✓（它自己的 C shim ✓，新 API ✓）；老系统走**兜底**：枚举屏幕上的窗口 ✓，**能看见别人的窗口就说明有权限** ✓ | 我们的做法更强 ✓：**真截一张、看是不是真画面** ✓（本项目已有 ✓） |

拿不到权限又该提示时 ✓：它**真的去起一次采集** ✓（`Capturer::new(d)` ✓）—— 让系统自己弹框 ✓，
而不是"打开设置页让你自己找" ✗。

## 3. 它怎么装后台服务 ✓（和我们的差别最大的一条 ✗）

```
/Library/LaunchDaemons/com.carriez.{name}_service.plist     ← root ✓（SYSTEM 服务 ✓）
/Library/LaunchAgents/com.carriez.{name}_server.plist       ← 每个登录用户一份 ✓
```
* 安装走 `osascript … with administrator privileges` ✓（系统自己弹密码框 ✓）
* 服务是**正经的 launchd 任务** ✓ —— 由**系统**拉起 ✓，不依赖任何终端 ✓✓
  （这一点正是我们踩坑的地方 ✗：我们的Server服务端是从 ssh / 终端 / `launchctl asuser` 拉起来的 ✓，
  进程身份飘忽 ✓）

## 4. 我们的差距（如实记 ✓）

| 项 | RustDesk ✓ | 我们 |
|---|---|---|
| 应用身份 | 真 `.app` + bundle id ✓，服务由 launchd 拉起 ✓ | **有** `.app` ✓（`build/release/AirControl.app` ✓，bundle id `com.aircontrol.server.mac.zhaoyu` ✓，2026-09-29 起 ✓）**但开发/测试一直用裸 java 跑** ✗ |
| 服务安装 | LaunchDaemon + LaunchAgent ✓ | 从终端/计划任务起 ✗ |
| 权限条数 | 三条 ✓ | 两条 ✓（够用 ✓） |
| 查录屏 | API + 兜底枚举 ✓ | API + **真截一张** ✓（更强 ✓） |

⚠️ **2026-09-26 实测（重要 ✓）**：**从 `.app` 里起Server服务端，注入仍然失败** ✗✓ ——
（`build/release/AirControl.app/Contents/MacOS/AirControl --ws-port 18082` ✓，屏幕自检 ✓、
注入自检「投不进去 ✗」✓）。**所以注入失败不是权限问题、也不是启动身份问题** ✓✗ ——
**根因在我们自己的调用链上** ✓✓（和 Windows 那次同一个形状：调用成功、系统毫无动静 ✓）。
→ 下一步：给 macOS 也做一个 `--inject-probe` 自二分 ✓（逐段打印事件创建返回值 / 事件里的坐标 /
post 之后的光标 ✓）。**RustDesk 的提示** ✓：它**移动光标用 `CGWarpMouseCursorPosition`** ✓，
不是 `CGEventPost` ✓ —— 我们那条"挪 5 像素"的自检走的正是 `CGEventPost` ✓，值得单独验一次 ✓。

## 5. 更新与单实例：行业惯例（用户描述的那套 ✓，RustDesk 就是这么做的 ✓）

用户说的三条 ✓，在 RustDesk 的更新脚本里逐条对得上 ✓：

| 惯例 | RustDesk 的做法 ✓ |
|---|---|
| **自动找到之前的安装位置** | 固定 `/Applications/{AppName}.app` ✓，换包前先备份成 `.bak` ✓ |
| **更新前检查是否在运行、提示关闭** | 先抓在跑的 **daemon / agent / GUI** 进程 ✓，**验证它们真的停了** 再换包 ✓（"no process keeps the old bundle mapped across the swap" ✓）；换包前还**拒绝**：有人正在连（`has_no_active_conns_ipc` ✓）、登录用户集合变了（✗ 直接退出 ✓） |
| **失败要能退回去** | `trap rollback_transaction EXIT` ✓：停服务 → 恢复 `.bak` → 恢复 plist → 重新 `launchctl load` → **逐个验证** ✓；只有 daemon 和 agent **都确认在跑**才删备份 ✓ |
| **已经启动了就直接打开原来那个** | 更新完 `launchctl asuser "$gui_uid" open -a "{app_bundle}"` ✓ —— macOS 的 `open -a` 对**已在运行**的 app 就是"**激活它**" ✓ |
| **包路径不一样要拒绝** | 它判断"哪些进程属于我"时**同时看可执行路径** ✓（`grep -F "/Applications/{AppName}.app/"` ✓）+ 排除 `--server/--service/--update` ✓ → **路径不同即视为另一个身份** ✓ |

## 6. 结论（给用户的一页话）

1. **权限不难** ✓ —— 难的是"**以一个稳定的应用身份运行**" ✓✓。
   正式装 `.app`（或按 RustDesk 那样装 LaunchDaemon ✓），权限就是**应用级**的 ✓，
   授权一次到处生效 ✓ —— 正如用户所说 ✓。
2. **开发模式要有自知之明** ✓：裸 java 跑的时候，界面/日志必须**说清**
   "我现在不是从 .app 起的，权限会算在别的 App 头上" ✓ —— 而不是让用户去设置里对不上 ✗。
3. **注入失败这条与权限无关** ✓（已用 `.app` 实测排除 ✓）—— 是我们调用链的 bug ✓，
   下一步用自二分定位 ✓。

---

## 7. ⭐ 「什么时候要重新授权」（2026-09-29 补 ✓）

TCC 记的是「**bundle id ＋ 代码签名的 designated requirement（DR）**」✓ —— **不按 pid** ✓。
所以"要不要重授"完全取决于**签名身份稳不稳**：

| 你的动作 | ad-hoc（我们现在的默认 ✗） | 自签名证书 ✓ | Developer ID ✓ |
|---|---|---|---|
| 重启进程 / 重启电脑（同一份二进制） | ✅ 不用 | ✅ 不用 | ✅ 不用 |
| **重新构建 / 升级** | ❌ **要重授**（cdhash 变了 ⇒ 系统认成新程序） | ✅ 不用 | ✅ 不用 |
| 换证书 / 换 Team 重签 | ❌ 要 | ❌ 要（证书变了） | ❌ 要 |
| 卸载重装**同一份** | ⚠️ 看是否同一份构建 | ✅ 不用 | ✅ 不用 |
| 手动把设置里那条删掉/关掉再开 | 要（重加一次） | 同左 | 同左 |

⚠️ **还有一种"看着有、其实不生效"** ✗✓：`CGPreflightScreenCaptureAccess()` 回 **true** ✓，
而真去采一帧**永远不来**（`rc=5` ✓）—— 实测就是"系统设置里开关亮着、画面却是黑的" ✓。
根因就是上面那条：**授权记在旧身份上，当前这个进程匹配不上** ✓（换过构建/启动方式之后常见 ✓）。
**处置**：退出Server服务端再启动一次 ✓；还不行就把「屏幕录制/录屏与系统录音」里那条**删掉再加一次** ✓，
给完权限**必须重启Server服务端** ✓（macOS 规矩：已经在跑的进程拿不到新给的权限 ✓）。

### 自签名为什么就够 ✓（不用买 99 美元也能"升级不重授"）

DR 的形状随签名方式变 ✓：

```
ad-hoc       → identifier + **cdhash**              ✗ 每次重建都变 ⇒ 重授
自签名证书   → identifier + **certificate leaf H** ✓ 只要证书不变 ⇒ 不用重授
Developer ID → 同上 ✓ ＋ 还能过 Gatekeeper/公证 ✓（要钱 ✓）
```

建一张（一次性，放登录钥匙串 ✓，导出备份给发布机 ✓）：

```bash
# 钥匙串访问 → 证书助理 → 创建证书…（类型：代码签名；名字：AirControl Local）
# 之后打包时优先用它：
AIRCONTROL_CODESIGN_IDENTITY="AirControl Local" scripts/release.sh <版本> …
```

`scripts/pack-daemon-jpackage.sh` 已经接好 ✓：**能拿到这张证书就用它 ✓，没有才退回 ad-hoc** ✓
（默认行为不变 ✓，只是给"想让用户一次授权、以后升级不再打扰"的人一条路 ✓）。

⚠️ 仍然要说清的边界 ✗：自签名**不会**让 Gatekeeper 的"未验证开发者"提示消失 ✓
（那只有 Developer ID ＋ 公证才行 ✓）；而且证书若换掉，还是要重授一次 ✓。

---

## 8. 买了开发者账号之后：签名 ＋ 公证（2026-09-29 接进打包脚本 ✓）

### 身份现在是**三档**，自动挑 ✓

`scripts/pack-daemon-jpackage.sh` 按这个顺序选，**不用改脚本** ✓：

```
① Developer ID Application（真证书）  → 强化运行时 ＋ 时间戳 ＋ entitlements ✓ 还能过公证 ✓✓
② AirControl Local（自签名）          → 身份稳定 ✓ 但**过不了公证** ✗
③ ad-hoc（兜底）                      → 每次重建都变 ⇒ 升级要重授 ✓
```

想指定某一个：`AIRCONTROL_CODESIGN_IDENTITY="…" scripts/release.sh <版本> …` ✓

⚠️ 挑身份**只认 `security find-identity -v`（有效身份）** ✗✓（2026-09-29 实测 ✓）：
不带 `-v` 那份会把「**有证书但没有配对私钥**」的也报出来 ✓ ——
本机当时正好有这么一条，拿它去签名是**一定失败**的 ✓，而失败点在几十秒后 ✗。

### 公证怎么开 ✓（凭据不进仓库 ✓）

一次性把凭据存进钥匙串 ✓：

```bash
xcrun notarytool store-credentials AirControlNotary \
    --apple-id <你的 Apple ID> --team-id <Team ID> --password <App 专用密码>
```

然后打包时把 profile 名字给它 ✓：

```bash
AIRCONTROL_NOTARY_PROFILE=AirControlNotary scripts/release.sh <版本> …
```

没设这个变量时是**跳过公证**（不是失败 ✓ —— 本地打一份自己装的包不该被卡住 ✓），
但脚本会**明确打一句"这一份没公证"** ✗✓（不许静默 ✗：一份没公证的 dmg 发出去，
用户看到的是"已损坏"✓，而发版的人以为一切正常 ✗）。

### 强化运行时为什么要那份 entitlements ✓

公证的硬要求是「Developer ID ＋ **强化运行时**」✓，而强化运行时会关掉 JVM / JNA 赖以为生的能力 ✗
⇒ 不开就变成「**公证过了、用户一开就崩**」✗（发布那步全绿 ✓）。
文件在 `assets/mac/entitlements.plist` ✓，三条各自的理由写在打包脚本的 ③.4 段里 ✓。

⚠️ **那个文件里不许出现两个连续的减号** ✗✓（2026-09-29 实测 ✓）：那是 XML 注释的硬规矩 ✓，
连命令行示例都不行 ✓ —— 写了就是**非法 XML** ✓，而 **`plutil -lint` 照样报 OK** ✗
（只有真正消费它的 **AMFI** 会拒：`syntax error near line N` ✓）。**"看着没问题"的典型** ✓。

### ⚠️ 三条实测结论（2026-09-29，本机 ✓）

```
① jpackage 的签名是【静默降级】的 ✗✓：
   给一个【不存在】的证书名 ⇒ 退出码 0 ＋ 输出 0 字节 ＋ 照样吐出一个 ad-hoc 包 ✓✓
   ⇒ 「命令没报错」在签名这件事上一点证明力都没有 ✓ ⇒ 脚本现在回读产物来判 ✓
     （要 Developer ID 却读到 ad-hoc / 没有 TeamIdentifier ⇒ 直接失败 ✓，已实测会红 ✓）

② `--mac-entitlements` 单独给（不给证书）时，jpackage【接受但静默不写进去】✗✓
   ⇒ 只出现在参数里不算数，必须在产物里 `codesign -d --entitlements -` 读得到 ✓

③ `--options runtime` ＋ `--entitlements` 配 ad-hoc 是**能签成功**的 ✓（实测 ✓），
   所以"签上了"和"签对了"是两件事 ✓
```

### ⚠️ 还没验到的（如实记 ✗）

**这一段没有在真凭据下跑过一次** ✗ —— 本机现在**没有 Developer ID 证书、也没有 notarytool 凭据** ✓
（钥匙串里只有一张 **Personal Team** 的 `Apple Development`，而且**没有配对私钥** ✗，
所以 `security find-identity -v` 报的是 **0 个有效身份** ✓）。
拿到凭据后必须实测三件 ✓：

1. `notarytool submit` 返回 **Accepted** ✓；
2. `stapler staple` ＋ `stapler validate` 成功 ✓；
3. **在一台没装过它的机器上双击能开** ✓✓（这才是公证真正要买到的东西 ✓）。
   ⚠️ 顺带要盯 `disable-library-validation` 那条 ✓：如果实测发现**去掉它 JNA 也正常**，
   就该去掉 ✓（少一条特权就少一分攻击面 ✓）—— **别因为"模板里有"就留着** ✗。

### 换 bundle id 的代价（这次改动的真实影响 ✓）

id 从 `dev.aircontrol.daemon`（jpackage 拿包名当的 ✗）换成 `com.aircontrol.server.mac.zhaoyu` ✓，
而 id 是 **DR 的一半** ✓ ⇒ **系统眼里这是另一个应用** ✗ ⇒ 升级到这一版要**重新授权一次** ✓
（录屏 ＋ 辅助功能 ✓，一次性 ✓）。想彻底不再折腾：**把 Developer ID 证书装上** ✓ ——
之后系统认的是「**团队 ＋ bundle id**」✓，升级、重建都稳 ✓✓。
## 9. 开通 Apple 开发者账号之后：签名与公证凭据怎么拿（脱敏记录 ✓ 2026-09-29）

> ⚠️ **本节所有值都是占位符** ✓ —— 真实 Team ID / 密钥 / 密码**绝不写进仓库** ✗
> （`references/`、`build/`、`*.p12`、`*.p8`、`AuthKey_*` 都不该出现在 `git status` 里 ✓）。

### 8.1 为什么值得开（对 macOS 的直接好处）

| | 自签名 / ad-hoc（默认 ✗） | **Developer ID ＋ 公证** ✓ |
|---|---|---|
| 重启、重建、升级后 | 可能**要重新授权** ✗（DR 里是 cdhash ✓） | ✅ 不用（DR 里是证书 ✓） |
| Gatekeeper | "未验证开发者"，要右键打开 ✗ | ✅ 双击直接开 |
| "开关亮着却黑屏"（`rc=5`） | 常见 ✗ | ✅ 不会 |

### 8.2 开通（个人 Individual，$99/年）

1. 前置：一个**开了双重认证**的 Apple ID ✓、法定姓名（英文/拼音 ✓）、英文地址 ✓、手机号 ✓、可付美元的卡 ✓（**App Store 余额不可用** ✗）；
2. 打开 <https://developer.apple.com/programs/enroll/> ✓ ⇒ 登录 ✓ ⇒ Entity Type 选 **Individual** ✓；
3. 填信息 ⇒ 同意协议 ⇒ **付款** ⇒ 等审核（通常 **24~48 小时** ✓）；
4. 通过后：**Team ID** 在 <https://appstoreconnect.apple.com> → **Membership** ✓（10 位，形如 `ABCDE12345` ✓）。

⚠️ 个人账号的 App Store **销售者名称 = 你本人姓名** ✓（想显示公司名要走 Organization ＋ D-U-N-S ✓）；
⚠️ **每年续费** ✓（过期 ⇒ 证书失效、已上架 App 下架 ✗）。

### 8.3 签名证书（Developer ID Application）

```
Xcode → Settings…(⌘,) → Accounts → 左下 + → Apple ID → 登录（密码 + 双重认证，只能本人输 ✓）
   → 选中你的 Team → Manage Certificates… → 左下 + → Developer ID Application ✓
```

导出给构建机 ✓：

```bash
# 钥匙串访问 → 右键那条证书 → 导出 → 存成 .p12（设一个导出密码 ✓）
security import AirControl-DeveloperID.p12 -k ~/Library/Keychains/login.keychain-db -T /usr/bin/codesign
security find-identity -v -p codesigning          # 应能看到 "Developer ID Application: 你的名字 (ABCDE12345)"
rm -f AirControl-DeveloperID.p12                  # ⭐ 导入后立刻删掉临时文件 ✓
```

校验：

```bash
codesign -dv --verbose=2 AirControl.app | grep -E "Authority|TeamIdentifier"   # 不再是 adhoc ✓
spctl -a -vv AirControl.app                                                    # 公证后应写 Notarized Developer ID ✓
```

### 8.4 公证（notarize）两种凭据（**都可单独撤销** ✓，比账号密码安全 ✓）

**A. App Store Connect API Key（推荐 ✓ 适合 CI ✓）**
<https://appstoreconnect.apple.com> → Users and Access → Integrations → App Store Connect API → `+`
⇒ 下载 `.p8`（**只能下一次** ✗）＋ 记下 **Key ID** 与 **Issuer ID** ✓，放到：

```
~/.appstoreconnect/private_keys/AuthKey_XXXXXXXXXX.p8     # chmod 600 ✓，目录 700 ✓
```

```bash
xcrun notarytool submit AirControl-Server-macOS-Apple-Silicon-v0.2.3.dmg \
  --key ~/.appstoreconnect/private_keys/AuthKey_XXXXXXXXXX.p8 \
  --key-id XXXXXXXXXX --issuer 00000000-0000-0000-0000-000000000000 \
  --wait
xcrun stapler staple AirControl-Server-macOS-Apple-Silicon-v0.2.3.dmg
```

**B. App 专用密码（更省事 ✓）**
<https://appleid.apple.com> → 登录与安全 → App 专用密码 → 生成 ✓（形如 `abcd-efgh-ijkl-mnop` ✓）

```bash
xcrun notarytool store-credentials aircontrol-notary \
  --apple-id "you@example.com" --team-id ABCDE12345 --password "abcd-efgh-ijkl-mnop"
xcrun notarytool submit <文件> --keychain-profile aircontrol-notary --wait
xcrun stapler staple <文件>
```

### 8.5 泄露了怎么办（都能补救 ✓，但代价不同 ✗）

| 泄露的东西 | 怎么处理 | 影响面 |
|---|---|---|
| **API Key / App 专用密码** | 后台**一键撤销重建** ✓ | ⭐ 不影响任何已发布的 App ✓ |
| **Developer ID 证书（.p12 ＋ 密码）** | 证书页 **Revoke** ⇒ 重新生成 ⇒ 重签重发 ✓ | ⚠️ 吊销会让**尚未安装**的用户联网校验失败 ✗ ⇒ 尽快轮换 ✓，别只删不换 ✗ |
| Apple ID 密码 | 立刻改密码 ✓（会踢掉所有会话 ✓） | 双重认证下风险有限 ✓，但别把密码交给任何工具 ✗ |

### 8.6 本项目现状（如实记 ✓）

- `scripts/pack-daemon-jpackage.sh`：已接**优先序**——`AIRCONTROL_CODESIGN_IDENTITY` ✓ → 钥匙串里的 `AirControl Local`（自签名 ✓）→ 都没有才退回 **ad-hoc** ✓（默认行为不变 ✓）；
- ⏭ **待接**：有 Developer ID 时走它 ＋ 自动 `notarytool submit` ＋ `stapler staple`（判据：`spctl -a -vv` 打出 `Notarized Developer ID` ✓）；
- ⏭ **待接**：iOS 目标（本仓目前**没有** iOS target ✗ —— 见 `docs/roadmap.md` 的对应条目 ✓）。

### 8.7 绝对不要做 ✗（这一节是给未来的自己和 AI 看的）

1. 别把任何密钥/密码/Team ID 写进仓库、写进命令行历史、写进截图 ✗；
2. 别让别人（包括 AI）替你输 Apple ID 密码 ✗ —— 需要登录时，**本人输** ✓；
3. 别用"第三方签名服务"当发布渠道 ✗（那类靠系统漏洞 ✓，随时失效 ✓）；
4. 别在 `.p12` 导出后忘了删 ✓（脚本里已经有 `rm` ✓，人工操作时也要记得 ✓）。
