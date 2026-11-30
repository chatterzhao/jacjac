# 一份代码、两个平台打包、发到同一个 Release

> 用户 2026-09-29 的要求原话：
> 「**主要是看未来，怎么在 windows、macos 测试通过后，一份代码分别在不同系统上打包
> 同一个版本并发布到 github 和 gitee 的公开仓库 aircontrol。注意不是 jacjac 仓库。**」

这份文档**只回答这一件事** ✓ —— 而且要回答到"照着敲就能做对"的程度 ✓。
分支模型本身在 [CONTRIBUTING.md §3.1](../CONTRIBUTING.md) ✓，这里不重复 ✓；
"发正式版还差哪几件"在 [release-formal.md](release-formal.md) ✓。

---

## 0. 一句话版

```
① 代码在 develop 上攒够 ⇒ 切 release/<版本> 冻结
② 两台机器各自【只构建、先不发布】同一份 release/<版本>：
     Windows  → 出 AirControl-Server-Windows-x64-v<版本>.msi
     macOS    → 出 AirControl-<版本>-macos11+-silicon.dmg（＋ Linux zip，若在 mac 上打）
     Android  → 出 aircontrol-app-android-<版本>.apk
③ 把三份产物收进**同一个目录**
④ 在那个目录上跑**一次** publish-public.sh ⇒ 同时写 GitHub + Gitee 的公开仓 aircontrol
⑤ 核一遍（附件 / 两个站 / latest.json / 检查更新）
```

⭐ **第 ③ 步是这条流程的命门** ✓ —— 不是"两台机器各发一次" ✗（那样会互相顶掉 ✓，
见 §3 的两条实测机制 ✓）。

---

## 1. 公开仓是哪个（**用户特意强调过** ✓）

| 角色 | 仓库 | 说明 |
|---|---|---|
| **源码仓**（public） | `chatterzhao/jacjac`（origin）/ `zhaoquan/jacjac`（gitee） | 日常开发、`feat/*`、`develop`、`main` 都在这儿 ✓ |
| ⭐ **公开分发仓** | **`chatterzhao/aircontrol`（GitHub）＋ `zhaoquan/aircontrol`（Gitee）** | **用户下载的地方** ✓ —— Release 附件 + `latest.json` + 用户文档 ✓ |

⚠️ **两者不是一个仓** ✗：`scripts/release.sh` 里那句 `PUBLIC_REPO="${AIRCONTROL_PUBLIC_REPO:-chatterzhao/aircontrol}"`
说的就是"发到哪儿" ✓。**源码一行都不会进公开仓** ✓（`publish-public.sh` 里有源码泄漏检查 ✓）。
⭐ **用户的原话**：「发到 github 和 gitee 的公开仓库 **aircontrol**。注意**不是 jacjac** 仓库」✓
—— 所以核对发布结果时，要看的也是 `aircontrol` 那边的 Release ✓，不是 `jacjac` ✓。

---

## 2. 分支怎么用（gitflow，2026-09-28 起）

```
main                <- 只放已发布的里程碑。只有 release/* 和 hotfix/* 合进来。
  ^
develop             <- 日常集成分支。两条平台线往这里合。
  ^
line/macos-linux    <- 这台 Mac 长期干活的那条线（必须含 develop 的一切）
line/windows        <- 那台 Windows 长期干活的那条线（同上）
  ^
feat/<主题> fix/<主题> diag/<主题>   <- 短期分支，用完即删
＋ release/<x.y>（里程碑冻结，发完删）  hotfix/<主题>（急修，同时合回 main 和 develop）
```

**守卫盯着整条链** ✓：`scripts/check-branch-flow.sh`（已接进 `check-all.sh` ✓）——

```bash
main ⊆ develop ⊆ 每条平台线      # 判据是 merge-base --is-ancestor，不是比文件内容
```

它红了就 `git merge develop` ✓，别绕 ✓。**这条守卫在 Windows 上也真的会跑** ✓
（本地没有 `develop` / `line/macos-linux` 时它会退到 `refs/remotes/origin/*` ✓ ——
这条是 2026-09-27 修的 ✓，之前它在 Windows 上恒打"跳过"并绿 ✓）。

---

## 3. ⚠️ 为什么必须"收齐产物再发一次"（**两条实测机制** ✓）

`publish-public.sh` 对两个站的更新语义**不一样** ✓，而它们凑起来决定了你**只能发一次** ✗：

| 站 | 重复发布时 | 后果 |
|---|---|---|
| **GitHub** | `gh release upload --clobber` ⇒ **同名覆盖** ✓ | 第二次发布如果**产物少了** ⇒ 那个 Release 的附件**就只剩少的那些** ✗（前一次多传的不见了 ✓） |
| **Gitee** | **同名跳过**（`Gitee 无附件级删除接口` ✓） | 第二次多传的**会补上** ✓；但**改不了**已经在的那份 ✗ |

⇒ ⭐ **结论**：
* **各平台各发一次 ✗** —— 后发的那次会把前一次在 GitHub 上的附件顶掉 ✓（用户看到"某个平台没了" ✓）；
* **收齐一次发 ✓** —— 一次调用里所有附件都在 ✓，两个站都完整 ✓。

⚠️ 另外两条与"发"有关的、值得先知道的：

* **rc 是预发布** ✓：版本号带 `-` 后缀（`1.0.0-rc1` ✓）⇒ 会自动加 `--prerelease` ✓
  **且不写 `latest.json`** ✓（否则手机上"检查更新"会把 rc 推给所有人 ✗）；
* **`latest.json` 只在正式版写** ✓，而它和文档是**推到公开仓**的 ✓ ——
  所以"手机上能查到新版本"这件事的判据在**公开仓的 `latest.json` 里** ✓，不在本地 ✓。

---

## 4. 照着做（**里程碑一次完整流程**）

### 4.1 冻结（在 Mac 上，或任意一台）

```bash
git fetch origin --prune
git checkout -b release/0.2 develop        # 从 develop 切，不是从 main
scripts/bump-version.sh 0.2.0-rc1          # 一次改三处版本号（app / daemon / client）
git commit -am "release: 0.2.0-rc1"
git push origin release/0.2
```

> ⚠️ **从这一刻起 `release/0.2` 上只进修复** ✓，不进新功能 ✓（那是冻结的意思 ✓）。

### 4.2 两台机器各自**只构建**

**在那台 Windows 上**（`line/windows` 的 worktree）：

```bash
git fetch origin --prune
git checkout release/0.2                   # 两台机器打的是同一个提交 ⇒ 同一份代码
# ✅ 先跑守卫（这一步不能省）
bash scripts/check-all.sh
# ✅ 只构建、不发布（--dry-run 就是"到此为止"）
scripts/release.sh 0.2.0-rc1 --dry-run --with-installer
#   产物：build/release/AirControl-Server-Windows-x64-v0.2.0-rc1.msi  + SHA-256SUMS
#   --with-installer 的意思是"这一版必须有安装器"：打不出来就当场失败，不许悄悄少一个
```

**在那台 Mac 上**：

```bash
git checkout release/0.2                   # 同一个提交
bash scripts/check-all.sh
scripts/release.sh 0.2.0-rc1 --dry-run --app <APK 路径>
#   产物：AirControl-Server-macOS-Apple-Silicon-v0.2.0-rc1.dmg
#         AirControl-Server-Linux-x64-v0.2.0-rc1.zip
#         AirControl-Client-Android-v0.2.0-rc1.apk
#         SHA-256SUMS
```

> ⚠️ **`--dry-run` 是必须的** ✗✓ —— 不加它就是**真发布** ✓。
> 而这里要的正是"先各自构建好、最后只发一次" ✓，所以两台都加 `--dry-run` ✓。
>
> ⚠️ **Windows 上不再产 zip** ✓（2026-09-27 起 ✓）：那边只有 `.msi` ✓。
> ⚠️ **macOS 上只产 dmg** ✓（zip 已停发 ✓，理由与 Windows 同：安装包是 zip 的超集 ✓）。

### 4.3 收齐产物（**关键一步**）

把两台的 `build/release/` 里那几份产物**集中到一个目录** ✓（比如 Mac 上
`~/ac-release-0.2.0-rc1/` ✓）：

```
AirControl-Server-Windows-x64-v0.2.0-rc1.msi                    ← Windows
AirControl-Server-macOS-Apple-Silicon-v0.2.0-rc1.dmg       ← macOS
AirControl-Server-Linux-x64-v0.2.0-rc1.zip       ← Linux
AirControl-Client-Android-v0.2.0-rc1.apk            ← Android
SHA-256SUMS（可选：会被重新生成 ✓）
```

> ⚠️ **别把两台的 `SHA-256SUMS` 一起拷过去** ✗ —— 那是**按目录内容重算**的 ✓，
> 发布脚本会自己生成一份完整的 ✓。

### 4.4 发一次（在那个收齐的目录上）

```bash
# 先预演：走完整条发布闸，但不推送
scripts/publish-public.sh 0.2.0-rc1 --dir ~/ac-release-0.2.0-rc1 --dry-run

# 正式发（这一步**真的会推** GitHub + Gitee 的 aircontrol 公开仓）
scripts/publish-public.sh 0.2.0-rc1 --dir ~/ac-release-0.2.0-rc1
```

### 4.5 核五条（**判据在对方，不在本地**）

```bash
# ① GitHub 附件齐不齐
gh release view v0.2.0-rc1 --repo chatterzhao/aircontrol

# ② Gitee 附件齐不齐（网页看一眼即可；API 要给 token）
#    https://gitee.com/zhaoquan/aircontrol/releases

# ③ latest.json 有没有**按预发布的规矩**保持不动（rc 不该改它）
curl -s https://raw.githubusercontent.com/chatterzhao/aircontrol/main/latest.json

# ④ 下载链接真的能下（挑 macOS 那条 —— 它的文件名带 + ，历史上踩过 Gitee 把 + 转成空格的坑）
# ⑤ 手机装正式版之后「检查更新」说了什么（正式版才该说"有新版"）
```

### 4.6 转正式版

```bash
scripts/bump-version.sh 0.2.0              # 去掉 -rc1
git commit -am "release: 0.2.0"
# 两台机器重新构建（同 4.2，去掉 -rc1）⇒ 收齐（同 4.3）⇒ 发一次（同 4.4）
# 这次是正式版 ⇒ 会写 latest.json ✓ 而且不带 prerelease 标记 ✓
```

### 4.7 合回

```bash
# release/0.2 -> main（打 tag）
git checkout main && git merge --ff-only release/0.2
git tag v0.2.0 && git push origin main && git push origin v0.2.0
# 再让 develop 与两条平台线都合上 main（守卫会盯着）
git checkout develop && git merge main && git push origin develop
# 最后删掉 release/0.2
git branch -d release/0.2 && git push origin --delete release/0.2
```

⚠️ **合回这一步不做完，守卫就会红** ✓ —— 而它红得有道理 ✓：
`main` 上那个 tag 对应的提交如果不在 `develop` / 平台线上 ✓，
下次在平台线干活就会**把它悄悄丢掉** ✓。

---

## 4.8 ⭐ 谁负责合并（**这一条是规矩，不是建议**）

```
平台线（line/windows / line/macos-linux）  ← 各机器自己推，谁开发谁推
        │
        │  ① 开发机：把自己的平台线推上去，**到此为止**
        │     git push origin line/windows && git push gitee line/windows
        │
        ▼
      develop                              ← ⭐ **只有项目负责人合**（他合、他推）
        │     git fetch origin --prune
        │     git checkout develop && git merge --ff-only line/windows
        │     git push origin develop
        │
        ▼
      release/<版本> → main → tag          ← 发版时才动，同样只有负责人动
```

**为什么平台线开发者不该自己合 develop** ✓（用户 2026-09-29 的原话：
「**你只是一个开发 Windows 分支的，按行业规矩谁负责合并到 develop**」✓）：

* `develop` 是**集成分支** ✓ —— 合进去意味着"这条线的东西我担保" ✓，
  而**担保要由看得见全貌的人做** ✓（那边还有 macOS / Linux / App / 前端几条线 ✓）；
* 平台线开发者**看不到"这一版整体是什么样"** ✓：他验的是自己那半边 ✓，
  而"这一版能不能发"是另一件事 ✓；
* 出问题时**责任链要清楚** ✓：`develop` 上的东西谁合的、谁负责回退 ✓。

⚠️ **本机提不了 PR** ✗✓（当时 `gh` 那个 token 看不见这个私有仓 ✓，实测 `gh api repos/…` 是 404 ✓；**2026-11-28 起源码仓已转 public** ✓，这条前提已变 ✓ —— 能不能提 PR 取决于 token 的仓库范围 ✓）
⇒ 于是交接就靠**"推自己的线 + 给负责人一份可核对的交接单"** ✓。

### 交接单（不用 PR API 也拿得到）

```bash
# 负责人要的那几件事：起点是什么、终点是什么、改了哪些文件
git request-pull origin/develop origin line/windows
```

它会打印：**起点提交**（`develop` 那个）✓、**终点提交**（我这条线的头 ✓）、
**13 个提交的标题** ✓、**逐文件的增删行数** ✓ —— 正好是一份 PR 描述 ✓。

### 负责人那一步（**FF-only，所以他那边不用解冲突**）

```bash
git fetch origin --prune
git checkout develop
git merge --ff-only line/windows     # 合不进去 = 我这边的线落后了，回给我，别硬合
git push origin develop
```

⭐ **`--ff-only` 是关键** ✓：它把"能不能干净合"变成一个**当场可判**的事实 ✓ ——
合不进去就说明我这条线没跟上 `develop` ✓（那正是 `scripts/check-branch-flow.sh` 在盯的事 ✓），
**该退回来让我先 `git merge develop`** ✓，而不是在负责人那边解冲突 ✗
（在自己线里解，别让别人替你解 ✓ —— CONTRIBUTING §3.1 第③步就是这么写的 ✓）。

⚠️ **合并归属这件事，项目文档与行业惯例目前不完全一致** ✗✓：
`CONTRIBUTING.md §3.1` 第④步写的是"**平台线验证通过后，才合进 `develop`**" ✓，
读起来像是"平台线的人自己合" ✓ —— 那是这个项目**两台机器两个人**的简化写法 ✓。
若要走"**只有负责人合**"这条更严的规矩 ✓，那 §3.1 与本节**要一起改** ✓
（并且可以在 GitHub 上给 `develop` 开分支保护 ✓，把"谁能推"变成机器管的 ✓）。
✅ **2026-09-29 负责人拍板了** ✓：走"**只有负责人合 `develop`**"这条更严的规矩 ✓，`CONTRIBUTING.md §3.1` 第④步已同步改掉 ✓（用户原话：「你只是一个开发 Windows 分支的，按行业规矩谁负责合并到 develop」）。
＋ 实操补一句：负责人那次合并**用 `--ff-only`** ✓ —— 合不进去就说明平台线落后了，**退回去让平台线先 `git merge develop`** ✓，而不是在 `develop` 上解冲突 ✗。若确实需要一次真合并（两边都有提交、且**没有任何冲突**），就在**专用分支**上合完、验完，再 `--ff-only` 落进 `develop` ✓（2026-09-29 合 `line/windows` 就是这么做的 ✓）。
⏭ 还可给 GitHub 上的 `develop` 开分支保护，把"谁能推"变成机器管的 ✓（未做）。

---

## 4.9 ⭐ CI 没就位时的标准动作（**远程把 Windows 那份打出来**）

> 用户 2026-09-29 的要求原话：
> 「**你看要 windows 打包 Windows，你看是哪一步你需要 ssh winos-c，之后在 D 盘 code 目录下的
> aircmd 目录内拉哪个分支，然后执行打包 msi，之后你用局域网地址发回来，然后一起发布到
> github、gitee 上。写成一个规范流程，以后只要 CI 没有就位就这样干**」
> ＋「**按 gitflow 规范来哦**」

**这一节就是那句话的可执行版** ✓ —— CI 一旦就位，这一节整段作废、回到 tag 触发即可 ✓。

### ⭐ 方向（**这条最容易搞反，先说死**）

```
        ┌──────────── 永远是 Mac 连 Windows ────────────┐
        │  Mac 上执行：ssh winos-c …                    │
        │  Windows **不主动连 Mac** ✗（也不往 Mac 推东西 ✗）│
        └───────────────────────────────────────────────┘

  ⭐ 谁打什么（两台各打各的，**最后只发一次**）：

    这台 Mac（macOS）   →  AirControl-Server-macOS-Apple-Silicon-v<版本>.dmg     （macOS 安装包）
                        →  AirControl-Server-Linux-x64-v<版本>.zip    （**Linux 包也归这台 Mac 打** ✓）
                        →  AirControl-Client-Android-v<版本>.apk    （Android）
    那台 Windows        →  AirControl-Server-Windows-x64-v<版本>.msi                 （Windows 安装包，**只能在 Windows 上打** ✓）

  ⚠️ 所以：**Linux 不是"Linux 机器打的"，是 Mac 上打出来的** ✓（jpackage/交叉打包在这台就能出 ✓）。
  ⚠️ 而 Windows 的 msi **必须在 Windows 上打**（jpackage 不能交叉编 ✓）⇒ 才有了下面②③两步。
```

### 前提（那台机器长什么样，实测）

```
ssh 别名     winos-c                （~/.ssh/config 里：100.98.221.122 / 用户 chatterzhao / 密钥 id_ed25519_win）
仓库目录     D:\code\aircmd
它那边的远端 origin = git@github.com:chatterzhao/jacjac.git
             gitee  = git@gitee.com:zhaoquan/jacjac.git
             ⚠️ 与 Mac 那边名字**不一样**（Mac 是 origin / gitee-mac）⇒ 命令别照抄错的 ✗
⚠️ 中文乱码  ssh 过去默认是 GBK ⇒ 中文输出会变成 `ͨ��` ✗。
             所以：**要么只发英文命令/看英文输出**，要么先 `chcp 65001` ✓
             （项目里 `scripts/check-child-io-charset.sh` 管的就是这一类 ✓）。
```

### 标准动作（六步，一格都不用想）

```bash
# ── ① 在 Mac 上冻结（gitflow）────────────────────────────────
git fetch origin --prune
git checkout -b release/0.2 develop          # 从 develop 切，不是从 main
scripts/bump-version.sh 0.2.0                # 一次改三处版本号
git commit -am "release: 0.2.0"
git push origin release/0.2 && git push gitee-mac release/0.2

# ── ② 让 Windows 那台拿到同一个提交（ssh 过去）──────────────
ssh winos-c "powershell -NoProfile -Command \"cd D:\code\aircmd; git fetch origin --prune; git checkout release/0.2; git log --oneline -1\""

# ── ③ 在那边**只构建**（--dry-run = 到此为止，不发布）────────
ssh winos-c "powershell -NoProfile -Command \"cd D:\code\aircmd; bash scripts/check-all.sh; scripts/release.sh 0.2.0 --dry-run --with-installer\""
#   产物：D:\code\aircmd\build\release\AirControl-Server-Windows-x64-v0.2.0.msi  ＋ SHA-256SUMS

# ── ④ 把 msi 收回来：**在 Mac 上拉**（scp 由 Mac 发起 ✓ —— 别搞反成那边推 ✗）──
mkdir -p ~/ac-release-0.2.0
scp winos-c:'D:/code/aircmd/build/release/AirControl-Server-Windows-x64-v0.2.0.msi' ~/ac-release-0.2.0/
#   ⚠️ 走 Tailscale（100.x）也行；同一 Wi-Fi 时可以直接用那边的**局域网地址**更快 ✓

# ── ⑤ Mac 这边也只构建，然后把产物收进**同一个目录** ────────
git checkout release/0.2
bash scripts/check-all.sh
scripts/release.sh 0.2.0 --dry-run --app <APK 路径>
cp build/release/AirControl-Server-macOS-Apple-Silicon-v0.2.0.dmg \
   build/release/AirControl-Server-Linux-x64-v0.2.0.zip \
   build/release/AirControl-Client-Android-v0.2.0.apk \
   build/release/SHA-256SUMS  ~/ac-release-0.2.0/

# ── ⑥ 在那个目录上**只发一次** ⇒ 同时写 GitHub + Gitee 的公开仓 ──
scripts/publish-public.sh 0.2.0 --dir ~/ac-release-0.2.0
#   然后核对：GitHub/Gitee 的 **aircontrol** 仓库（不是 jacjac ✗）附件齐不齐、
#   latest.json 指的版本对不对、手机「检查更新」说不说新版本 ✓
```

### ⚠️ 万一那台 Windows **连不上**（2026-09-29 真遇到 ✓）

```
现象：`ssh winos-c …` ⇒ `connect to host 100.98.221.122 port 22: Operation timed out` ✓
查法（一眼就定性）：
  tailscale status | grep desktop
    ⇒ `… windows  active; relay "nue"; **offline, last seen 10m ago**` ✓ ⇒ 机器关机/睡眠了 ✓
  ping -c 2 100.98.221.122 ⇒ 100% packet loss ✓（确认不是 SSH 单独的毛病 ✓）

⭐ 这时候**只有一个正确动作：不发** ✗ ——
   缺 msi 正是用户抱怨过的那件事 ✓（"gitee 上 windows 该打包的是 msi" ✓）。
   该做的：
     ① 本机该建的照建 ✓（dmg / linux zip / apk 都备好 ✓，放在一个"精选目录"里 ✓）
     ② 发布分支照推 ✓（`release/0.2.1` ✓）—— 姿态停在"**已备好、等 Windows**" ✓
     ③ **等那台回来了再补 msi ⇒ 然后只发一次** ✓
   ⚠️ 千万别为了"今天发出去了"而少一个包 ✗ —— 发布是个里程碑，宁可晚一天 ✓。
```
### 三个必须记住的判据

```
① **两台打的是同一个提交** ✓ —— 所以②里必须 `git checkout release/0.2` 并核对 `git log -1` ✓
② **一次发布** ✓ —— 两台都带 `--dry-run` ✓；`--with-installer` 表示"这一版必须有安装器"，
   打不出来就**当场失败** ✓（免得悄悄少一个包 ✗）
③ **核的是公开仓 `aircontrol`** ✓，不是源码仓 `jacjac` ✗（用户特意强调过 ✓）
```

### Gitee 令牌从哪来（本机实测）

```
发布脚本读 `GITEE_ACCESS_TOKEN` ✓（`check-release-assets.sh` / `prune-releases.sh` 都用它 ✓）。
本机的**单一来源**是 `~/.config/freely/credentials.env` ✓（那是另一个项目的凭据文件 ✓，
`publish-public.sh` 会提示"令牌取自那里" ✓）。

⭐ 2026-09-29 起，`~/.zshrc` 末尾**追加了一段带保护的导出** ✓：
  · 只读那一个变量、**不复制明文** ✓（那个文件一改，跟着变 ✓）
  · 已有值**不覆盖** ✓；文件不在**安静跳过** ✓（不动任何现有配置 ✓）
  · 追加前已备份 `~/.zshrc.bak-<时间戳>` ✓
  · 同时把那个凭据文件的权限从 644 收到 **600** ✓（里面是密钥 ✓）
判据：新开一个交互 shell，`echo ${#GITEE_ACCESS_TOKEN}` ⇒ **32** ✓（不打印明文 ✓）。
```

---

## 5. 急修（`hotfix`）

```bash
git checkout -b hotfix/0.2.1 v0.2.0        # 从**那个 tag** 切，不是从 develop
# 修 + 测
scripts/bump-version.sh 0.2.1
# 两台机器各自构建（4.2）⇒ 收齐（4.3）⇒ 发一次（4.4）
# 然后**同时**合回两边：
git checkout main    && git merge --no-ff hotfix/0.2.1 && git tag v0.2.1
git checkout develop && git merge --no-ff hotfix/0.2.1
git push origin main develop v0.2.1
```

⭐ **"同时合回 main 和 develop"** 就是 `check-branch-flow.sh` 在机器上盯的那句话 ✓ ——
**少合一边，守卫会红** ✓。

---

## 6. 这份文档的边界

```
✅ 已实测的：分支链条守卫（含它在 Windows 上真跑得起来 ✓）、publish-public.sh 的两站语义
   （GitHub --clobber / Gitee 同名跳过）、预发布不写 latest.json、rc 带 --prerelease、
   bump-version.sh、release.sh 的 --dry-run / --with-installer / --no-build、
   Windows 只出 msi（0.1.82 起 ✓）、macOS 只出 dmg
✅ 已对齐：CI（release.yml）的 Windows job 现在**也不打 zip**（2026-09-29 改 ✓）——
   那两步各带一句 `if: matrix.slug != 'windows-x64'` ✓，产物只有那个 msi ✓
   ⚠️ 但这条改动**没在 CI 上跑过**（CI 停着 ✓）：本地验的是新代码路径
   （`--vendor-only` ⇒ 0 个 zip + msi 里自检说 psmux 在 ✓）与 YAML 能解析 ✓
⚠️ 还没验过的：**"两台机器各构建一次、收齐、发一次"这条完整流程，还没端到端跑过一遍** ✗
   —— 它是照着两个站的真实语义推出来的 ✓（§3 那两条机制都是实测的 ✓），
     但**第一次真走的时候要盯紧 4.5 那五条** ✓。
```
