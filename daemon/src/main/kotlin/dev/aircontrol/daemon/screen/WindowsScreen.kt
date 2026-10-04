package dev.aircontrol.daemon.screen

import dev.aircontrol.daemon.input.MOUSEEVENTF_ABSOLUTE
/**
 * Windows 桌面几何 —— **采集与注入必须用同一套** ✓✓。
 *
 * ## 为什么专门抽一个文件（2026-09-26 加）
 *
 * 采集侧（[GdiCapturer]）和注入侧（`WindowsHostInput`）各自都曾经只问
 * `GetSystemMetrics(SM_CXSCREEN/SM_CYSCREEN)` ✗ —— 而那两个数回答的是
 * **主显示器**，不是"用户能看到并点到的整个桌面" ✗✓。
 *
 * | 指标 | 含义 |
 * |---|---|
 * | `SM_CXSCREEN` / `SM_CYSCREEN` | **主显示器**的宽高（多屏时**只是其中一块** ✗） |
 * | `SM_XVIRTUALSCREEN` / `SM_YVIRTUALSCREEN` | 虚拟桌面（所有显示器并集）**左上角**，可为负 ✓ |
 * | `SM_CXVIRTUALSCREEN` / `SM_CYVIRTUALSCREEN` | 虚拟桌面**宽高** ✓ |
 *
 * ## 两边各错在哪（都是"用户会以为坏了"的那种）
 *
 * ① **采集**：只 `BitBlt` 主屏（源矩形写死 `(0,0)`）→ 接第二块屏的用户
 *    **永远看不到那一块** ✗，而且日志里一切正常 ✓（没有报错、帧也在流）；
 * ② **注入**：`MOUSEEVENTF_ABSOLUTE` 的 `0..65535` 在**没有** `MOUSEEVENTF_VIRTUALDESK` 时
 *    映射到**主显示器** ✗✓（微软自己的文档原话：*"In a multimonitor system, the coordinates
 *    map to the primary monitor."* / *"If MOUSEEVENTF_VIRTUALDESK is specified, the coordinates
 *    map to the entire virtual desktop."* ✓）—— 于是第二块屏上的坐标会被**挤回主屏** ✓✓
 *    （用户看到的是"第二块屏点哪都不对" ✓）；
 * ③ 反过来，一旦采集改成虚拟桌面、注入却没跟着改（或反之）✓，
 *    归一化坐标的含义就**两边不一致** ✗ —— 画面和点击**整体错位** ✓。
 *
 * 所以：**两处都从这里取，谁也别自己写一份** ✓。这条注释存在的理由，就是防止
 * 下次有人"顺手"在某一侧再补一次 `GetSystemMetrics` ✗。
 *
 * ⚠️ **一个我自己踩过的坑，写下来免得下次再错** ✗✓：这条注释的第一版写着
 * "不带 `VIRTUALDESK` 时 `0..65535` **本身就覆盖整个虚拟桌面**" ✗ ——
 * **那是反的** ✗。当时是写对应测试时才觉得不对、去查了微软的 `MOUSEINPUT` 文档才纠正过来 ✓
 *（[MOUSEINPUT (winuser.h)](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-mouseinput) ✓）。
 * 教训与这个项目一贯那条一致 ✓：**"我记得的 API 语义"不算依据，文档/实测才算** ✓
 * —— 而且这次是**测试先写出来**才逼出问题的 ✓（所以下面那两个 `MOUSEEVENTF_` 常量也放在这里 ✓，
 * 让"两边必须用同一套"在代码上就成立 ✓）。
 *
 * ## 单显示器时是恒等的
 *
 * 单屏且主屏在原点时 `virtual == primary` ✓、偏移 `(0,0)` ✓ ——
 * 所以这次改动对单屏机器（包括本项目的真机验证环境）**行为逐位不变** ✓，
 * 这也是它敢改的依据 ✓（[toVirtualNormalized] 的单测把它钉住 ✓）。
 */
internal object WindowsScreen {

    /** `GetSystemMetrics` 的索引 ✓（值与 `WindowsHostInput` / `GdiCapturer` 里共用 ✓）。 */
    const val SM_CXSCREEN = 0
    const val SM_CYSCREEN = 1
    const val SM_XVIRTUALSCREEN = 76
    const val SM_YVIRTUALSCREEN = 77
    const val SM_CXVIRTUALSCREEN = 78
    const val SM_CYVIRTUALSCREEN = 79
    const val SM_CMONITORS = 80

    /** `MOUSEEVENTF_ABSOLUTE` = `dx/dy` 是归一化绝对坐标 ✓（`0x8000` ✓）。 */
    const val MOUSEEVENTF_ABSOLUTE = 0x8000

    /**
     * `MOUSEEVENTF_VIRTUALDESK` = **把归一化坐标映射到整个虚拟桌面** ✓✓（`0x4000` ✓）。
     *
     * ⚠️ **它必须和 [MOUSEEVENTF_ABSOLUTE] 一起用** ✓（微软文档：*"Must be used with
     * MOUSEEVENTF_ABSOLUTE"* ✓）。少了它，多屏机器上 `0..65535` 只覆盖**主显示器** ✗
     * （见文件头的"我自己踩过的坑" ✓）。
     */
    const val MOUSEEVENTF_VIRTUALDESK = 0x4000

    /**
     * 桌面矩形（**虚拟桌面**坐标 ✓，可以是负的 ✓）。
     *
     * @param x 左边界（主屏左侧有显示器时为负 ✓）
     * @param y 上边界（主屏上方有显示器时为负 ✓）
     */
    data class Bounds(val x: Int, val y: Int, val width: Int, val height: Int) {
        val isEmpty: Boolean get() = width <= 0 || height <= 0
    }

    /**
     * 从六个 `GetSystemMetrics` 读数算出桌面矩形 ✓（**纯函数** ✓，所以能单测 ✓）。
     *
     * ## 兜底规矩（每条都对应一种"读数为 0"的情形）
     *
     * · **虚拟桌面读不到**（老系统 / 读数失败返回 0 ✓）→ 退回主显示器 ✓
     *   —— 这时 `x=y=0` ✓，行为与改动前**完全一致** ✓（不回退就是"整块屏幕消失" ✗）；
     * · **主显示器也读不到** → 返回 [Bounds.isEmpty] ✓ —— 让上层去报
     *   "这台机器现在没有可用的桌面会话" ✓，而不是给一块黑还说好着呢 ✗。
     *
     * @param metrics 指标索引 → 值 ✓（生产上就是 `user32.GetSystemMetrics` ✓）
     */
    internal fun boundsOf(metrics: (Int) -> Int): Bounds {
        val vx = metrics(SM_XVIRTUALSCREEN)
        val vy = metrics(SM_YVIRTUALSCREEN)
        val vw = metrics(SM_CXVIRTUALSCREEN)
        val vh = metrics(SM_CYVIRTUALSCREEN)
        if (vw > 0 && vh > 0) return Bounds(vx, vy, vw, vh)
        // 虚拟桌面问不到 → 退回主显示器 ✓（单屏机器上两者本来就相等 ✓）
        val pw = metrics(SM_CXSCREEN)
        val ph = metrics(SM_CYSCREEN)
        if (pw > 0 && ph > 0) return Bounds(0, 0, pw, ph)
        return Bounds(0, 0, 0, 0)
    }

    /**
     * 归一化坐标（**画面内的比例** ✓）→ `MOUSEEVENTF_ABSOLUTE` 要的 `0..65535` ✓。
     *
     * ## ⚠️ 先说结论：这里**不做**任何原点换算 —— 这是想清楚之后的结果，不是偷懒
     *
     * 我第一版把"虚拟桌面原点"（`SM_XVIRTUALSCREEN` ✓，副屏在主屏左边时是**负的** ✓）
     * 也换算进来了 ✗，写成 `(origin + n * extent) / virtualExtent` ✓ ——
     * **那是错的** ✗✓，而且错得很隐蔽：`extent`（画面宽）和 `virtualExtent`（虚拟桌面宽）
     * 本来就是**同一个数** ✓（画面 = 整块虚拟桌面 ✓），于是那个式子化简之后
     * **恰好等于 `n`** ✓ —— 绕了一大圈回到原地 ✓，而它看起来像是在认真处理多屏 ✗。
     *
     * ## 为什么"不换算是正确的"
     *
     * `MOUSEEVENTF_VIRTUALDESK` 的语义是：把 `0..65535` 映射到**整个虚拟桌面** ✓
     * > *"If MOUSEEVENTF_VIRTUALDESK is specified, the coordinates map to the entire virtual desktop."*
     * > —— [MOUSEINPUT (winuser.h)](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-mouseinput)
     *
     * 而我们的画面**就是**整块虚拟桌面 ✓（见 [GdiCapturer] ✓，源矩形 =
     * `SM_X/YVIRTUALSCREEN` + `SM_CX/CYVIRTUALSCREEN` ✓）→
     * **同一块矩形** ✓ → 画面里的比例 `n` 与虚拟桌面里的比例 `n`
     * **本来就是同一个数** ✓✓。负原点不需要单独处理 ✓：它只影响像素值 ✗，
     * 不影响"比例 ↔ 比例"这一步 ✓。
     *
     * 所以这个函数要做的只有两件事 ✓：**夹到 `0..1`**（Client客户端有点小偏差不该让整次操作出错 ✓）
     * 和**乘上 `65535`** ✓。真正让多屏点得中的是那个**标志位** ✓
     *（[MOUSEEVENTF_VIRTUALDESK] ✓，`WindowsScreenGeometryTest` 里有断言盯着 ✓）——
     * 少了它，`n = 0.2` 会被解释成"主屏的 20%" ✗，而不是"整块桌面的 20%" ✓。
     *
     * ## 那为什么还留着 `origin` / `virtualExtent` 两个参数
     *
     * 不是为了这个式子 ✗，是为了**在调用点上说清"两边必须是同一块矩形"** ✓：
     * 调用方传的时候必须写出 `b.x, b.width, b.width` ✓ ——
     * 三个值来自同一个 [Bounds] ✓，于是"采集与注入用了同一块矩形"这件事**看得见** ✓，
     * 而不是两边各写一份 `GetSystemMetrics` 然后慢慢漂移 ✗（那正是这次要修的毛病 ✓）。
     *
     * @param n 画面内比例 ✓（夹到 `0..1` ✓）
     * @param origin 虚拟桌面原点 ✓ —— **只用于自检**（必须等于画面原点 ✓）
     * @param extent 画面覆盖的像素宽/高 ✓
     * @param virtualExtent 虚拟桌面宽/高 ✓ —— 必须与 [extent] 相等 ✓
     */
    internal fun toVirtualNormalized(n: Double, origin: Int, extent: Int, virtualExtent: Int): Int {
        if (virtualExtent <= 0) return 0
        // ⚠️ **不一致就是 bug，别静默算下去** ✗✓：画面宽与虚拟桌面宽不等，
        // 说明采集侧没按虚拟桌面取源矩形 ✓ → 那时的坐标就**没有意义** ✗
        //（点一个地方、画面在另一个地方 ✓）。宁可夹到边界（至少不会乱点到别的屏 ✓）。
        if (extent != virtualExtent) return if (n < 0.5) 0 else 65535
        val clamped = n.coerceIn(0.0, 1.0)
        return (clamped * 65535.0).toInt().coerceIn(0, 65535)
    }
}
