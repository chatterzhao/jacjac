package dev.aircontrol.app.page

// ⚠️⚠️ **这个文件是从 ConsolePage.kt 里【搬】出来的** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：
//   「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//   「创建 goal 做好……**不是乱写成屎山**」✓
//
// ## 只搬家，不改逻辑 ✓（重构的硬规矩 ✓）
//
// 搬过来的是 `keyButton` ✓。
//
// ⚠️ 除了下面两条【必要的最小改动】，函数体一个字没动 ✗：
//   ① `private` → `internal` ✓ —— 跨文件要可见 ✓
//      （新文件放在**同一个 package** 里 ✓ ⇒ 类型引用一条都不用改 ✓✓）
//   ② 把它用到的 `import` 搬过来 ✓（剪过的 ✓ —— 不用的不留 ✗）
//
// ⚠️ **不要**把别的函数顺手也挪进来 ✗ —— 一次只搬一个 ✓，一步一提交 ✓，
//    这样任何一步坏了都能单独 `git revert` ✓。
//
// ⚠️ 判据是【截图】✗ 不是「编译过」✓ —— 重构要能说出「界面一个字不变」✓。

import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.BorderStyle
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.directives.vif
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.Scroller
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.TextArea
import com.tencent.kuikly.core.views.View
import com.tencent.kuikly.core.views.compose.Button
import dev.aircontrol.app.design.Ds


/** 常用键：点一下就往终端送一个特殊键。 */
/**
 * 键条上的一个键。
 *
 * [key] 是要发给终端的特殊键名（空 = 这个键**不发按键**，只跑 [onClick]）。
 * 抽屉、拉起键盘这类"本地动作"也用同一个外观，键条才不会看着花花绿绿。
 */
internal fun ViewContainer<*, *>.keyButton(
    label: String,
    ctx: ConsoleCtx,
    key: String = "",
    onClick: (() -> Unit)? = null,
) {
    // ⚠️⚠️ **必须是 `Button` ＋ 内容【直接放里面】**（2026-09-28 实测 ✓）：
    //   · 原来是裸 `View` ✗ ⇒ **渲染得出来 ÷ 【点上去【毫无反应 ✗**（见 §276/§278 ✓）。
    //   · 而**改成 `Button` ＋ `titleAttr` 也【不行 ✗**（§278 实测：装了新包、位置也对、还是不通 ✓）——
    //     ⭐ **因为 `titleAttr` 只负责【画】÷ 【不参与【命中测试 ✗**。
    //   · ✅ **能工作的样子【就在隔壁**】：[iconKeyButton]（键行上的 ☰ / ⌨ ✓）
    //     是 `Button { attr { … } icon() event { … } }` —— **内容【直接【塞【进 Button ✗ 里 ✓**。
    //     ⇒ **这里照它写** ✓：只把 `View` 换成 `Button` ✓ ÷ 内容【保持【原来的【直接【子节点 ✓。
    //   ⚠️ 判据（**三条一起看 ✓**）：点 `SHIFT` 它【亮】✓ ÷ 点 `TAB` 终端里【出字面 TAB】✓ ÷
    //     点字母键【进终端】✓（见 §280 ✓）。
    Button {
        attr {
            marginRight(5f)
            // ⚠️ **宽度固定，不能由内容决定**。
            //
            // 方向键的设计意图是 ↑↓ 同一列、←→ 分列两侧（跟真键盘一样），
            // 但内边距 + 文字宽度会让 `SHIFT` 比 `ALT` 宽、`PGUP` 比 `↵` 宽，
            // 于是每一列都被顶偏，箭头**视觉上完全错位** —— 意图是对的、
            // 7 列等宽才排得下，所以这里定死宽度并把字号收到 10.5f。
            // ⚠️⚠️ **用弹性宽度，不用定宽**（2026-09-28 实测抓到溢出 ✗✓）：
            //   原来是 `width(KEY_WIDTH)`（46f）定死 ⇒ 第一行 7 个键、**第二行 8 个键**
            //   ⇒ 8 × (46 + 5 边距) ≈ 408dp **超过屏幕可用宽度** ⇒
            //   **第二行最右边的回车键被屏幕切掉** ✗（截图 `/tmp/keys_crop.png`：
            //   只能看到它左边缘一条）—— 而回车恰恰是终端里最常用的键 ✓。
            //   ⇒ 改成 `flex(1f)`：每一行**各自**把可用宽度分完，谁也不越界 ✓。
            //   ⚠️ 代价说清楚：两行的键数不同（7 / 8）⇒ 两行的键宽会略不一样，
            //   「↑↓ 与上一行同列」这个原来的意图**保不住**了 —— 但**不许切边优先** ✓。
            flex(1f)
            // ⚠️⚠️ **这三行是从 `iconKeyButton` 搬过来的**（2026-09-28 ✓）——
            //   它是键行上**唯一一直能点的那个**（点它会弹输入法，实测 ✓）。
            //   原来这里只有 `width` ＋ `padding(6f)` —— **没有 `height`、也不居中** ⇒
            //   现象是"画得出来，点上去毫无反应"（见 §276~§281）。
            height(KEY_HEIGHT)
            padding(0f)
            alignItemsCenter()
            justifyContentCenter()
            padding(6f)
            borderRadius(4f)
            backgroundColor(Ds.Color2.border)
            // ★ 按下反馈：键条是终端里最高频的交互，没有这个用户会以为"没点中"。
            //   和其余 30 个按钮同一套做法（dim 压暗底色，不用维护 pressed 状态）。
            highlightBackgroundColor(dim(Ds.Color2.border))
        }
        Text { attr { text(label); fontSize(KEY_FONT); color(KEY_FG) } }
        event {
            click {
                if (onClick != null) onClick() else ctx.onKey(key)
            }
        }
    }
}


// ══════════════════════════════════════════════════════════
// ★ 同簇的另外几个也搬过来了 ✓（2026-10-04 ✓）
//
// 为什么是【一簇】而不是一个一个搬 ✗✓：
//   `screenPane` 单独搬不走 ✗ —— 它依赖这几个 ✓。
//   而它们**本来就属于同一个功能**（屏幕 ✓）⇒ 一起搬才叫【高内聚】✓✓；
//   硬拆开只会得到「两个文件互相依赖」✗，比不拆更糟 ✓。
//
// ⚠️ 同样只改了 `private` → `internal` ✓，函数体一个字没动 ✗。
// ══════════════════════════════════════════════════════════

/**
 * 带**标题**和**说明**的输入框，纵向一块。
 *
 * 为什么要标题和说明：原先只有 placeholder（"主机"、"端口"），
 * 一旦填上就什么都不剩了——用户回头根本不知道自己填的是哪一格、
 * 更不知道那个值该从**哪里**看。说明那一行就是回答"从哪看"。
 *
 * 为什么一个值一行：横排塞两个框时，手机上每个框都短到看不清自己填了什么，
 * 而且填完就分不清哪个是哪个。**地址、端口、PIN 各自一行**。
 *
 * 不设 flex：这里是纵向布局，`flex` 会变成纵向拉伸（`field` 是给横排用的）。
 */
/**
 * **输入框的描边** ✓✓（2026-10-04 加 ✓，由【真机上量出来的对比度】逼出来 ✓）。
 *
 * ## 为什么必须有它 ✗
 *
 * 原来输入框**只有背景色**（`surface` = N1 = `#161B22`）✓，而页面底是 `bg` = N0 = `#0D1117` ✓
 * ⇒ 两者的对比度实测 **1.09 : 1** ✗✗（WCAG 对"非文本界面组件的边界"要求 **3.0 : 1** ✓）。
 * ⇒ **框在暗色下几乎是隐形的** ✗ —— 用户原话：「暗黑模式，文本框看不清，配色不理想吧」✓✓
 *   （而我当时正因为"看不清框在哪"**接连点偏了好几次** ✓ —— 人和我遇到的是同一个问题 ✓）。
 *
 * ## 为什么是"描边"而不是"提亮背景" ✓
 *
 * | 方案 | 结果 |
 * |---|---|
 * | 提亮背景到 3:1 | 要提到 ≈ `(80,84,90)` ⇒ 2.48:1 **仍不达标** ✗，再提就**快变成白框**了 ✗ |
 * | ★ **加一条描边** | 框内**照样是暗的** ✓，只把"边界"画出来 ⇒ 这就是 iOS / Android 的标准做法 ✓ |
 *
 * ## 颜色是算出来的，不是挑出来的 ✗✓
 *
 * ```
 *   N3（原来的 border）= #2A3138 ⇒ 1.44 : 1  ✗
 *   N4                 = #3A424B ⇒ 1.86 : 1  ✗
 *   ★ N5（= textFaint）= #85909D ⇒ 4.71 : 1（surfaceHi 最差）  ★ 过 AA ✓（2026-10-23 从 4.10 提上来）
 * ```
 */
internal fun inputStroke() = Border(1f, BorderStyle.SOLID, Ds.Color2.textFaint)

/** 带占位符的输入框。 */
internal fun ViewContainer<*, *>.field(
    placeholder: String,
    value: String,
    flex: Float,
    onChange: (String) -> Unit,
) {
    // ⚠️⚠️ **样式和内边距【都归这层 View】** ✗✓（理由同 labeledField 那条官方文档依据 ✓：
    //   `basic-attr-event.md:1058` —— 「**叶子组件不支持 padding 方法**」✓，而 Input 正是叶子组件 ✓）
    View {
        attr {
            flex(flex)
            flexDirectionRow()
            backgroundColor(Ds.Color2.surface)
            borderRadius(6f)
            border(inputStroke())
            marginRight(6f)
            height(42f)
            padding(left = 10f, right = 10f)
        }
        Input {
            attr {
                flex(1f)
                fontSize(13f)
                color(Ds.Color2.text)
                placeholder(placeholder)
                placeholderColor(Ds.Color2.textFaint)
            }
            ref { it.view?.setText(value) }
            event { textDidChange { onChange(it.text) } }
        }
    }
}

/** 修饰键：高亮表示生效中。 */
internal fun ViewContainer<*, *>.modifierButton(
    label: String,
    active: () -> Boolean,
    activeColor: Color,
    ctx: ConsoleCtx,
    onClick: () -> Unit,
) {
    // ⚠️⚠️ **必须 `Button` ✗✓**（2026-09-28 ✓）：裸 `View` ＋ 一个 `Text` ⇒ **点上去毫无反应 ✗**
    //   （见 §276 ✓；而 `keyButton` ✗ 也是这么修好的 ✓ ÷ 【而【我【这次【差点【又【只【补【属性【不【换【壳 ✗**）
    Button {
        attr {
            marginRight(5f)
            // ⚠️⚠️ **用弹性宽度，不用定宽**（2026-09-28 实测抓到溢出 ✗✓）：
            //   原来是 `width(KEY_WIDTH)`（46f）定死 ⇒ 第一行 7 个键、**第二行 8 个键**
            //   ⇒ 8 × (46 + 5 边距) ≈ 408dp **超过屏幕可用宽度** ⇒
            //   **第二行最右边的回车键被屏幕切掉** ✗（截图 `/tmp/keys_crop.png`：
            //   只能看到它左边缘一条）—— 而回车恰恰是终端里最常用的键 ✓。
            //   ⇒ 改成 `flex(1f)`：每一行**各自**把可用宽度分完，谁也不越界 ✓。
            //   ⚠️ 代价说清楚：两行的键数不同（7 / 8）⇒ 两行的键宽会略不一样，
            //   「↑↓ 与上一行同列」这个原来的意图**保不住**了 —— 但**不许切边优先** ✓。
            flex(1f)          // 与 keyButton 同宽，否则整列会被顶偏（见 keyButton 的说明）
            // ⚠️⚠️ **这三行是从 `iconKeyButton` 搬过来的**（2026-09-28 ✓）——
            //   它是键行上**唯一一直能点的那个**（点它会弹输入法，实测 ✓）。
            //   原来这里只有 `width` ＋ `padding(6f)` —— **没有 `height`、也不居中** ⇒
            //   现象是"画得出来，点上去毫无反应"（见 §276~§281）。
            height(KEY_HEIGHT)
            padding(0f)
            alignItemsCenter()
            justifyContentCenter()
            borderRadius(4f)
            backgroundColor(if (active()) activeColor else Ds.Color2.border)
            // ★ 按下瞬间要有反馈：active 表示"键是否生效"，是**状态**；
            //   按下高亮是**瞬时动作**。两者不是一回事，缺了后者点上去没手感。
            highlightBackgroundColor(dim(if (active()) activeColor else Ds.Color2.border))
            accessibility("修饰键 " + label + (if (active()) "，已开启" else ""))
        }
        Text { attr { text(label); fontSize(KEY_FONT); color(if (active()) Color.WHITE else KEY_FG) } }
        event { click { onClick() } }
    }
}

/** 简易按钮：Kuikly DSL 没有内置 Button，按参考项目做法用 View + Text + click。 */
/**
 * 文字/底色**会变**的按钮。
 *
 * ## 为什么需要这个重载
 *
 * Kuikly 只追踪 `attr{}` / `vif{}` **里面**的读取。直接写
 * `actionButton(if (ctx.busy) "…" else "…")` 的话，参数是在**构建时**算的，
 * 之后无论状态怎么变，按钮上永远是第一次那个字
 * （实测踩到：「下载新版本」点下去不会变成「测速中…」，用户以为没点上）。
 *
 * 传 lambda 就把它挪进了 `attr{}`，从"算一次"变成"每次重绘都算"。
 * 接受 String 的那个重载保持不变，绝大多数按钮文字是静态的，不用改。
 */
internal fun ViewContainer<*, *>.actionButton(
    label: () -> String,
    bg: () -> Color,
    onClick: () -> Unit,
) {
    Button {
        attr {
            marginLeft(6f)
            padding(10f)
            borderRadius(6f)
            backgroundColor(bg())
            highlightBackgroundColor(dim(bg()))
            accessibility(label())
            titleAttr {
                text(label())
                fontSize(14f)
                color(Color.WHITE)
            }
        }
        event { click { onClick() } }
    }
}

/**
 * 图标 + 文字的动作按钮。
 *
 * 图标**画在文字左边**，共用同一个 Kuikly `Button`——
 * 这样按下高亮、尺寸、圆角都跟纯文字按钮一致，不会出现"两种按钮长得不一样"。
 */
internal fun ViewContainer<*, *>.iconActionButton(
    label: String,
    bg: Color,
    icon: ViewContainer<*, *>.() -> Unit,
    onClick: () -> Unit,
) {
    Button {
        attr {
            marginLeft(Ds.Space.xs)
            padding(Ds.Space.md)
            borderRadius(Ds.Radius.control)
            backgroundColor(bg)
            highlightBackgroundColor(dim(bg))
            accessibility(label)
            flexDirectionRow()
            alignItemsCenter()
        }
        // 图标**画在 Button 内部**，跟文字共用同一个按下高亮
        icon()
        Text {
            attr {
                text(label)
                fontSize(Ds.Type.body)
                color(Ds.Color2.text)
                marginLeft(Ds.Space.sm)
            }
        }
        event { click { onClick() } }
    }
}

/** 只有图标的按钮（顶栏的「会话」用它）。 */
internal fun ViewContainer<*, *>.iconOnlyButton(
    label: String,
    bg: Color,
    icon: ViewContainer<*, *>.() -> Unit,
    onClick: () -> Unit,
) {
    Button {
        attr {
            padding(Ds.Space.md)
            borderRadius(Ds.Radius.control)
            backgroundColor(bg)
            highlightBackgroundColor(dim(bg))
            accessibility(label)
        }
        icon()
        event { click { onClick() } }
    }
}

/** 图标按钮（只有图标，没有文字）——键条上的 [键盘] 键用它。 */
internal fun ViewContainer<*, *>.iconKeyButton(
    icon: ViewContainer<*, *>.() -> Unit,
    onClick: () -> Unit,
) {
    Button {
        attr {
            marginRight(5f)
            // ⚠️⚠️ **用弹性宽度，不用定宽**（2026-09-28 实测抓到溢出 ✗✓）：
            //   原来是 `width(KEY_WIDTH)`（46f）定死 ⇒ 第一行 7 个键、**第二行 8 个键**
            //   ⇒ 8 × (46 + 5 边距) ≈ 408dp **超过屏幕可用宽度** ⇒
            //   **第二行最右边的回车键被屏幕切掉** ✗（截图 `/tmp/keys_crop.png`：
            //   只能看到它左边缘一条）—— 而回车恰恰是终端里最常用的键 ✓。
            //   ⇒ 改成 `flex(1f)`：每一行**各自**把可用宽度分完，谁也不越界 ✓。
            //   ⚠️ 代价说清楚：两行的键数不同（7 / 8）⇒ 两行的键宽会略不一样，
            //   「↑↓ 与上一行同列」这个原来的意图**保不住**了 —— 但**不许切边优先** ✓。
            flex(1f)          // 与文字键同宽，否则整列会被顶偏（见 keyButton 的说明）
            height(KEY_HEIGHT)
            padding(0f)
            borderRadius(Ds.Radius.control)
            // ⚠️ **和文字键同一个底色** ✗✓（2026-10-01 ✓）：原来是 `neutralAction` ✓，
            //   它比文字键用的 `border` **亮一档** ✗ ⇒ 一行里两个图标键**自己跳出来** ✓，
            //   反而更像"重点"（见 [KEY_FG] 那段：要降的是对比度，不是尺寸 ✓）。
            backgroundColor(Ds.Color2.border)
            highlightBackgroundColor(dim(Ds.Color2.border))
            alignItemsCenter()
            justifyContentCenter()
        }
        icon()
        event { click { onClick() } }
    }
}

/**
 * 分段控件的一项（视图切换 / 布局切换共用）。
 *
 * **选中态必须由 [active] 这个 lambda 在 `attr {}` 里求值**——
 * Kuikly 只把 `attr {}` / `vif {}` 里的读取算作依赖；把布尔值当普通参数传进来，
 * 点完不会重组，高亮就停在原地（`actionButton` 的文案踩过同一个坑）。
 */
internal fun ViewContainer<*, *>.tabButton(
    label: String,
    active: () -> Boolean,
    activeBg: Long = ACCENT_TERMINAL,
    onClick: () -> Unit,
) {
    Button {
        attr {
            marginLeft(Ds.Space.xs)
            padding(Ds.Space.md)
            // ⚠️ 实测：这些标签原来只有约 **29dp** 高 ✗（远低于 Android 的 48dp 最小可点尺寸 ✓）
            // —— 当用户的我按换算后的坐标点了两次才点中 ✗，这就是证据 ✓。
            // 抬到 44dp：够稳，又不会把设置页撑得太长 ✓。
            height(44f)
            borderRadius(Ds.Radius.control)
            accessibility(label + (if (active()) "，已选中" else ""))
            // ⚠️ **选中样式只有一种**，不再按选项各配一个色。
            //
            // 原来每个选项带自己的强调色（终端=#2F6FEB、屏幕=绿、截图=棕），
            // 后果是实测看到的：**"终端"那个蓝正好是主操作蓝**——
            // 它看起来永远像个被按下的主按钮；而三个色各自都像"选中"，
            // 于是"当前到底是哪个视图"要靠猜（真机实测发现）。
            //
            // 选中 = 主操作蓝（这是"状态"），未选中 = 中灰。
            // [activeBg] 参数保留但**不再使用**，等调用点清干净再删。
            val base = if (active()) Ds.Color2.action else Ds.Color2.neutralAction
            backgroundColor(base)
            highlightBackgroundColor(dim(base))
            titleAttr {
                text(label)
                fontSize(Ds.Type.body)
                // 未选中时文字压在中灰上，用正文色；选中时压在主操作蓝上，用白
                color(if (active()) Color.WHITE else Ds.Color2.text)
            }
        }
        event { click { onClick() } }
    }
}

/** 「视图」开关：选中时用**这个视图自己的颜色**，点一下切一下。 */
internal fun ViewContainer<*, *>.toggleChip(
    label: String,
    active: () -> Boolean,
    activeBg: Long,
    onClick: () -> Unit,
) {
    tabButton(label, active, activeBg, onClick)
}

/** 带占位符的输入框 —— **单独占一行，且能换行**。
 *
 * 和上面 `field` 的区别就两条：里面用 `TextArea` 而不是 `Input`、
 * 高度按 `minLines` 算（单行的 `field` 是死数 `42f`）。
 *
 * ⚠️⚠️ **高度【必须写】，不写就点不动** ✗✓（2026-10-05 真机实测踩到 ✓✓）：
 *   我第一版写的是「不写 `height`，让它自己长」✗ —— 结果它**根本不长，塌成 0 高** ✓：
 *   外层 `View` 的高度不受约束 ⇒ 里面那个 `flex(1f)` 的 `TextArea` **分不到高度** ✓
 *   ⇒ **边框看得见、却点不动** ✓✓
 *   （真机症状：点它键盘不起 ✓，`input text` / `keyevent` 两种打法都不落字 ✓；
 *     **而同一页 IP 那个 `field`（有 `height(42f)`）一切正常** ✓ —— 这一对照才是定案证据 ✓）。
 *   ⇒ 教训：**`flex(1f)` 的子组件，父高度必须受约束** ✓。
 *     官方 `TextArea` 示例里外层 `View` 也是给了 `size(...)` 的 ✓
 *     （docs/API/components/text-area.md 的完整示例 ✓）。
 *   行高按 fontSize 的 ~1.45 倍估（13 × 1.45 ≈ 19），上下再各留 8 的内边距。
 *
 * 为什么需要它：连接串是**一整条 `aircontrol://connect?…`**，比屏幕宽得多。
 * 原来它和「连接并保存」按钮挤在同一个 Row 里，两头都受挤 —— 用户原话：
 * 「输入框内容好像没有左右边距，看着太丑了」。
 *
 * ⚠️ 内边距/描边/圆角**仍然归外层 View**（理由同上面那条官方文档依据）。
 */
internal fun ViewContainer<*, *>.fieldMultiline(
    placeholder: String,
    value: String,
    minLines: Int,
    onChange: (String) -> Unit,
) {
    View {
        attr {
            // ★ 这一行是【必须的】—— 理由见上面 KDoc 里那段真机实测（不写就点不动）。
            height(minLines * 19f + 16f)
            backgroundColor(Ds.Color2.surface)
            borderRadius(6f)
            border(inputStroke())
            marginRight(6f)
            padding(left = 10f, right = 10f, top = 8f, bottom = 8f)
        }
        TextArea {
            attr {
                flex(1f)
                fontSize(13f)
                color(Ds.Color2.text)
                placeholder(placeholder)
                placeholderColor(Ds.Color2.textFaint)
            }
            ref { it.view?.setText(value) }
            event { textDidChange { onChange(it.text) } }
        }
    }
}

/**
 * **分段控件的一项**（连接方式：扫码 / IP / 连接串）—— 2026-10-24 加。
 *
 * 原来这三种是三个独立的大按钮，选中的那个还是**主操作蓝** ⇒
 * 一屏里同时出现 3 个蓝块 + 下面「打开相机扫码」再一个蓝块，
 * 主次全糊在一起。分段控件把“选择”降成**表面高亮 + 蓝字**，
 * 把实心蓝留给真正的下一步动作。
 */
internal fun ViewContainer<*, *>.segmentedChip(
    label: String,
    active: () -> Boolean,
    onClick: () -> Unit,
) {
    Button {
        attr {
            flex(1f)
            height(38f)
            borderRadius(Ds.Radius.control)
            backgroundColor(if (active()) Ds.Color2.surfaceHi else Ds.Color2.transparent)
            highlightBackgroundColor(dim(Ds.Color2.surfaceHi))
            alignItemsCenter()
            justifyContentCenter()
            accessibility(label + (if (active()) "，已选中" else ""))
            titleAttr {
                text(label)
                fontSize(Ds.Type.body)
                color(if (active()) Ds.Color2.text else Ds.Color2.textDim)
            }
        }
        event { click { onClick() } }
    }
}
