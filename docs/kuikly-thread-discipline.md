# 线程纪律：谁能在哪儿碰 Kuikly

这份文档只讲一条规矩，但它是**踩了三次坑**换来的。

## 一句话

**只在 Kuikly 自己的 context 线程上碰 Kuikly API。**
Android 的主线程不行；**随便哪条后台线程也不行**（2026-10-23 实测，见下）。

## 根因

Kuikly 的页面逻辑跑在**专用 KTV 线程**上，它的 `callNative` 里有：

```java
assert(!isMainThread());
```

所以在主线程调用任何 Kuikly API，断言直接失败 → **FATAL，进程崩掉**。
这不是"可能有问题"，是**必崩**，而且崩在一句看起来完全无害的调用上。

（出处：`KuiklyRenderActivity.onNewIntent` 的注释。项目里早就有人写清楚了 ——
这份文档的价值是把它从"某处的一个注释"变成"所有人都该知道的规矩"。）

## 哪些回调天生就在主线程上（所以危险）

| 来源 | 线程 | 后果 |
|---|---|---|
| `registerForActivityResult`（选图、扫码） | 主线程 | ❌ 在里面碰 Kuikly = 崩 |
| `onPostResume` / `onResume` 等生命周期 | 主线程 | ❌ 同上（试过，照样崩） |
| `onRequestPermissionsResult` | 主线程 | ❌ 同上 |
| WebSocket / Ktor / 文件 IO 的回调 | 后台线程 | ❌ **这个版本的 Kuikly 也校验 context thread**：`Callback function must create on context thread` / `observable must access on context thread`；不崩，但**状态更新被丢掉**（界面永远停在旧状态） |

## 正确做法 A：`postToKuikly { }`（应用内状态回调）

`app/shared/.../util/KuiklyThread.kt` 的 `postToKuikly` 就是干这个的：

- Android：`KuiklyRenderCoreContextScheduler.scheduleTask(0, block)`（排到 context 线程，**不是主线程**）；
- iOS：`com_tencent_kuikly_ScheduleContextTask` + 槽。

所以 `DeviceSession` 里所有 `session.onXxx = { … state = …; changed() }` 都必须包一层
`postToKuikly { }`。**不包不会立刻崩，但界面不更新** —— 这是 2026-10-23 那次
「daemon 都 TOKEN 了、手机还在正在连接」的根之一：
WS 读线程上改 `observable` 被校验丢掉，`markAuthorized` 的 READY 永远传不出去。

## 正确做法 B：放槽 + 轮询（平台桥 / 页面可能已销毁时）

```
平台侧（任意线程）          桥（共同持有）            Kuikly 侧（KTV 线程）
   计算结果  ────存放────▶  [结果槽]  ◀────轮询取走──── setTimeout 循环
```

- 平台侧只调 `deliver(result)`，它**只把结果放进槽**，不调用任何 Kuikly 代码。
- Kuikly 侧发起动作后，用**自己的** `setTimeout` 每 200ms 看一次槽。

这样**平台回调那条栈上一个 Kuikly API 都不出现**，从构造上就不可能崩。
副作用是行为等价：结果一样会到，只是晚 0～200ms。

参考实现：`image/ImagePick.kt`（`ImageBridge`）、`scan/QrScan.kt`（`ScanBridge`）。

### 为什么不用"丢到后台线程"

`DeepLink` 用的是这个：`Thread({ DeepLink.deliver(uri) }).start()`。它能用，
但**只在你能保证页面还活着时才安全**；页面已销毁时往旧 pager 里塞东西一样会出问题。
`DeepLink` 为此额外做了"页面没建好就先排队"（`pending` + `consumePending`）。

**新写的桥请用"放槽 + 轮询"**：它没有"页面活不活着"这个前提要维护。

## 已知例外（不要"顺手修"）

- **`DeepLink`**：从 `onNewIntent`/`onCreate` 来，且投递到后台线程，另外还有冷启动排队。
  它的形状和反模式很像，但**是对的**。
- **`AirImageAdapter`**：`main.post { callback(drawable) }` 看着也像反模式，
  但那回调是给**原生 ImageView** 的（本来就要求主线程），**不是** Kuikly 的页面逻辑。
  截图一直正常显示就是证据。**没有证据的问题不要动。**

## 自查

```bash
scripts/check-bridge-discipline.sh
```

它扫所有 `object *Bridge`，检查 `deliver` 里有没有"调用存下来的回调"。
改动桥的时候跑一下。
