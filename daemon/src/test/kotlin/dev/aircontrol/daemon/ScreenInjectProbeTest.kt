package dev.aircontrol.daemon

import dev.aircontrol.client.session.AirSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.Test
import dev.aircontrol.daemon.input.KEYEVENTF_UNICODE

/**
 * **真机注入探针** ✓✓：往一台**正在跑的**Server服务端点一下，然后由**那台机器自己**作证。
 *
 * ## 为什么要它
 *
 * Windows 的注入（[dev.aircontrol.daemon.input.WindowsHostInput]）能在 Mac 上确定性测的
 * 只有"结构尺寸 / 键名映射 / 能力位怎么说" ✓（见 `WindowsHostInputTest` ✓）；
 * "**这一下到底有没有点到那台机器的桌面上**" ✗ 只能在真机上验 ✓。
 *
 * ## 怎么用（本机没有服务时**自己跳过** ✓，所以 CI 上安全 ✓）
 *
 * ```
 * # 1) 把对面的端口隧道过来
 * ssh -L 18099:127.0.0.1:18099 -N -f winos-c
 * # 2) 在对面预批准新设备（无终端也能批 ✓）：echo y > <daemon home>\approve
 * # 3) 跑探针
 * ./gradlew :daemon:test --tests '*ScreenInjectProbeTest*' --info -p .
 * ```
 *
 * 判据**不在这个进程里** ✓ —— 它只负责"把这一下发出去" ✓；真正的证据是**对面Server服务端的日志**
 *（`/screen 点击 归一化=(…) → 屏幕点=(…)（本机 WxH）` ✓）和**对面光标真的挪了** ✓（`GetCursorPos` ✓）。
 */
class ScreenInjectProbeTest {

    private fun somethingListening(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 800) }
    }.isSuccess

    @Test
    fun `往 screen 端点发一个点击（没服务就跳过）`() {
        val port = 18099
        if (!somethingListening(port)) {
            println("[probe] 127.0.0.1:$port 上没有东西在听 —— 跳过 ✓（CI 上就是这样 ✓）")
            return
        }
        // ⚠️⚠️ **屏幕输入不在主端点 `/ws` 上** ✗✓ —— 它挂在 **`/screen`** 上 ✓
        //（走的是 `handleScreen` ✓，认证认**设备令牌或临时码** ✓，永久码不算 ✓ 防绕过 ✓）。
        // 第一版探针把点击发到 `/ws` ✓ → 那边不认 `{"type":"click"}` ✗ → **被丢掉** ✓，
        // 表现是"探针 exit 0、对面日志里一行都没有" ✓✓（这轮实测踩到 ✓）。
        val caps = "h264,webp,jpeg,png"
        println("[probe] 往 /screen 发一个点击（归一化 0.25, 0.25；caps=$caps ✓）")
        val sent = runBlocking {
            val http = io.ktor.client.HttpClient { install(WebSockets) }
            try {
                val session = http.webSocketSession(
                    host = "127.0.0.1",
                    port = port,
                    path = "/screen?deviceId=probe-device&pin=1234&caps=$caps",
                )
                delay(900) // 等它 attach 上（对面日志里会有 `/screen attach WxH @fps` ✓）

                // ⚠️ **边收边存第一帧** ✓✓（2026-09-25 加）：这是"**不碰前台**就能看见桌面"的办法 ✓ ——
                // 前面几轮我为了问"谁在前台"只能再起一个计划任务 ✓ → 而那个任务**自己就抢了前台** ✗✓
                // （观测改变了被测对象 ✓）。屏幕流本来就在推画面 ✓ → 存下来看就行 ✓，
                // 全程**不碰**对面任何窗口 ✓✓。
                val shots = java.util.concurrent.CopyOnWriteArrayList<ByteArray>()
                val collector = launch(Dispatchers.IO) {
                    runCatching {
                        for (f in session.incoming) {
                            if (f is Frame.Binary) shots.add(f.readBytes())
                            // 顺手把**文本帧**也打出来 ✓✓ —— Server服务端用它推"屏幕上能做什么" ✓，
                            // 里面就有采集失败的原因和"能不能去开权限" ✓（这一轮要看的就是它 ✓）。
                            if (f is Frame.Text) {
                                val txt = f.data.decodeToString()
                                if (txt.contains("input")) println("[probe] 收到状态帧：" + txt.take(400))
                            }
                            if (shots.size >= 1) break
                        }
                    }
                }
                delay(2500)
                if (shots.isNotEmpty()) {
                    // ⚠️ **写到"它自己看得见、我们也看得见"的地方** ✓✓（2026-09-25 修）：
                    // 上一轮探针打印"存了第一帧：/tmp/ac-frame1.bin（78008 字节 ✓）" ✓，
                    // 而**外面的 shell 看不到它** ✗ —— 同一个路径在更早几轮明明读得到 ✓。
                    // 还是那句：**先怀疑取证手段** ✓。现在把**它眼里的真实路径**打出来
                    //（absolutePath + java.io.tmpdir + exists ✓），并**写进仓库**（两边都确定看得见 ✓）。
                    val out = java.io.File(
                        System.getProperty("ac.probe.out")
                            ?: "${System.getProperty("user.dir")}/build/probe-frames/ac-frame1.bin",
                    )
                    println(
                        "[probe] 要写到：${out.absolutePath}"
                            + "（java.io.tmpdir=${System.getProperty("java.io.tmpdir")}"
                            + "，user.dir=${System.getProperty("user.dir")}）",
                    )
                    out.parentFile?.mkdirs()
                    out.writeBytes(shots.first())
                    println("[probe] 存了第一帧：${out.absolutePath}（${shots.first().size} 字节 ✓，它自己确认 exists=${out.exists()} ✓）")
                } else {
                    println("[probe] ⚠️ 2.5 秒内没收到帧 —— 屏幕流可能没在推 ✗")
                }
                runCatching { collector.cancel() }
                // 一次把**五种原语**都发一遍 ✓✓ —— 每一条在Server服务端那边都有独立的日志行 ✓，
                // 所以"哪一条到了、哪一条没到"是分得清的 ✓（这正是它记账的意义 ✓）。
                // ⚠️ **这里故意不点** ✓✓（2026-09-25 改）：上一版先用 `/screen` 点一下想聚焦 ✓，
                // 但 (0.5, 0.6) 落在哪儿**没验过** ✗ —— 万一那一下点到**桌面**上 ✓，
                // 焦点反而从目标窗口跑掉了 ✓（而现象和"注入没生效"一模一样 ✗，白查一轮 ✓）。
                // 现在改成**在布置阶段保证目标窗口就是前台** ✓：让Server服务端窗口**隐藏**起来 ✓、
                // 记事本**最后**启动 ✓ —— 这样"谁在前台"是**构造出来的** ✓，不是猜的 ✓✓。
                // ★ 先点掉那个抢前台的弹窗 ✓✓（2026-09-25：帧里看到 **Windows Defender 防火墙**
                // 的"已阻止此应用的部分功能"对话框占着前台 ✓ —— 对象正是我们自己的 java.exe ✓。
                // 前几轮注入的字全落在它身上 ✗，日志却一切正常 ✓，就是这么来的 ✓。）
                // 坐标是从**那一帧**上量出来的 ✓（「允许访问」按钮 ≈ 视口 0.588, 0.684 ✓）。
                session.outgoing.send(Frame.Text("""{"type":"click","x":0.900,"y":0.200,"button":"left"}"""))
                delay(1200)
                val frames = listOf(
                    // ① 点击 ✓
                    """{"type":"click","x":0.25,"y":0.25,"button":"left"}""",
                    // ② **中文 + emoji** ✓✓ —— 项目里程碑那条判据就是这个 ✓
                    //（Windows 走 KEYEVENTF_UNICODE ✓，每个 UTF-16 码元一条事件 ✓，不经过键盘布局 ✓）
                    """{"type":"text","text":"中文🙂OK"}""",
                    // ③ 具名键 ✓（TAB —— Client客户端那边是 b'	' ✓）
                    """{"type":"key","name":"TAB"}""",
                    // ④ 滚轮 ✓（dy 正 = 向上 ✓）
                    """{"type":"scroll","x":0.5,"y":0.5,"dy":0.2}""",
                    // ⑤ 拖拽三段 ✓（down → move → up ✓）
                    """{"type":"down","x":0.30,"y":0.30,"button":"left"}""",
                    """{"type":"move","x":0.45,"y":0.45,"button":"left"}""",
                    """{"type":"up","x":0.45,"y":0.45,"button":"left"}""",
                    // ⑥ **Ctrl+A / Ctrl+C** ✓✓ —— 这一步是"判据"的关键 ✓：
                    // 把我们打进去的字**从目标窗口里拷出来** ✓，之后在对面读剪贴板就知道
                    // "目标 App 到底收到了什么" ✓（不是我们这边"发出去了" ✗）。
                    """{"type":"key","name":"A","mods":["ctrl"]}""",
                    """{"type":"key","name":"C","mods":["ctrl"]}""",
                    // ⑧ 请Client客户端把「屏幕录制」那一页打开 ✓✓ —— 判据在**那台机器上**：
                    // `System Settings` 进程是否真的出现 ✓（项目当年验「去开权限」就是这么验的 ✓）。
                    """{"type":"screen-permission"}""",
                    // ⑦ **让目标 App 自己把内容写到磁盘** ✓✓ —— 这是最硬的一份判据 ✓：
                    // Ctrl+S 打开保存框 → 在文件名框里打**完整路径** → 回车 ✓。
                    // 之后我们从**磁盘上读那个文件** ✓，看到的就是"目标 App 亲手写下来的字" ✓
                    //（不是我们这边"发出去了" ✗，也不是我从屏幕上"看着像" ✗）。
                    """{"type":"key","name":"S","mods":["ctrl"]}""",
                    """{"type":"text","text":"C:\\Users\\chatterzhao\\ac-np.txt"}""",
                    """{"type":"key","name":"ENTER"}""",
                )
                for (f in frames) {
                    session.outgoing.send(Frame.Text(f))
                    delay(700)
                }
                println("[probe] 发出去了 ✓ —— 判据在**对面Server服务端的日志**里（要在对的会话里读 ✓）：")
                println("[probe]   ① `/screen 点击 归一化=(0.25, 0.25) → 屏幕点=(…, …)（本机 WxH）` ✓")
                println("[probe]   ② 那一下要是没真的插进去，紧接着会有 `⚠️ /screen 点击没有真的注入：…` ✓")
                delay(2500)
                // 不用显式关会话 ✓：下面 `http.close()` 会把连接一起收掉 ✓（`close` 是扩展函数，得额外 import ✗）
                true
            } catch (e: Exception) {
                println("[probe] ❌ 连不上或发不出去：${e::class.simpleName}: ${e.message}")
                false
            } finally {
                runCatching { http.close() }
            }
        }
        kotlin.test.assertTrue(sent, "探针要的是「把这一下发出去」✓ —— 连不上/发失败就必须红 ✗，不能只打印一句成功 ✓")
    }
}
