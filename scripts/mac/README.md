# macOS 验证工具（手工测试用 ✓）

这两个是**判据器** ✓ —— 不是产品的一部分 ✓，是"怎么知道它真的成了" ✓。

| 工具 | 干什么 | 怎么用 |
|---|---|---|
| `axread.swift` | **让目标 App 自己报告内容** ✓✓（macOS 版的"记事本自读" ✓ —— 读 `AXTextArea` 的 `AXValue` ✓）。不靠剪贴板、不靠肉眼 ✓ | `swiftc -O axread.swift -o axread && ./axread`（默认读 TextEdit ✓） |
| `cursorpos.swift` | **读当前光标位置** ✓（判断"注入到底动没动" ✓） | `swiftc -O cursorpos.swift -o cursorpos && ./cursorpos` |

**为什么要有它们** ✓（2026-09-26 的教训 ✓）："不能用"和"**测不出来**"长得一模一样 ✓ ——
这一轮半的时间都花在**测量**上，而不是功能上 ✓。所以判据器本身也要留在仓库里 ✓、也要能被审 ✓。

**打字闭环的标准做法** ✓（实测通过 ✓）：
```bash
printf '' > /tmp/actarget.txt && open -a TextEdit /tmp/actarget.txt   # 安全靶窗口 ✓
open -a TextEdit && lsappinfo info -only name $(lsappinfo front | head -1)   # ⚠️ 必须先核实它在最前面 ✓
python3 scripts/acws.py 127.0.0.1 18080 <pin> "click 0.322 0.295"    # 点进文本框 ✓
python3 scripts/acws.py 127.0.0.1 18080 <pin> "text AC-HELLO-2026"   # 打字 ✓
./axread                                                              # 让它自己报告 ✓
```
⚠️ **第一次失败的原因值得记** ✓：TextEdit 没被激活（最前面是 Safari ✗）→ 字符全打进了 Safari ✗、
TextEdit 里当然是空的 ✓。**Server服务端是往"当前焦点窗口"打字的** ✓ —— 所以"先点一下目标"这一步**不能省** ✓
（Client客户端那句「点进对方的输入框，再在这里打字」✓ 就是这个意思 ✓，写得没错 ✓）。
