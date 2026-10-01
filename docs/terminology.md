# 术语约定：只有两种叫法

## 规矩

| 指谁 | 一律叫 | 不许再出现 |
|---|---|---|
| 跑在电脑上那一侧（服务、Server服务端窗口、采集、注入…） | **Server服务端**（简称 **Server**） | Server服务端 ✗、Server服务端 ✗、Server服务端 ✗、Server服务端窗口 ✗ |
| 跑在手机上那一侧（App、界面、通道…） | **Client客户端**（简称 **Client**） | Client客户端 ✗、Client客户端 ✗、Client客户端 ✗、Client客户端 ✗ |

**判据就一条**（2026-09-30 用户定 ✓）：**按"这段代码/这句话站在哪一侧"选词** ✓ ——
站在**电脑侧**看对面 ⇒ 对面是 **Client客户端**；站在**手机侧**看对面 ⇒ 对面是 **Server服务端**。

## 不动的词（它们不是"指哪一侧"）

| 词 | 为什么不动 |
|---|---|
| **终端**（terminal） | 是"终端模拟器 / tmux 会话"的意思 ✓，不是"某一侧" ✓ |
| **远端**（remote） | networking 的通用词 ✓ |
| **端到端**（end-to-end） | 测试术语 ✓ |
| **大端 / 小端**（big/little endian） | 字节序 ✓ |
| **两边 / 对方** | 在**两侧视角混着写**的地方（尤其 `docs/` ✓），`对方`比硬套角色名更准 ✓ —— 它在代码里按目录分了：`daemon/` 里指 Client客户端 ✓，`app/`+`client/` 里指 Server服务端 ✓ |

## 怎么防止漂回去

* 新增文案**照着上表写** ✓；
* 改动之后跑一遍自检（下面这段，粘进终端即可）✓ —— 它会对全仓扫角色名残留并打印计数 ✓：

```bash
python3 - <<'PY'
import re, pathlib, collections
bad = collections.Counter()
for r in ['app','daemon','client','core','term','scripts','docs']:
    for f in pathlib.Path(r).rglob('*'):
        if not f.is_file() or f.suffix not in ('.kt','.kts','.m','.h','.swift','.md','.sh','.rb','.java','.txt'): continue
        if any(x in str(f) for x in ('/build/','/.git/','/dist/')): continue
        try: t = f.read_text(encoding='utf-8', errors='ignore')
        except Exception: continue
        for w in ['Server服务端','Server服务端','Client客户端','Client客户端','Client客户端','对方','两边','Client客户端','Server服务端窗口']:
            c = t.count(w)
            if c: bad[w] += c
        bad['独立Server服务端'] += len(re.findall(r'(?<![A-Za-z])(?<!Server)Server服务端', t))
        bad['独立Client客户端'] += len(re.findall(r'(?<![A-Za-z])(?<!Client)Client客户端', t))
print(dict(bad) if bad else '✓ 角色名清零')
PY
```

⚠️ **批量替换时必须守的两条**（都是踩出来的 ✓）：
1. **只改注释整行 ＋ 引号/反引号里面** ✗ —— **绝不要**用"行尾 `//` 注释"这种规则 ✓：
   它在 **URL 里的 `//`** 上会误判 ✓（`https://…` ✗），把好几行代码**粘成一行** ✗✓
   （实测一次弄坏十多个文件 ✓，行数掉了几十行 ✓）；
2. **落盘前先比行数** ✓ —— 改完的行数**必须与改前一致** ✓，不一致就**别写** ✓；
   另外 `read_text()/write_text()` 会**把 CRLF 变成 LF** ✗✓ ⇒ 必须用
   `open(..., newline='')` ✓（`docs/roadmap.md` 是 CRLF ✓）。
