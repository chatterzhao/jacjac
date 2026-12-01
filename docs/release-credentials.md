# 发版凭据与上传：怎么配、配在哪、下次怎么再来一遍

> **这份文档是【脱敏】的** ✓ —— **所有真值（证书指纹、口令、token、专用密码）都不在文档里** ✗，
> **只写「它是什么形状」「它在哪」「谁生成它」** ✓。
>
> 写作时间：2026-10-01／02（用户苹果开发者账号审核通过那天 ✓）。
> 当时完成到：**证书已建 ✓ ／ 5 个 secret 已配 ✓ ／ iOS 的 ipa 已打通 ✓ ／ 差最后一个专用密码 ✗**。
>
> **2026-11-30 现状更新** ✓：`MACOS_NOTARY_PASSWORD` 已于 10-02 补齐 ⇒ **六个 secret 全齐** ✓；
> `security find-identity -v -p codesigning` 能看到 `Developer ID Application: quan zhao (N2566Z4264)` ✓；
> `release.yml` 的签名＋公证链路已接好 ✓。**本机仍没有 notary profile** ✓
> ——GitHub secret 只写不可读 ✗，钥匙串里也没有现成 profile ✗ ⇒ 本地打包默认不公证 ✓（见 §9）。

---

## 0. 一句话总览

```
macOS 那条路：Developer ID 证书 → 导出 .p12 → base64 → 6 个 GitHub secret → 打 tag → CI 签名+公证
iOS   那条路：Apple Distribution 证书 → xcodebuild archive → exportArchive → .ipa → 上传 App Store Connect
```

**两条路用的【不是同一张证书】** ✓，别搞混：

| | macOS（Server服务端） | iOS（Client客户端） |
|---|---|---|
| 证书类型 | **Developer ID Application** | **Apple Distribution** |
| 用途 | 商店外分发（dmg / zip） | App Store 上架 |
| 还要什么 | 公证（notarization）凭据 | App Store Connect 的 app 记录 |
| 谁在做 | **CI**（打 tag 触发） | **本机**（目前没有 CI 那一步） |

**Team ID：`N2566Z4264`** —— ⚠️ **它不是秘密** ✓：
它**印在每一份已发布产物的签名里** ✓（`codesign -dv` 一看就有 ✓），
**所以本文档留着它** ✓（**留着才有用** ✓，不然照着重做时还得去别处找 ✓）。

**本文档里没有的东西** ✗（**脱敏的正是这些** ✓）：
**私钥 / p12 本体 / 任何口令 / App 专用密码 / token / 证书指纹** ✓。
**它们只活在【GitHub 的加密 secret】和【你的钥匙串】里** ✓。

---

## 1. 六个 secret（macOS 用）

**配在哪**：仓库 `chatterzhao/jacjac` → Settings → Secrets and variables → Actions ✓。

| 名字 | 是什么 | 形状 | 谁生成 | 当时怎么来的 |
|---|---|---|---|---|
| `MACOS_CERTIFICATE` | **Developer ID 证书（含私钥）的 p12，base64 后** | base64 文本，约 15–16 KB | 你（导出） | `security export` → `base64 -i` |
| `MACOS_CERTIFICATE_PWD` | 导 p12 时设的那个口令 | 任意字符串 | 你（导出时设） | 当时用了**临时口令** ⚠️（**值不在本文档里** ✗，见 §5 待办） |
| `MACOS_KEYCHAIN_PWD` | CI 上建**临时钥匙串**用的口令 | 随便一串随机 | 生成者无所谓 | 脚本里现生成的 28 位随机 |
| `MACOS_NOTARY_APPLE_ID` | 你的 Apple ID | 邮箱 | 固定 | 就是账号那个邮箱（**不在本文档里** ✗） |
| `MACOS_NOTARY_PASSWORD` | **App 专用密码**（不是账号密码 ✗） | `xxxx-xxxx-xxxx-xxxx`（16 位带横杠） | **只能你去苹果生成** | ✅ **10-02 已补配**（只确认存在 ✗，值不可读 ✓；见 §6） |
| `MACOS_NOTARY_TEAM_ID` | Team ID | 10 位大写字母数字 | 固定 | **`N2566Z4264`**（★ 这个不是秘密 ✓，见下方说明 ✓） |

⚠️ **这六个是「要么齐、要么照旧」** ✓：CI 那一步是**纯增量** ✓ ——
**没配就打个没签名的** ✓（和以前一样 ✓），**配了才走签名＋公证** ✓。**不会因为缺一个就把构建搞挂** ✓。
（但「有 5 个缺 1 个」会**静默退回没签名** ✗ ⇒ **配完务必 `gh secret list` 数一遍 6 行** ✓。）

**怎么配**：见 §4 的命令 ✓。**⚠️ 一定要带 `env -u http_proxy …`**（§3 有原因 ✓）。

---

## 2. 证书：怎么建的（在 Xcode 里点出来的）

**前提**：Xcode → Settings → Apple Accounts 里那个账号要显示 **"quan zhao ／ Developer Team"** ✓。
⚠️ 它一度显示的是 **"quan zhao (Personal Team)"** ✗ —— **那是缓存** ✓，
**把 Apple Accounts 那一页打开、点进团队详情，它自己就刷成付费团队了** ✓（**全程没重新输密码** ✓）。

**建证书**：
```
Xcode → Settings → Apple Accounts → 账号 → 点团队 → Manage Certificates…
  → 左下角 [+]  → 选类型
```
**两个都要建** ✓：
- **`Developer ID Application`** ← macOS 用
- **`Apple Distribution`** ← iOS 用

**判据**（别只看 Xcode 那个列表 ✓ —— 它显示的是"服务端有什么" ✗）：
```bash
security find-identity -v -p codesigning
# 期望看到 "Developer ID Application: quan zhao (N2566Z4264)"
```

⚠️ **一个当时没解开的疑点** ✗：`Apple Distribution` 那张在钥匙串里 ✓、
`openssl` 看它 EKU 是 `Code Signing` ✓，**但它不出现在 `find-identity -p codesigning` 里** ✗
（多半是私钥没配对上 ✗）。**—— 而它【不影响 iOS** ✓**】**：
`xcodebuild -exportArchive -allowProvisioningUpdates` 自己把描述文件配好了 ✓，导出的 ipa 签名是对的 ✓。

---

## 3. 踩过的坑（**下次直接绕** ✓）

### 3.1 ⚠️ 本机 `http_proxy` 指着【一个不工作的代理】

```
http_proxy  = http://127.0.0.1:7890
https_proxy = http://127.0.0.1:7890
all_proxy   = socks5://127.0.0.1:7890
```
**症状**：`gh` 报 **`failed to authenticate via web browser: Post "https://github.com/login/device/code": EOF`** ✗，
`gh auth status` 报 **`The token in keyring is invalid`** ✗
—— **看起来像 token 坏了 ✗，其实 token 好好的 ✓。**

**量的办法**（**别猜** ✓）：
```bash
nc -z 127.0.0.1 7890                      # 端口有没有人听
curl -s -o /dev/null -w "%{http_code}\n" --noproxy '*' https://api.github.com   # 绕开代理直连
```
**当时结果**：端口**有人听** ✓ 而 curl 走它返回 `000` ✗；**绕开直连 ⇒ `200`** ✓。

**解法**：**给 `gh` 和 `curl` 摘掉代理** ✓：
```bash
env -u http_proxy -u https_proxy -u all_proxy -u HTTP_PROXY -u HTTPS_PROXY -u ALL_PROXY gh …
```
（`git push` 走 SSH ✓，**一直不受影响** ✓ —— 这就是"push 好好的、gh 却不行"的原因 ✓。）

### 3.2 ⚠️ 导出私钥【必然弹授权框】，而这是【只有人能过的一关】

```bash
security export -k ~/Library/Keychains/login.keychain-db -t identities -f pkcs12 -P '<口令>' -o out.p12
```
**它会弹**：「security 想要从你的钥匙串中导出密钥…请输入"登录"钥匙串的密码」✗。
**⇒ 这一步【别让 AI 去输密码** ✗**】** ✓。
**⚠️ 弹框里选「始终允许」比「允许」省事** ✓ —— 导出会连着问**三次** ✓
（Apple Development／Apple Distribution／Developer ID Application 各一次 ✓）。

### 3.3 ⚠️ macOS 上没有 `timeout`

`timeout 30 cmd` ⇒ `bash: timeout: command not found` ✗。
**替代**：`cmd & sleep 20; kill %1` ✓（或者装 coreutils 用 `gtimeout` ✓）。

### 3.4 ⚠️ **别把口令写进命令行**

`security export -P '<口令>' …` ⇒ **口令会出现在 `ps` 里** ✗（谁都能看 ✓）。
**当时就是踩了这个** ✗✓ —— 事后才发现的 ✓。
**替代**：`security` 没有从文件读口令的选项 ✗ ⇒ 只能**短时间存在变量里** ✓，
或者干脆**导出完立刻换一次口令** ✓。

### 3.5 ⚠️ 提交信息里的反引号会被 shell 吃掉

`git commit -m "… \`app/iosApp/iosApp/Info.plist\`：0.2.3 → 0.2.5 …"`
⇒ **双引号里的反引号 = 命令替换** ✗ ⇒ 它**真去执行了那个路径** ✗
⇒ **提交信息里那几行【被替换成空】✗**（本仓已踩第 2 次 ✓）。
**替代**：**`git commit -F <文件>`** ✓，别用 `-m` 拼长文本 ✓。

### 3.6 ⚠️ 拿截图像素点界面时，记得它是 **2 倍图**

本机屏幕 `1470×956` 点 ✓，而截图是 `2940×1912` 像素 ✓。
**窗口截图同理**：窗口 `710×452` 点 ⇒ 截图 `1420×904` ✗✓。
**用 `osascript` 拿窗口的 position／size 换算** ✓，别按截图坐标直接点 ✗。

### 3.7 ⚠️⚠️ 那份 p12 里【混着别的团队的身份】✗ —— CI 那句过滤【不能删】✗✓

**`security export -t identities` 是【全量导出】✗** —— 它把钥匙串里**所有的**身份都装进去 ✓。
**实测那份 p12 里有三个** ✓：

```
· Apple Development: …@<邮箱域> (<别的团队 ID>)
· Developer ID Application: quan zhao (N2566Z4264)      ← ★ 要的是这个
· Apple Distribution: quan zhao (N2566Z4264)
```

**⇒ 所以 CI 里那句【必须带过滤】✓**（`release.yml` 第 257 行 ✓）：

```bash
# ✅ 对的写法（现状 ✓）
SIGN_ID="$(security find-identity -v -p codesigning "$KEYCHAIN" \
  | sed -n 's/.*"\(Developer ID Application: [^"]*\)".*/\1/p' | head -1)"

# ❌ 千万别简化成这样 —— 它会挑到【第一个】，也就是那个别的团队的 ✗✓
SIGN_ID="$(security find-identity -v -p codesigning "$KEYCHAIN" | head -1)"
```

**⚠️ 这条是【实测出来的** ✓✓**】**：我在本机照 CI 走了一遍 ✓，
**先用简化写法 ⇒ 挑到 `Apple Development: …(<别的团队 ID>)` ✗ ⇒ 签出来的不是 Developer ID ✗**；
**换成 CI 那句原话 ⇒ 挑对了 ✓、真签上了 ✓**（`Authority=Developer ID Application: quan zhao (N2566Z4264)` ✓）。

### 3.8 ⚠️ AppleScript 的 `click at` 常常【是空点】

`click at {x, y}` 报成功 ✓ 而界面**纹丝不动** ✗。
**当时换成驱动的真 CGEvent 点击才生效** ✓。
**判断"到底点上了没"**：**截图 / 看窗口标题** ✓ —— 别信命令的返回值 ✓。

---

### 3.9 ⚠️ 跑 iOS 那套 UI 测试配方时，踩到三个坑 ✗✓（2026-10-01 实测 ✓）

**配方在 `app/iosApp/README.md`** ✓（**"十几轮换来的，别再重新踩"** ✓）——
**而那三步是照抄会失败的地方** ✗：

```bash
# ① ❌ 配方原样：shell 会把 * 展开成一串 jar ✗ ⇒ java 把第二个 jar 当主类 ✗
java -cp daemon/build/install/daemon/lib/* dev.aircontrol.daemon.MainKt service ...
#    报：找不到或无法加载主类 daemon.build.install.daemon.lib.annotations-24.0.1.jar
# ✅ 加引号，让 java 自己去展开（它支持 classpath 里的 * ✓）：
java -cp "daemon/build/install/daemon/lib/*" dev.aircontrol.daemon.MainKt service ...

# ② ❌ xcrun 不在 $DEVELOPER_DIR 底下 ✗ —— 它在 /usr/bin/xcrun ✓
"$DEVELOPER_DIR/usr/bin/xcrun" simctl shutdown "$U"     # → No such file or directory ✗
# ✅ 直接写 xcrun（DEVELOPER_DIR 已经 export 了，它会自己去读 ✓）：
xcrun simctl shutdown "$U"

# ③ ❌ 后台/脚本里不设 JAVA_HOME ✗
#    报：Unable to locate a Java Runtime ✗
# ✅ export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
```

⚠️ **②那个尤其阴** ✗✓：**它静默失败** ✗ ⇒ **模拟器根本没重启** ✗
⇒ **`cfprefsd` 那个坑就没被绕开** ✗（**而配方里明明写着"必须重启"** ✓）——
**看起来全跑完了、测试还 PASS ✗，实际少了一整步** ✓。

### 3.10 ⚠️⚠️ 「测试 PASS」不等于「验到了」✗✓ —— 一个活标本

**同一次跑（2026-10-01 ✓）**：
```
xcodebuild test … testScrollToConnectFormAfterFillNewCode
  → ** TEST SUCCEEDED ** ✓   （114 秒 ✓，附件也照样生成了 ✓）

而现实是 ✗：
  · 服务端 daemon-out.log / service.log 里  fps 【0 次 ✗】，/screen 那条【一次都没有 ✗】
  · 那张附件（docs/evidence/2026-10-01-iOS连接页卡住…png ✓）显示：
    还停在【设置 → 修改连接】那页 ✗（地址/端口/PIN 都对 ✓ —— 播种生效了 ✓）
    ⚠️ 而【键盘弹着 ✗】—— 底下那个「连接并保存」被它挡住了 ✗
⇒ **app 从没进过控制台** ✗ ⇒ **画质那三个 chip 根本没出现** ✗ ⇒ **点在空处** ✓
```

**⇒ 判据（`@Nfps`）依然【没拿到 ✗】** ✓ —— **而原因不是"屏幕锁着"** ✗，
**是那条测试的连接步自己没走通** ✗。

**教训** ✓：**"测试绿"只能证明"它跑到头了"** ✗ ——
**判据得【另找一个测试之外的地方】去读** ✓（**这次是服务端日志 ✓，一读就穿了 ✓**）。

## 4. 下次再来一遍：命令清单

```bash
# ── ① 建证书（GUI，见 §2）─────────────────────────────
#    Xcode → Settings → Apple Accounts → 团队 → Manage Certificates… → [+]

# ── ② 核证书 ────────────────────────────────────────
security find-identity -v -p codesigning
#   期望: "Developer ID Application: quan zhao (N2566Z4264)"

# ── ③ 导 p12（⚠️ 会弹授权框，要人来点）────────────────
security export -k ~/Library/Keychains/login.keychain-db \
                -t identities -f pkcs12 -P '<口令>' -o ~/devid.p12
base64 -i ~/devid.p12 -o ~/devid.p12.b64

# ── ④ 验这份 p12 真能用（不弹框）──────────────────────
KC=/tmp/ktest.keychain-db; security create-keychain -p test /tmp/ktest.keychain-db
security unlock-keychain -p test /tmp/ktest.keychain-db
security import ~/devid.p12 -k /tmp/ktest.keychain-db -P '<口令>' -T /usr/bin/codesign
security find-identity -v -p codesigning /tmp/ktest.keychain-db
security delete-keychain /tmp/ktest.keychain-db

# ── ⑤ 配 secret（⚠️ 必须 env -u … 绕代理）──────────────
R=chatterzhao/jacjac
env -u http_proxy -u https_proxy -u all_proxy gh secret set MACOS_CERTIFICATE     --repo $R < ~/devid.p12.b64
env -u http_proxy -u https_proxy -u all_proxy gh secret set MACOS_CERTIFICATE_PWD --repo $R --body '<口令>'
env -u http_proxy -u https_proxy -u all_proxy gh secret set MACOS_KEYCHAIN_PWD    --repo $R --body "$(openssl rand -base64 24)"
env -u http_proxy -u https_proxy -u all_proxy gh secret set MACOS_NOTARY_APPLE_ID --repo $R --body '<你的 Apple ID>'
env -u http_proxy -u https_proxy -u all_proxy gh secret set MACOS_NOTARY_PASSWORD --repo $R --body 'xxxx-xxxx-xxxx-xxxx'
env -u http_proxy -u https_proxy -u all_proxy gh secret set MACOS_NOTARY_TEAM_ID  --repo $R --body 'N2566Z4264'

# ── ⑥ 数一遍：必须 6 行 ───────────────────────────────
env -u http_proxy -u https_proxy -u all_proxy gh secret list --repo $R

# ── ⑦ iOS：归档 → 导出 ipa ───────────────────────────
bash scripts/pack-ios-archive.sh                    # → build/release-ios/iosApp.xcarchive
xcrun xcodebuild -exportArchive \
  -archivePath build/release-ios/iosApp.xcarchive \
  -exportPath /tmp/iosout \
  -exportOptionsPlist /tmp/export-opts.plist \
  -allowProvisioningUpdates
#   /tmp/export-opts.plist 内容见 §7

# ── ⑧ iOS：上传（⚠️ 要专用密码；app 记录要先在 App Store Connect 建好）──
xcrun altool --upload-app -f /tmp/iosout/iosApp.ipa -t ios \
  --apiKey '<key id>' --apiIssuer '<issuer id>'      # 或 --username/--password 走专用密码

# ── ⑨ 发 macOS：合 main → 打 tag → CI ────────────────
git checkout main && git merge release/0.2
git tag v0.2.x && git push origin v0.2.x
```

---

## 5. 待办与遗留（**如实记** ✗）

1. ⚠️ **`MACOS_CERTIFICATE_PWD` 用的是临时口令** ✗（**十几个字符、可猜的那种** ✓；**具体值不在本文档里** ✗）。
   **它只活在 GitHub 的加密 secret 里** ✓，但**强度不够** ✓ ⇒ 想换就重导一次 p12 ＋ 重配那两行 ✓。
2. ⚠️ **`MACOS_KEYCHAIN_PWD` 我没留副本** ✗ —— **这是有意的** ✓（CI 自己会解 ✓）。
3. ⚠️ **`xcodebuild` 的 `DEVELOPER_DIR`** ✓：
   本机 `xcode-select -p` 还指着 `/Library/Developer/CommandLineTools` ✗
   ⇒ **`xcodebuild` 直接报错** ✗。
   **当时的解法是每条命令前设 `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer`** ✓。
   **永久修好要 sudo** ⚠️（**AI 没去碰密码** ✗）：
   ```bash
   sudo xcode-select -s /Applications/Xcode.app/Contents/Developer
   ```
4. ⚠️ **iOS 没有 CI** ✗：`.github/workflows/release.yml` 的 matrix 只有四个平台
   （macos-arm64／macos-x64／linux-x64／windows-x64 ✓），**没有 iOS** ✗
   ⇒ **iOS 的归档与上传目前是【本机手工那一步】✓**。
5. ✅ **App Store Connect 的 app 记录：已经建好了** ✓（2026-10-01 ✓）
   ```
   名称     AirControl
   平台     iOS
   主要语言  简体中文
   套装 ID   com.aircontrol.client.ios.zhaoyu   ← ★ 【下拉里直接就有】✓
   SKU      aircontrol-ios-zhaoyu
   用户访问权限  完全访问权限
   ```
   ⚠️ **那个 App ID 【不是在这页注册的** ✓**】** —— **Xcode 打归档时顺手建好了** ✓
   （`xcodebuild -exportArchive -allowProvisioningUpdates` 那一步 ✓）
   ⇒ **门户里不用再手动注册一遍** ✓。

   ⚠️ **建的时候踩了两个小坑** ✓：
   · **单选按钮（「完全访问权限」）点圆圈点不中** ✗ ⇒ **点它的【文字】** ✓ 才选得上
   · **建完那页还是「无 App」✗** —— **是没刷新** ✓（`⌘R` 一下就有了 ✓）
     ⚠️ 而这台机器 **Safari 的「允许 Apple 事件中的 JavaScript」是关的** ✗
     ⇒ **`do JavaScript` 那条路走不通** ✗，**用 `⌘R`** ✓。
6. ⚠️ **iOS 画质三档【还是没验到 ✗】—— 而拦路虎换了** ✗✓（2026-10-01 复盘 ✓）
   原来记的是「**屏幕锁着 ⇒ 采不到帧 ⇒ 服务端不打 `@Nfps`** ✗」✓ ——
   **这次屏幕【是解锁的 ✓】（实测能截图 ✓），照配方跑了一遍（见 §3.9／§3.10 ✓），
   结论变了** ✓：**那条 UI 测试【自己连接那步就没走通** ✗】——
   **app 停在「设置 → 修改连接」页 ✗，键盘挡住了「连接并保存」** ✗。
   ⇒ **接下来要修的是【测试的连接步** ✗**】**（先把键盘收掉再点 ✓），
   **不是"等解锁"** ✓。
   ⚠️ **而这件事【不挡 macOS 发版** ✓**】** ✓ —— 它只是那本"搬了没接上"的账上最后一条 ✓。

---

## 6. 卡在哪（现状，2026-11-30）

**发布链路已经不卡了** ✓：`MACOS_NOTARY_PASSWORD` 已补齐 ✓，六个 secret 全在 ✓，
`release.yml` 打 tag 时会自己建临时钥匙串、存 `AirControlCI` profile、签名＋公证＋staple ✓。

**本地打包仍然只验不公证** ✓，原因不是账号、也不是证书，而是**本机钥匙串里没有 notary profile** ✗：

| 东西 | 在哪 | 本机能不能直接读到 |
|---|---|---|
| Developer ID 证书 | 登录钥匙串 ✓（`find-identity` 可见） | 能 ✓ |
| Apple ID / 专用密码 / Team ID | **GitHub Actions secret** ✓（只写不可读 ✗） | 不能 ✗ |
| notary profile | 还没在本机建 ✗ | 不能 ✗ |

⇒ 要给**本地产物**公证，只能由持有专用密码的人在本机建一次 profile（§9）；
机器里"有开发者账号"只解决了证书那一半 ✗，专用密码是另一半 ✓。
⚠️ 生成 App 专用密码属于**账号安全设置的变更**，不应由 AI 代操作 ✓ —— 需要本人去
`https://account.apple.com` →「登录与安全」→「App 专用密码」→ `+` 生成一次 ✓。

---

## 7. `/tmp/export-opts.plist`（iOS 导出选项）

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>method</key>            <string>app-store-connect</string>
    <key>teamID</key>            <string>N2566Z4264</string>
    <key>signingStyle</key>      <string>automatic</string>
    <key>uploadSymbols</key>     <true/>
    <key>stripSwiftSymbols</key> <true/>
    <key>destination</key>       <string>export</string>
</dict>
</plist>
```

---

## 8. 判据汇总（**验过的算验过，没验的写没验** ✓）

| 项目 | 状态 | 判据 |
|---|---|---|
| 付费团队在 Xcode 里可见 | **已实测** ✓ | 团队详情显示 `quan zhao ／ Developer Team`（不是 Personal Team） |
| Developer ID 证书可用 | **已实测** ✓ | `find-identity -v -p codesigning` 列出它 |
| p12 能导进别的钥匙串 | **已实测** ✓ | 临时钥匙串 `4 identities imported` ＋ 列出有效身份 |
| 6 个 secret 已配（2026-11-30 复核） | **已实测** ✓ | `gh secret list` 列出 `MACOS_NOTARY_PASSWORD` 等 6 行；⚠️ 值不可读 ✗，只确认"存在" |
| iOS 归档能出 | **已实测** ✓ | `build/release-ios/iosApp.xcarchive`，来源 `main @ f018e141` |
| iOS ipa 能出且签名对 | **已实测** ✓ | ipa 里 `Authority=Apple Distribution: quan zhao (N2566Z4264)`、`get-task-allow=false` |
| macOS CI 的【签名】那段 | **已实测** ✓ | 本机照 CI 原样走：建钥匙串 ✓ 导入 p12 ✓ partition-list ✓ 挑身份 ✓ **真签出一个 `Authority=Developer ID Application: quan zhao (N2566Z4264)`** ✓ |
| macOS CI 的【公证】那段 | **凭据齐、未在本轮真跑** ✓/⚠️ | 六个 secret 全在 ✓、`release.yml` 已接 `store-credentials`＋`stapler` ✓；本轮没打 tag，所以没实测 `Accepted` ✗ |
| 本机 notary profile | **未建** ✗ | 钥匙串里查不到 `notary` 项；GitHub secret 只写不可读 ⇒ 本地打包默认不公证 ✓ |
| iOS 上传 App Store | **没验过** ✗ | 专用密码已配 ✓，但本轮没上传；app 记录已在 ✓ |
| App Store Connect app 记录 | **已实测** ✓ | 页面列出 `AirControl ／ iOS 1.0 准备提交`，套装 ID 是 `com.aircontrol.client.ios.zhaoyu` ✓ |

---

## 9. 本机公证 profile（本地产物用，怎么建）

> **一条命令的引导入口**：[macos-dev-bootstrap.md](macos-dev-bootstrap.md) ＋
> `scripts/bootstrap-macos-dev.sh.example`。它会自动判断有没有开发者账号/证书，
> 把本节的手工步骤串成一条命令；**本节保留逐条原理**，改脚本前先读这里。

发布走 CI 不需要这一步 ✓；**只有"在本机打一份要公证的 dmg"才需要** ✓。
前提：Developer ID 证书已在钥匙串 ✓（否则公证必被拒 ✗），并已拿到 App 专用密码 ✓。

**先查再建，别重问密码** ✓：profile 一旦建好就长期有效，`bootstrap` 脚本每次先用
`history --keychain-profile` 探它；能拉到历史就**直接复用** ✓，只有报
`No Keychain password item found` 才走创建 ✓。所以"又提示输 App 专用密码"通常说明
profile 没建成功或名字换了，不是每次都要输 ✓。

**App 专用密码是什么 / 哪来**（用户最容易卡住的点）：它是苹果为"登录 apple.com 的应用"
单独生成的 16 位密码（`xxxx-xxxx-xxxx-xxxx`）✓，**不是** Apple ID 登录密码 ✗，
也**不能自己编** ✗。生成：`https://account.apple.com` → 登录 →「登录与安全」→
「App 专用密码」→ `+`，标签随便填 ✓。前提账号已开两步验证，否则看不到入口 ✓。
密码**不要写进命令行** ✗（`ps` 里能看到 ✓），用 `read -s` 从标准输入读 ✓：

```bash
# ① Apple ID 与专用密码只在内存里，不落盘、不回显
read -rp 'Apple ID: ' NOTARY_ID
read -rsp 'App 专用密码（xxxx-xxxx-xxxx-xxxx）: ' NOTARY_PW; echo

# ② 存成钥匙串 profile（Team ID 不是秘密，可明文）
xcrun notarytool store-credentials AirControlNotary \
  --apple-id "$NOTARY_ID" --team-id N2566Z4264 --password "$NOTARY_PW"
unset NOTARY_ID NOTARY_PW

# ③ 验 profile 真能用：能拉到历史记录才算通（别只看 store 命令的退出码）
xcrun notarytool history --keychain-profile AirControlNotary | head -10

# ④ 本地打包带上它；脚本会 submit --wait、读 status、staple 并 validate
AIRCONTROL_NOTARY_PROFILE=AirControlNotary \
  bash scripts/pack-daemon-jpackage.sh 0.2.10 --type dmg
```

⚠️ profile 验通要看**真实退出码 + 报文关键字**，不能 `history | awk` ✓ —— 管道会把
`history` 的退出码换成 `awk` 的 0 ✗，协议 403 会被当成功（**实测过的假绿** ✗）。
`history` 在协议未签/过期时退出码 1，报文含 `403 ... agreement ... expired` ✓；
`bootstrap` 脚本的 `verify_profile` 已按这条拦下 ✓。报这个错说明**凭据是对的**
（对照：profile 不存在时报 `No Keychain password item found`，不是 403 ✓），
只需账号持有人去 `https://developer.apple.com/account` 接受最新协议后重跑 ✓。

⚠️ 三道判据（脚本注释里也写了 ✓）：`submit` 输出里必须是 **`status: Accepted`** ✓
（`notarytool` 在 `Invalid` 时照样返回 0 ✗，只看退出码会假绿 ✗）；`stapler validate` 通过 ✓；
在一台没装过的机器上双击能开 ✓。
⚠️ 若 `xcrun notarytool` 找不到：本机 `xcode-select -p` 指着 CommandLineTools ✗，
用 `/Applications/Xcode.app/Contents/Developer/usr/bin/notarytool` 绝对路径即可 ✓。

---

## 搜索关键词

发版凭据 / 六个 secret / MACOS_CERTIFICATE / MACOS_NOTARY_PASSWORD / App 专用密码 /
Developer ID Application / Apple Distribution / p12 导出 / security export / 钥匙串授权 /
Xcode Manage Certificates / Personal Team 缓存 / Team ID N2566Z4264 /
http_proxy 挂掉 / gh token invalid 是假的 / EOF device code /
altool upload-app / exportArchive / allowProvisioningUpdates / app-store-connect /
DEVELOPER_DIR / xcode-select / 反引号吃提交信息 / 2 倍图坐标 / AppleScript click at 空点
