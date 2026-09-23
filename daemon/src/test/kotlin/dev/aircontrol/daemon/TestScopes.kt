package dev.aircontrol.daemon

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 测试里起的**长命后台作用域** —— 与产品代码同一条规矩：**必须接住异常**。
 *
 * ## 为什么单独做这个函数（这是踩出来的）
 *
 * 原来测试里到处写 `CoroutineScope(SupervisorJob() + Dispatchers.Default)`：
 * 长命协程（agent 读循环、通知收集、假 agent 的进程）**没有任何人 await 它们** ——
 * 一旦里面抛异常，就落到**默认处理器**上。而 `kotlinx-coroutines-test` 会把这种
 * "测试开始前就存在"的未捕获异常**算到下一条用例头上** ✗，现场是：
 *
 * · 全量跑时**每轮随机有一条** E2E 红（两次全量跑，红的还是不同的用例）；
 * · **单独跑那一条就过** ✓；
 * · 报错文本是 `UncaughtExceptionsBeforeTest`，和被冤枉的那条用例毫无关系 ✗。
 *
 * 实测（2026-09-23）：两轮全量跑各红一条（先是 `AcpWiringE2ETest`，后是
 * `CodexWiringE2ETest`），两条单独跑都过 —— 查到底就是**别的作用域漏出来的异常**。
 * 产品代码里 `agentScope` 早就带了 `CoroutineExceptionHandler`（注释里甚至写了
 * "测试里会算到下一个用例头上"），测试自己却一直没带 ✗。
 *
 * 所以：**测试里也别再写裸作用域**，用这个。
 */
fun testScope(): CoroutineScope = CoroutineScope(
    SupervisorJob() + Dispatchers.Default +
        CoroutineExceptionHandler { _, e ->
            // 接住并**说出来**：接住不等于假装没发生（现场排查全靠这行）
            println("[测试] 后台作用域出错（已接住，不再冒到默认处理器）：${e::class.simpleName}: ${e.message}")
        },
)
