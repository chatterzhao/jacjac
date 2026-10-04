package dev.aircontrol.daemon

// ⚠️ **从 `Main.kt` 的 `DaemonServer` 里搬出来的** ✗✓（2026-10-04 ✓）。
//
// ★ 它本来就是【扩展函数】✓（只是声明在类里面 ✗）⇒
//   搬到顶层【不用改造】✗，调用点也一字不改 ✓（`session.handleScreen()` 照样调 ✓）。

import dev.aircontrol.daemon.input.HostInput
import dev.aircontrol.daemon.protocol.airMessageJson
import dev.aircontrol.daemon.screen.ScreenStreamer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import dev.aircontrol.daemon.terminal.PtySession


internal fun DaemonServer.handleScreenControl(text: String, streamer: ScreenStreamer) {
    val obj = runCatching { airMessageJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: run {
        // ⚠️ **解不开要说** ✓✓（2026-09-26 加 ✓）：手机那边"我明明发了" ✗、
        // 这边"我什么都没收到" ✗ —— 而中间这段是**静默**的 ✓，只能靠猜 ✗。
        println("[daemon] /screen 控制帧解不开（丢掉）：${text.take(120)}")
        return
    }
    val type = obj["type"]?.jsonPrimitive?.contentOrNull
    // ⚠️ **收到什么就说什么** ✓✓（除了 `move`：一次拖动能来几十上百条 ✓，逐条打会把日志冲垮 ✗ ——
    // 真出事时反而看不见别的 ✓）。这条一行就够定位"是没发到、还是没认" ✓。
    if (type != "move") {
        println("[daemon] /screen 收到控制帧 type=$type  ${text.take(120)}")
    }
    when (type) {
        "keyframe" -> streamer.requestFullFrame()

        // 点一下。缺参数就丢掉 —— 不猜坐标（猜错了会在用户桌面上乱点）
        "click" -> {
            val nx = obj["x"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            val ny = obj["y"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            val button = when (obj["button"]?.jsonPrimitive?.contentOrNull) {
                "right" -> HostInput.Button.RIGHT
                "middle" -> HostInput.Button.MIDDLE
                else -> HostInput.Button.LEFT
            }
            hostInput.tap(nx, ny, button)
            // **每次都打一行**（点击本来就少）：这条日志是"那一下到底送到哪了"的唯一凭证 ——
            // 它同时给出**Client客户端说的归一化坐标**和**换算到本机屏幕的点**，
            // 对不上时一眼就能看出是换算错还是Client客户端算错（真机验过：两边逐位对得上）。
            val size = hostInput.displaySize
            println(
                "[daemon] /screen 点击 归一化=($nx, $ny) 按钮=$button" +
                    if (size != null) {
                        " → 屏幕点=(${(nx * size.first).toInt()}, ${(ny * size.second).toInt()})" +
                            "（本机 ${size.first}x${size.second}）"
                    } else {
                        ""
                    },
            )
        }

        // 打字。**任意 Unicode**，不依赖宿主键盘布局
        // ⭐ **只挪光标、不点击** ✓✓（2026-09-26 加 ✓）：给Client客户端"**光标模式**"用 ✓
        // （手指当触控板 ✓：拖动 = 移动远端光标 ✓，点一下 = 在光标处点击 ✓，见 docs/input-ux.md ✓）。
        // 归一化坐标与 `click` **同一套约定** ✓（相对Client客户端看到的那一帧 ✓），转换交给 HostInput ✓。
        "move" -> {
            val nx = obj["x"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            val ny = obj["y"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            hostInput.mouseMove(nx.coerceIn(0.0, 1.0), ny.coerceIn(0.0, 1.0))
            // ⭐ **和 click / text / key 一样要有日志** ✓✓（2026-09-26 补 ✓）——
            // 上面三条的注释都写着「这条日志是"那个键到底送到没有"的唯一凭证」✓，
            // 而**这条分支原来【没有】** ✗ ⇒ 拖拽（光标模式）在日志里**完全不可见** ✓
            //（实测踩到：我在光标模式下拖了一段，日志里一个字都没有 ✗ ——
            //  分不清"没发"还是"发了没动" ✓，和 `key` 那次是同一个坑 ✓）。
            //
            // ⚠️ 但**不能每帧都打** ✗：一次拖动会发出几十上百个 `move` ✓，
            // 全打会把Server服务端日志刷爆 ✓（那是"看得见"变成"看不见"的另一种写法 ✗）。
            // ⇒ **只在"停顿之后的第一下"打一行** ✓（300ms 阈值 ✓）：够用来确认"这条通不通" ✓，
            // 又不会在连续拖动时刷屏 ✓。
            val now = System.currentTimeMillis()
            if (now - lastMoveLogAt > MOVE_LOG_GAP_MS) {
                lastMoveLogAt = now
                println("[daemon] /screen 移动 归一化=($nx, $ny)")
            }
        }
        "text" -> {
            val value = obj["text"]?.jsonPrimitive?.contentOrNull ?: return
            // ⚠️⚠️ **带修饰键时改送"按键事件"** ✓✓（2026-09-26 加 ✓）：这样才能发 **Ctrl+A / Ctrl+C** ✓。
            // 为什么不能只靠 `typeText` ✗：那条路是"**任意 Unicode、不依赖宿主键盘布局**" ✓ ——
            // 它**表达不了"按着 Ctrl"** ✗（`typeText("a")` 就是打出一个 a ✓，跟 Ctrl 无关 ✓）。
            // 所以分两条 ✓：**有修饰键 → 一个字符一次按键事件** ✓（`HostInput.key` 本来就支持修饰键 ✓）；
            //            **没有修饰键 → 照旧走 `typeText`** ✓（那条路更稳、能吃任意 Unicode ✓）。
            val mods = obj["mods"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            if (mods.isEmpty()) {
                hostInput.typeText(value)
            } else {
                for (ch in value) hostInput.key(ch.toString(), mods)
                println(
                    "[daemon] /screen 按键组合 ${mods.joinToString("+")}+${value.take(20)}" +
                        "（${value.length} 个字符 ✓）",
                )
            }
            // 和点击一样：**每次都打一行**。这条日志是"那串字到底送到没有"的唯一凭证
            // （注入到的是**当前焦点**，焦点在哪个窗口由用户决定，日志里带上原文才追得回来）。
            println(
                "[daemon] /screen 打字 ${value.length} 个字符：" +
                    value.take(40) + if (value.length > 40) "…" else "",
            )
        }

        // 滚动。[dy] 是"要看后面的内容"为正的比例（见 HostInput.scroll）。
        // ⚠️⚠️ **按键事件** ✓✓（2026-09-25 加 —— **Windows 真机上暴露的一个"接错线"** ✓）：
        // Client客户端**一直在发** `key` ✓（`AirScreen.sendKey` → `callMethod("key", payload)` ✓；
        // 带修饰键时 payload 是 `{"name":"a","mods":["ctrl"]}` ✓，不带就是裸串 `"a"` ✓），
        // 而这里原来**根本没有这个分支** ✗ → 于是 `key` 落到 `else -> Unit` **被静默丢掉** ✓✓。
        // 表现：手机上按 ESC / TAB / 方向键**一点反应都没有** ✗ ——
        // 而且查起来特别像"Server服务端没做输入" ✓，其实是"**做了、但没接线**" ✓
        //（`HostInput.key()` 一直都在 ✓，修饰键掩码也早就算好了 ✓）。
        "key" -> {
            // 两种形态都认 ✓：`{"type":"key","key":{"name":…,"mods":[…]}}` 与 `{"type":"key","key":"a"}`
            val raw = obj["key"] ?: obj["name"] ?: return
            val name: String
            val mods: List<String>
            if (raw is kotlinx.serialization.json.JsonObject) {
                name = raw["name"]?.jsonPrimitive?.contentOrNull ?: return
                mods = raw["mods"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            } else {
                name = raw.jsonPrimitive.contentOrNull ?: return
                mods = obj["mods"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            }
            hostInput.key(name, mods)
            // 和点击/打字一样**每次都打一行** ✓ —— 这条日志是"那个键到底送到没有"的唯一凭证 ✓
            // 和点击/打字一样**每次都打一行** ✓ —— 这条日志是"那个键到底送到没有"的唯一凭证 ✓。
            // ⚠️ **认不认得，问实现** ✓（[dev.aircontrol.daemon.input.HostInput.knowsKey] ✓），
            //     **不要在这里抄一份名单** ✗ —— 抄一份漂一份 ✓，本项目已经被咬过一次 ✓。
            val known = hostInput.knowsKey(name)
            println(
                "[daemon] /screen 按键 " +
                    (if (mods.isEmpty()) "" else mods.joinToString("+", postfix = "+") { it }) +
                    name +
                    if (known) "" else "（**认不出这个名字**，什么都没做）",
            )
        }
        
        "scroll" -> {
            val nx = obj["x"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            val ny = obj["y"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            val dy = obj["dy"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            hostInput.scroll(nx, ny, dy)
            // 同点击：一行一行的凭证。滚动**尤其**需要它 —— 屏幕上"滚没滚"很容易看错，
            // 而日志能直接说明白"滚了多少像素、在哪个位置滚的"。
            val size = hostInput.displaySize
            println(
                "[daemon] /screen 滚动 dy=${"%.3f".format(dy)}" +
                    if (size != null) " → ${HostInput.scrollPixels(dy, size.second)} 像素" else "" +
                    "（位置 ${"%.3f".format(nx)}, ${"%.3f".format(ny)}）",
            )
        }

        // 拖拽三段：down → move（可多段）→ up。
        //
        // 三段分开走，是因为**很多控件靠"移动事件"判断用户在拖**（窗口标题栏、
        // 滑杆、画布）：只发起点和终点，它们收到的只是"点一下然后松手" ✗。
        "down", "move", "up" -> {
            val nx = obj["x"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            val ny = obj["y"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return
            val button = when (obj["button"]?.jsonPrimitive?.contentOrNull) {
                "right" -> HostInput.Button.RIGHT
                "middle" -> HostInput.Button.MIDDLE
                else -> HostInput.Button.LEFT
            }
            val type = obj["type"]?.jsonPrimitive?.contentOrNull
            when (type) {
                "down" -> hostInput.mouseDown(nx, ny, button)
                "move" -> hostInput.mouseMove(nx, ny, button)
                else -> hostInput.mouseUp(nx, ny, button)
            }
            // ⚠️ **move 不逐条打日志**：一次拖拽能来几十上百条，逐条打会把日志冲垮
            // （真出事时反而看不见别的）。记"拖了几段"就够定位问题了。
            when (type) {
                "down" -> {
                    dragSegments = 0
                    println("[daemon] /screen 拖拽按下 (${"%.3f".format(nx)}, ${"%.3f".format(ny)})")
                }
                "move" -> dragSegments += 1
                else -> println("[daemon] /screen 拖拽松开（中间 ${dragSegments} 段移动）")
            }
        }

        // 具名按键（方向键/ESC/回车…）→ 宿主的当前焦点。

        // 缺权限时给用户一条现成的路：直接把系统设置那一页打开
        "input-permission" -> openInputSettings()

        // 屏幕采集缺权限时，同样给一条现成的路 ✓（2026-09-25 加 ✓）——
        // 以前这条**根本不存在** ✗：缺权限时只有Server服务端终端里那一行 ✓，手机上什么都看不到 ✓，
        // 更没有"点一下就跳到那一页"的按钮 ✓。这一帧就是补它 ✓。
        "screen-permission" -> requestOrOpenScreenRecordingSettings()
    }

    // ⚠️⚠️ **不管走哪条路，注入失败都要说出来** ✓✓（2026-09-25 统一到这一处 ✓）。
    //
    // 起因：上一轮我只在"**点击**"那条加了检查 ✓ —— 于是**文字 / 按键 / 滚轮 / 拖拽**
    // 失败时**一声不吭** ✗✓。而它们和点击一模一样：`SendInput` 返回 0 ✓、
    // 或 macOS 缺辅助功能权限时**都不抛异常** ✗ —— 表现全是"操作了没反应" ✓，
    // 正是这个项目最难查的一类问题 ✓。失败原因里已经带了是哪个操作 ✓
    //（见 WindowsHostInput.inject 的 `what` ✓），所以这里不用再分辨 ✓。
    hostInput.lastInjectionFailure?.let { why ->
        println("[daemon] ⚠️ /screen 这一下没有真的注入：$why")
    }
}


internal fun DaemonServer.handleTerminalControl(text: String, pty: PtySession) {
    val obj = runCatching { airMessageJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
    when (obj["type"]?.jsonPrimitive?.contentOrNull) {
        "resize" -> {
            val cols = obj["cols"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return
            val rows = obj["rows"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: return
            // 手机把网格尺寸告诉我们，内核据此发 SIGWINCH，CLI 重排布局
            //
            // ⚠️ 夹住范围，和 query 参数那条路保持一致。
            // 不夹的话，负数/超大值会一路走到 pty4j 的 ioctl，被截成 16 位的
            // ws_col/ws_row —— 等于让Client客户端把共享的 tmux 网格设成任意尺寸。
            pty.resize(
                cols.coerceIn(20, 500),
                rows.coerceIn(5, 200),
            )
        }
    }
}
