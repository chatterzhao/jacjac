# macOS 开发环境引导：模板入仓、生成脚本不进 git

> 一句话：**把「本机才知道的值」和「所有人都要走的步骤」分开**，
> 再用一条命令把分支、凭据、打包、验收串起来。这是其它项目也能照搬的模式。

## 1. 为什么要有这一份

苹果开发的卡点很少是"代码写不出来"，更多是**缺一样东西就卡住一整轮**：
证书没导入、Team ID 填错、专用密码没生成、notary profile 没建、公证结果假绿、
打完包不知道该不该公证、没有账号的人不知道还有没有路可走。

把这些写进文档只能靠人记得；本仓的规矩是**靠机器拦**。
[scripts/bootstrap-macos-dev.sh.example](../scripts/bootstrap-macos-dev.sh.example)
就是把"记得"变成"一条命令"：它自己判断有没有开发者账号，然后走对应路径。

## 2. 三个文件与分工

| 文件 | 进 git | 内容 |
|---|---|---|
| `scripts/bootstrap-macos-dev.sh.example` | **是** | 模板：完整流程 + `__占位符__`；一条命令的入口形状 |
| `scripts/bootstrap-macos-dev.sh` | **否**（`.gitignore` 精确点名） | AI/用户按本机填好后的可执行脚本；机器相关信息只留在这里 |
| `docs/macos-dev-bootstrap.md`（本文件） | **是** | 模式说明、两条路径的判据、移植办法 |

**为什么生成脚本必须忽略**：里面会有 Apple ID、Team ID、p12 路径、版本号等机器相关信息；
更关键的是"每个人各自生成一份"才不会把某台机器的配置混进仓库。
模板里的占位符是 `__APPLE_ID__` / `__TEAM_ID__` / `__NOTARY_PROFILE__` / `__P12_PATH__` / `__VERSION__`。

⚠️ **App 专用密码与 p12 口令永远不写进任何文件** ✓：脚本用 `read -s` 从终端读，
只读进内存，用完 `unset`。它们出现在命令行参数里会被 `ps` 看到 ✗。

## 3. 一条命令怎么用

```bash
# ① AI/用户从模板生成（本机文件，不进 git）
cp scripts/bootstrap-macos-dev.sh.example scripts/bootstrap-macos-dev.sh
# ② 把占位符填成本机值；不知道 Apple ID 就留空，运行时脚本会问
chmod +x scripts/bootstrap-macos-dev.sh

# ③ 之后每次都是这一条：交互选 1/2，或直接带参数
bash scripts/bootstrap-macos-dev.sh                 # 交互引导
bash scripts/bootstrap-macos-dev.sh with-account    # 有账号：签名 + 公证 + 装订
bash scripts/bootstrap-macos-dev.sh no-account      # 没账号：本地可打开的包
```

脚本会依次做：查平台 → 查 Developer ID 证书（必要时引导导入 p12） →
建/验 notary profile → `./gradlew :daemon:installDist`（**打包脚本的前置**，漏了会报
"没有 daemon/build/install/daemon/lib"） → 重打两个 dmg 路径 →
验 `codesign` / `stapler` → 询问是否安装。

## 4. 两条路径的判据

| 情况 | 脚本行为 | 通过判据 |
|---|---|---|
| **有开发者账号 + Developer ID 证书** | `read -s` 读专用密码 → `notarytool store-credentials --validate` → `history` 验 profile → 打包公证 → `stapler staple/validate` | 输出必须出现 **`status: Accepted`** ✓；`notarytool submit` 在 `Invalid` 时**仍返回 0** ✗，只看退出码是假绿 |
| **没有账号 / 不想办账号** | 明确说明"公证不可能，这是 Apple 的规定" → 用自签名/ad-hoc 打本地包 → 不设 `AIRCONTROL_NOTARY_PROFILE` | `codesign --verify --strict` 通过；安装后**右键 → 打开**即可；公开分发仍必须办账号 |

无账号路径不是失败路径：**本地开发、功能验证、真机联调都不需要公证**。
需要的是"系统别拦我"，靠右键打开或一次性的 `xattr -dr com.apple.quarantine <app>` 即可，
而不是去改系统 Gatekeeper 总开关。

## 5. 怎样移植到别的项目

1. 复制 `scripts/bootstrap-macos-dev.sh.example` 到你的仓库；
2. 只改五处占位符和 `repack()` 里的项目打包命令 / `verify()` 里的产物路径；
3. `.gitignore` 里**精确点名**生成的 `.sh`，不要用宽通配；
4. 把三条 shell 守卫的扫描范围扩到 `.sh.example` —— 模板也是会被执行的：
   - `check-shell-syntax.sh`：`FILES=(scripts/*.sh scripts/*.sh.example)`；
   - `check-shell-cjk-vars.sh`：额外 `glob('*.sh.example')`；
   - `check-shell-hazards.sh`：`find scripts -maxdepth 1 \( -name "*.sh" -o -name "*.sh.example" \)`。
5. 保留两条硬规矩：**密码只从 `read -s` 读**、**公证只认 `status: Accepted`**。

移植时最容易丢的是第 4 步：模板一旦不被守卫扫描，
"语法错 / `$VAR` 后紧跟中文 / 签完再改 plist" 这类坑会原样复制过去。

## 6. 本仓的相关实现

- 模板：[scripts/bootstrap-macos-dev.sh.example](../scripts/bootstrap-macos-dev.sh.example)
- 凭据细节与 secret 清单：[release-credentials.md](release-credentials.md) §9
- 发布路径与假绿案例：[distribution.md](distribution.md)
- 验证口径：[verification-handbook.md](verification-handbook.md)
