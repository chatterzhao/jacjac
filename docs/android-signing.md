# Android 发布签名：现状、风险与迁移计划

> 2026-10-23 审计。结论先说：**当前公开的 0.2.6 APK 是 Android Debug 证书签的**。
> 这不是“能不能装”的问题，而是“以后还能不能更新、密钥丢了怎么办”的问题。

## 1. 证据

```bash
apksigner verify --print-certs AirControl-Client-Android-v0.2.6.apk
# Signer #1 certificate DN: C=US, O=Android, CN=Android Debug
# SHA-256: 558bee156a62d1d1060ae70035f03c49fd80c3de9e8057cb0db59445cb853312
```

- `app/androidApp/build.gradle.kts` **没有 `signingConfigs`**；
- `scripts/release.sh` 文档示例直接拿
  `app/androidApp/build/outputs/apk/debug/androidApp-debug.apk` 发布；
- 所以 0.2.6（以及更早）的公开 APK 都是 `~/.android/debug.keystore` 签的。

## 2. 为什么现在不能直接换 release key

Android 的覆盖安装要求**签名证书一致**。客户端从 0.2.7 起还会**自己比对**
当前 App 与下载 APK 的证书（`docs/update-installer.md` §7）：

- 0.2.6（debug 证书）→ 0.2.7（新 release 证书）会被系统拒绝；
- 我们自己的更新器也会提前返回 `SIGNATURE_MISMATCH`，并丢弃安装包。

结果：老用户**不能自动升级**，必须卸载重装——本机的 device token、历史都会丢。
这不是“换个 key 重签”能解决的，是 Android 的信任链设计。

## 3. 三个选项

| 选项 | 好处 | 代价 |
|---|---|---|
| A. 0.2.x 继续用现有 debug key | 老用户能无缝升级 | 密钥是公开默认口令；一旦丢失/泄露，整条更新链失守 |
| B. 现在换正式 release key | 生产级签名 | 0.2.6 用户必须卸载重装，且更新器会拒绝 |
| C. 0.2.x 用现有 key，1.0 换 release key + 明确迁移公告 | 兼顾连续性与长期安全 | 1.0 要做一次“卸载重装”迁移 |

**当前建议：A（短期）+ C（长期）**。0.2.7 不要临时换 key；先把
`~/.android/debug.keystore` 备份到安全位置，并在 1.0 前发迁移公告。
如果决定立刻走 B，必须同时改 `latest.json` 的更新说明和更新器文案，
明确告诉用户“需要卸载重装”，不能让它静默失败。

### 3.1 已做的保底动作（2026-10-23）

按 A（短期）执行前，先把 0.2.x 这枚 debug key **复制到仓库外**：

```bash
mkdir -p ~/.aircontrol/keys && chmod 700 ~/.aircontrol/keys
cp -p ~/.android/debug.keystore ~/.aircontrol/keys/debug.keystore
chmod 600 ~/.aircontrol/keys/debug.keystore
```

核对：

- 备份文件 SHA-256 与 `~/.android/debug.keystore` **完全一致**；
- `keytool -list -v` 的证书 SHA-256 仍是
  `55:8B:EE:…:85:33:12`（`558bee15…3312`），与公开 0.2.6/0.2.7 APK 一致；
- 备份**不在 git 里**，路径只在本文档记录；口令仍是 Android debug 默认口令，
  所以它只是“防丢”，不是“生产级密钥”。

**备份可用性实测（2026-10-23）**：用备份钥匙重签一份公开 0.2.7 APK：

```bash
apksigner sign --ks ~/.aircontrol/keys/debug.keystore \
  --ks-pass pass:android --key-pass pass:android \
  --out /tmp/r63-signed.apk AirControl-Client-Android-v0.2.7.apk
apksigner verify --print-certs /tmp/r63-signed.apk
scripts/check-apk-signer.sh /tmp/r63-signed.apk
```

结果：证书仍是 `CN=Android Debug`、SHA-256 `558bee15…3312`，
`check-apk-signer` 返回 **0**。⇒ 备份不仅能读，**确实能继续签出可覆盖安装的包**。

⚠️ 这枚 key 是公开默认口令，**不能当成长期安全边界**；1.0 仍按 C 换 release key
并做一次明确的“卸载重装”迁移公告。

## 4. 正式 release key 的最低要求（迁移时）

1. `keytool -genkeypair -keystore aircontrol-release.jks -alias aircontrol -keyalg RSA -keysize 4096 -validity 10000`；
2. 密钥库与口令放密码管理器/CI secret，**不进 git**；
3. `app/androidApp/build.gradle.kts` 加 `signingConfigs.release`（从环境变量读路径/口令）；
4. `assembleRelease` 后用 `apksigner verify --print-certs` 核对指纹；
5. 把新指纹写进本文件与发布说明；`latest.json` 里加 `signerSha256`（可选，客户端可校验）；
6. 1.0 的更新页明确写“签名升级，需卸载重装”，并提供数据导出/重新配对指引。

### 4.1 发布闸（2026-10-23 加）

`scripts/check-apk-signer.sh <apk>` 把上面这枚指纹钉死：

- 一致 → 0；
- 不一致 → 1，并打印期望/实际指纹与 `docs/android-signing.md` 的迁移说明；
- 没有 apksigner/Java/读不出证书 → 2（跳过，但明确警告）。

`publish-public.sh` 在过滤完产物后、真正上传前，对每个
`AirControl-Client-Android*.apk` 调用它；返回 1 直接中止发布。
故意迁移时才能设 `AIRCONTROL_ALLOW_SIGNER_CHANGE=1` 放行（会打印警告）。

实测：

```bash
scripts/check-apk-signer.sh /tmp/ac-0.2.6.apk              # ✅ 0，指纹一致
scripts/check-apk-signer.sh /tmp/updatefeed/app.other.apk  # ❌ 1，CN=Other 的指纹
AIRCONTROL_ALLOW_SIGNER_CHANGE=1 scripts/check-apk-signer.sh /tmp/updatefeed/app.other.apk  # ⚠️ 0
```

## 5. 这一轮没做什么

- **没有生成/更换 release key**（那会让 0.2.6 用户无法更新）；
- **没有把 debug key 打进仓库**；
- 没有改 `publish-public.sh` 的签名步骤——它现在只是打包已有 APK。

下一步是产品决策，不是代码能单方面决定的：要么接受 debug key 的连续性，
要么接受一次卸载重装。这个选择必须让用户知道。
