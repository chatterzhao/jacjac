@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.aircontrol.app.discovery

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlin.concurrent.Volatile
import kotlinx.cinterop.usePinned
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.posix.AF_INET
import platform.posix.SOCK_DGRAM
import platform.posix.SO_RCVTIMEO
import platform.posix.SO_REUSEADDR
import platform.posix.SOL_SOCKET
import platform.posix.bind
import platform.posix.close
import platform.posix.recvfrom
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.timeval

/**
 * iOS 侧：用 POSIX UDP 收 Server服务端广播（和 Android 同一份 [DiscoveryProtocol]）。
 *
 * 为什么不用 `NWBrowser`：服务端没有 Bonjour 注册，现加一套 mDNS 要动两端；
 * 而广播这条协议已经在 Android / JVM 上验证过，iOS 只差一个 `recvfrom` 循环。
 *
 * 线程：`dispatch_async` 到全局队列，**不碰主线程**；回调再经 `postToKuikly` 回页面。
 * 停止：`running=false` + `close(fd)`；`SO_RCVTIMEO=1s` 保证阻塞的 `recvfrom`
 * 最多一秒就能看到停止标志（simulator 上 close 不一定立刻打断）。
 */
actual class DiscoveryScanner {
    @Volatile
    private var running = false

    @Volatile
    private var fd: Int = -1

    actual fun start(onFound: (DiscoveredServer) -> Unit) {
        if (running) return
        running = true
        dispatch_async(dispatch_get_global_queue(0, 0u)) {
            memScoped {
                val s = platform.posix.socket(AF_INET, SOCK_DGRAM, 0)
                if (s < 0) {
                    running = false
                    return@dispatch_async
                }
                fd = s

                val yes = intArrayOf(1)
                yes.usePinned {
                    setsockopt(
                        s,
                        SOL_SOCKET,
                        SO_REUSEADDR,
                        it.addressOf(0),
                        4u,
                    )
                }

                val tv = alloc<timeval>()
                tv.tv_sec = 1
                tv.tv_usec = 0
                setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, tv.ptr, kotlinx.cinterop.sizeOf<timeval>().convert())

                val addr = alloc<sockaddr_in>()
                addr.sin_family = AF_INET.convert()
                addr.sin_port = (((DISCOVERY_PORT and 0xFF) shl 8) or ((DISCOVERY_PORT shr 8) and 0xFF)).toUShort()
                addr.sin_addr.s_addr = 0u
                val bound = bind(
                    s,
                    addr.ptr.reinterpret(),
                    kotlinx.cinterop.sizeOf<sockaddr_in>().convert(),
                )
                if (bound != 0) {
                    close(s)
                    fd = -1
                    running = false
                    return@dispatch_async
                }

                val buf = ByteArray(4096)
                val from = alloc<sockaddr_in>()
                val fromLen = uintArrayOf(kotlinx.cinterop.sizeOf<sockaddr_in>().convert())
                while (running && fd == s) {
                    fromLen[0] = kotlinx.cinterop.sizeOf<sockaddr_in>().convert()
                    val n = buf.usePinned { pinned ->
                        fromLen.usePinned { lp ->
                            recvfrom(
                                s,
                                pinned.addressOf(0),
                                buf.size.convert(),
                                0,
                                from.ptr.reinterpret(),
                                lp.addressOf(0),
                            )
                        }
                    }
                    if (n <= 0) continue
                    // Darwin 的 sin_addr.s_addr 已经是网络字节序；按字节拼回 dotted quad
                    val v = from.sin_addr.s_addr.toLong()
                    val host = "${v and 0xFF}:${(v shr 8) and 0xFF}:${(v shr 16) and 0xFF}:${(v shr 24) and 0xFF}"
                    DiscoveryProtocol.parse(buf.decodeToString(0, n.toInt()), host)?.let(onFound)
                }
                close(s)
                if (fd == s) fd = -1
            }
        }
    }

    actual fun stop() {
        running = false
        val s = fd
        fd = -1
        if (s >= 0) close(s)
    }
}

// 实现已写好并**编译通过**，但 iOS 运行时测试暂时被 test 二进制的链接挡住：
//   Undefined symbols: _com_tencent_kuikly_IsCurrentOnContextThread
// 这是 `iosSimulatorArm64Test` 没把 Kuikly cinterop 的原生库链进来（app framework 能链）。
// 在模拟器/真机手测跑通前**先不打开按钮** —— 不给用户一个按了没反应/收不到包的入口。
actual val discoverySupported: Boolean = false
