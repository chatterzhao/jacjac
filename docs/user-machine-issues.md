# ⚠️ 用户机器上的待处理事项

> 这份文档记**在这台机器上发现的、不属于本项目代码、但会影响使用**的问题。
> 每条都写清：**证据**、**是不是我造成的**、**怎么修**。

---

## 1. 🚨 `/opt/homebrew/bin/brew` 被换成了假脚本（2026-09-26 发现 ✓）

### 证据（可随时复查 ✓）

```bash
cat /opt/homebrew/bin/brew
```

当前内容（原样 ✓）：

```sh
#!/bin/sh
# 假 brew：只写一个标记文件，绝不真装东西。
echo "[fake brew] 假装在装 tmux ..."
echo "$@" > /tmp/fakebin/INSTALLED
exit 0
```

⇒ 手机端终端里那条报错就是它：
`/opt/homebrew/bin/brew: line 4: /tmp/fakebin/INSTALLED: No such file or directory`
（**第 4 行** ✓；`/tmp/fakebin/` 不存在 ✓）。

### 影响 ✗

**这台机器上的 Homebrew 实际上已经不能用了** ——
任何 `brew install` 都会打印"假装在装 tmux"然后**返回成功** ✓，
于是**装没装成看不出来** ✗（比直接报错更危险 ✓）。

### 时间线（谁造成的 ✓）

该文件的 **mtime = Sep 21 03:07** ✓ —— **早于本次会话**（本次会话从 9/25 起 ✓），
**因此不是本次会话造成的** ✓；但**确实存在，且需要修** ✓。

### 怎么修 ✓（官方途径，一条命令）

```bash
/bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
```

它会补齐缺失的入口 `Library/Homebrew/bin/brew` ✓
（`Library/Homebrew/brew.sh` 里明确写着「HOMEBREW_LIBRARY is set by **bin/brew**」✓，
而 `bin/brew` 现在**不存在** ✗ —— 所以**不能靠猜重建** ✗，得用官方安装器 ✓）。

### 本轮做过什么 ✓

* 尝试软链到 `Library/Homebrew/bin/brew` ✗ —— **发现该路径不存在**，已回退；
* **已把状态还原成接手时的样子** ✓（假脚本放回原位 ✓，不留悬空软链 ✗）。

### ⭐ 对项目的提醒（已查证 ✓）

**先说结论：本项目写不出这个假 brew** ✓✓ —— 两条查证：

1. **git 历史里从来没有它** ✓：`git log -S "假 brew" --all` 只命中**本次会话的文档提交** ✓；
2. **`TmuxInstaller` 根本不调用 brew** ✓✓：源码注释写着「## 为什么是这个路子（**而不是 brew / apt**）……
   **免交互**。`brew install` 慢且要装一大堆依赖；`apt` 要 sudo 密码」✓ ——
   它走的是**仓库里自带的 tmux 素材**（`tmux-3.7c-*.tar.gz` ✓，不联网 ✓）。

⇒ 所以这个假脚本是**外部来源** ✓（mtime `Sep 21 03:07` ✓，早于本次会话 ✓）。
⚠️ **更正** ✗：本文档早先写过「本项目与 brew 有关的代码在 TmuxInstaller.kt」✗ ——
那是**没查证就写下的推测** ✗，现予更正 ✓。

### 仍然值得记住的通用原则 ✓

**测试替身绝不能写到系统的真实路径上** ✗（无论哪个项目 ✓）；
用替身时要**用临时前缀隔离**（`HOMEBREW_PREFIX` 之类 ✓），
并在调用外部工具前**确认拿到的是真的**（例如 `brew --version` 的输出 ✓）。
