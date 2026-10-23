# 局域网自动发现

> 2026-10-23 落地。目标：手机和电脑在同一个 Wi-Fi 时，**不用手抄 IP/端口**。

## 1. 它是什么、不是什么

- **是**：Server服务端每隔约 2 秒往局域网广播一条小 JSON；Client客户端在设置里点
  「搜索附近的电脑」，8 秒内收包、列出机器；点「用这台」把地址/端口/证书指纹填进连接表单。
- **不是**：不是"发现即连接"。广播包**不带连接码**，点完仍要输入电脑上显示的连接码；
  第一次连接还要在电脑上点「同意」。发现只解决"地址是什么"，不解决"你有没有被授权"。

## 2. 为什么不用 mDNS / Bonjour

mDNS 要三端各一套实现（JVM 的 JmDNS、Android 的 NsdManager、iOS 的 NWBrowser），
为了一个"机器 + 端口 + 指纹"的小列表引入三份平台代码，漂移成本高于收益。
UDP 广播在 JVM 端只有几十行、Android 端只有 `DatagramSocket`，**一份协议、两端各自十行解析**，
反而更容易守住。

代价：广播不跨网段；某些企业 Wi-Fi 会隔离客户端（AP isolation）；iOS 端暂未接。
这些都在下面写明，不做"看起来能用其实收不到"的按钮。

## 3. 协议

- 端口：**47823/UDP**（App 侧 `DISCOVERY_PORT`、Server 侧 `DiscoveryBeacon.PORT`，两边各写一次）
- 频率：约 2 秒一次
- 目标地址：`255.255.255.255` ＋ 每个网卡的子网广播地址（只取 IPv4）
- 包体（UTF-8 JSON）：

```json
{"kind":"aircontrol","v":1,"name":"书房的 Mac","ws":8080,
 "wss":8443,"fp":"AB:CD:…","ver":"0.2.7"}
```

| 键 | 含义 |
|---|---|
| `kind` | 固定 `aircontrol`；不是这个一律丢弃 |
| `v` | 协议版本，当前 `1`；不认识就丢弃（不猜） |
| `name` | 机器名（取 hostname，最长 64 字符） |
| `ws` | 明文 WebSocket 端口（必有） |
| `wss` | 加密端口（没开 TLS 就没有这个键） |
| `fp` | 证书 SHA-256 指纹（没开 TLS 就没有） |
| `ver` | Server服务端版本 |

**`host` 不在包里**：接收端用 UDP 包的**源地址**当 host。多网卡（有线 + Wi-Fi + Tailscale）时，
这样拿到的才是"从手机这个网络看过去"的那一个地址；让服务端自己猜 IP 一定会猜错其中一张网卡。

**包里没有、也绝不允许有连接码 / PIN / token**（`DiscoveryBeaconTest` 有一条断言专门盯这个）。

## 4. 安全边界

| 担心 | 现在的答案 |
|---|---|
| 广播泄露连接码？ | 不。包体只有名字/端口/指纹/版本。 |
| 伪造广播把人骗去连别的机器？ | 点「用这台」只填地址；连接仍要连接码，第一次还要电脑上点同意。证书指纹来自广播，**不是**可信来源 —— 真正的信任仍由"人在电脑上核对连接码 + 点同意"完成。 |
| 广播能被用来扫描内网？ | 它只广播自己的存在，不回应探测；Client 只收不发。 |
| 谁都能看到这台机器？ | 是，同一广播域内。名字会暴露；介意的话可以在系统层关掉 UDP 47823，或用 `--ws-port` 之外的隔离网络。后续可加"不在广播里写名字"的开关。 |

> 一句话：**发现是"便利层"，授权是"安全层"；两者不混。**

## 5. 平台支持

| 平台 | 状态 | 说明 |
|---|---|---|
| Server服务端（JVM） | ✅ | `DiscoveryBeacon` 随 `DaemonServer.start()` 起停（`try/finally`），`wait=false` 的测试里随 start 返回即停。 |
| Client客户端 Android | ✅ | `DiscoveryScanner`（`DatagramSocket`）＋ 设置页「附近的电脑」；手动点搜索，8 秒自动停。 |
| Client客户端 iOS | 🟡 | POSIX UDP 实现已写好并**编译通过**，但运行时测试暂时被 `iosSimulatorArm64Test` 的 Kuikly cinterop 链接挡住；`discoverySupported = false`，界面**不显示**搜索按钮，等模拟器/真机手测跑通再打开。 |

## 6. 界面

设置 → 连接 Server服务端 → 展开 → + 新建连接：

- 「附近的电脑」：搜索 / 正在搜索 / 结果列表 / 重新搜索；
- 每行：机器名、`host:实际端口 · 加密/明文`、「用这台」；
- 点「用这台」：切到 IP 表单，填 host、端口（加密时填 wss 端口）、指纹；PIN 留空等用户输入；
- 底部一句："发现不等于能连：还要输入电脑上显示的连接码；第一次连接还要在电脑上点「同意」。"

## 7. 验证到哪一步（都跑过）

| 判据 | 结果 |
|---|---|
| 真 daemon 广播 | ✅ 本机起 `--ws-port 18083`，Python 在 `0.0.0.0:47823` 收到 `{"kind":"aircontrol","v":1,"name":"Mac","ws":18083,"ver":"0.2.7"}`（源 `192.168.43.199`）。 |
| 包字段契约 | ✅ `DiscoveryBeaconTest`：键/值对得上、没开 TLS 时 wss/fp 不出现、包里没有 pin/code。 |
| App 解析器 | ✅ `DiscoveryProtocolTest` 6 条：正常包、TLS 包、host 用源地址、坏包全 null、name 回退、key 去重。 |
| Android 扫描器真收包 | ✅ `DiscoveryScannerTest`（JVM 单元测试）：起真 socket → 本机发 UDP → 3 秒内回调拿到并解析。 |
| 界面全链路 | ✅ 模拟器：设置 → 展开 → 新建连接 → 搜索 → 注入广播包 → 列表出现「valid Mac / 127.0.0.1:18443 · 加密」→「用这台」→ IP 表单填入 18443 + 完整指纹，按钮变成「还差：连接码还没填」。 |

**没验到的**（如实写）：
- 模拟器 NAT 收不到宿主机的广播，所以"真广播 → 模拟器列表"这一跳是用**注入 UDP 包**代替的；
  真手机 + 真 Wi-Fi 的这一跳还需要一次真机手测。
- iOS：POSIX UDP 代码已编译进 framework，但**运行时没跑通** ——
  `iosSimulatorArm64Test` 链接时报 `_com_tencent_kuikly_IsCurrentOnContextThread` 未定义
  （test 二进制没链 Kuikly cinterop 原生库；app framework 能链）。
  ⇒ 先 `discoverySupported = false`，不给用户一个没验过的按钮。
- AP isolation / 企业 Wi-Fi 的广播屏蔽未测。

## 8. 测试手法（下次不用重新摸索）

```bash
# 1) 起 daemon，然后在宿主机监听广播
python3 - <<'PY'
import socket
s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM)
s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1)
s.bind(('0.0.0.0',47823)); print(s.recvfrom(4096))
PY

# 2) 模拟器里收不到宿主广播时，注入一个包到 App 的扫描端口
FP=$(python3 -c 'print(":".join(["AB"]*32))')
adb shell "printf '%s' '{\"kind\":\"aircontrol\",\"v\":1,\"name\":\"valid Mac\",\"ws\":18083,\"wss\":18443,\"fp\":\"$FP\",\"ver\":\"0.2.7\"}' | timeout 2 nc -u -w1 127.0.0.1 47823"
```

> `nc` 收 UDP 会等到超时；用 `timeout 2` 包住，别让它把 adb 卡住。

## 9. 下一步

1. iOS：`NWBrowser` 扫 `_aircontrol._udp` + 服务端 Bonjour 注册（或继续用 UDP，Kotlin/Native 的 BSD socket）。
2. 结果列表「上次连过」标记 / 一键重连（复用已有 token，不再输码）。
3. 广播里加一个可关闭名字的选项（隐私）。
4. 真手机 + 真 Wi-Fi 的一次手测（AP isolation / 多网卡）。


## 10. iOS 实现状态（2026-10-23）

代码在 `app/shared/src/iosMain/.../discovery/Discovery.ios.kt`：

- `socket(AF_INET, SOCK_DGRAM)` → `SO_REUSEADDR` → `bind(0.0.0.0:47823)`；
- `SO_RCVTIMEO=1s`，`dispatch_async` 到全局队列循环 `recvfrom`；
- 源地址用 `sockaddr_in.sin_addr.s_addr` 按网络字节序拼成 dotted quad；
- 解析复用 commonMain 的 `DiscoveryProtocol`，回调再由页面 `postToKuikly`。

**为什么还没打开**：编译通过，但 `iosSimulatorArm64Test` 链接失败：

```
Undefined symbols: _com_tencent_kuikly_IsCurrentOnContextThread
```

这是测试二进制没把 Kuikly cinterop 的原生库链进来（app framework 可以）。
在模拟器/真机手测确认“能收到广播并回调”之前，`discoverySupported = false`，
iOS 仍走扫码/手填 —— **不拿一个没验过的按钮冒充功能**。

下一步（iOS）：
1. 用 Xcode 起 `iosApp`，在模拟器里点「搜索附近的电脑」，宿主机发一条广播；
2. 或修 test target 的 Kuikly cinterop 链接，让 `iosSimulatorArm64Test` 能跑；
3. 跑通后再把 `discoverySupported` 改回 true，并补一张截图。
