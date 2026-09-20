package dev.aircontrol.app.design

import com.tencent.kuikly.core.base.Color

/**
 * AirControl 的设计 token —— **唯一的取值来源**。
 *
 * ## 为什么要有这个文件
 *
 * 在这之前，界面里散着 **47 种硬编码颜色、7 级字号、4 种圆角**。
 * 那不是"设计得不够好"，是**根本没有设计**——每个值都是当时随手挑的，
 * 于是同一类东西在两处颜色不一样、字号差一级，看着就是"拼出来的"。
 *
 * 分三层（这是行业通行做法，DTCG 规范也是这个结构）：
 *
 * ```
 * 组件层   BtnBg        ← 代码里用这个
 * 语义层   Action        ← "这是主操作色"，不关心具体是哪个蓝
 * 原始层   Blue600       ← 裸值，**任何地方都不该直接用**
 * ```
 *
 * 代码里只允许出现**语义层**的名字。看到 `Color(0xFF...)` 就是漏网的。
 *
 * ## 这个应用的设计取向
 *
 * 它是**工具**，不是内容消费应用：终端、远程控制、长会话。
 * 所以：
 * - **深色为主**：长时间盯着终端，亮底刺眼
 * - **底色不用纯黑**：OLED 上纯黑与亮字的对比过硬，长时间看累。
 *   用带一点蓝的深灰（`#0D1117` 这一族，GitHub 暗色主题的取值思路）
 * - **颜色克制**：只有"状态"和"主操作"配有色，其余全是中性灰。
 *   满屏彩色等于没有重点
 * - **间距 4 的倍数**：8 是默认节奏，密集处 4，分区块 16/24
 */
object Ds {

    // ══════════════════════════════════════════════════════════════
    // 原始层：裸值。**代码里绝不要直接引用这里。**
    // ══════════════════════════════════════════════════════════════

    private object Raw {
        // 中性（带一点蓝的深灰，不是纯黑）
        const val N0 = 0xFF0D1117          // 最底
        const val N1 = 0xFF161B22          // 面板
        const val N2 = 0xFF1F262E          // 悬浮 / 选中
        const val N3 = 0xFF2A3138          // 描边 / 分隔
        const val N4 = 0xFF3A424B          // 更重的描边
        const val N5 = 0xFF6B7683          // 弱化文字
        const val N6 = 0xFF9BA7B4          // 次要文字
        const val N7 = 0xFFE6EDF3          // 主要文字

        // 主操作：蓝（比默认蓝冷一点，跟深色底更和谐）
        const val B500 = 0xFF3B82F6
        const val B600 = 0xFF2F6FEB
        const val B700 = 0xFF1F4FA8

        // 状态
        const val GREEN = 0xFF3FB950
        const val AMBER = 0xFFD29922
        const val RED = 0xFFE5484D
    }

    // ══════════════════════════════════════════════════════════════
    // 语义层：按**用途**取名。代码里用这一层。
    // ══════════════════════════════════════════════════════════════

    object Color2 {
        /** 页面最底。 */
        val bg = Color(Raw.N0)

        /** 卡片、面板、弹窗底。 */
        val surface = Color(Raw.N1)

        /** 悬浮、选中、列表当前项。 */
        val surfaceHi = Color(Raw.N2)

        /** 描边、分隔线。 */
        val border = Color(Raw.N3)

        /** 主文字。 */
        val text = Color(Raw.N7)

        /** 次要文字（说明、副标题）。 */
        val textDim = Color(Raw.N6)

        /** 弱化文字（提示、占位）。 */
        val textFaint = Color(Raw.N5)

        /** 完全透明——"没有底色但要占位"的场合。 */
        val transparent = Color(0x00000000)

        /** 可点击的文字 / 链接。 */
        val link = Color(Raw.B500)

        /** 主操作按钮底。 */
        val action = Color(Raw.B600)

        /** 主操作按钮按下。 */
        val actionPressed = Color(Raw.B700)

        /** 次要按钮底（灰）。 */
        val neutralAction = Color(Raw.N3)

        /** 次要按钮按下。 */
        val neutralActionPressed = Color(Raw.N4)

        /** **破坏性操作**（删除 / 撤销授权）。红色，处处一致。 */
        val destructive = Color(0xFF7F2A2E)      // 深红底：不抢眼但要能认出是危险操作
        val destructivePressed = Color(0xFF5E1F22)
        val destructiveText = Color(0xFFFFB4AB)

        /** 成功 / 连通。 */
        val success = Color(Raw.GREEN)

        /** 警告 / 待处理（断开、需要重连）。 */
        val warning = Color(Raw.AMBER)

        /** 错误 / 失败。 */
        val error = Color(Raw.RED)

        /**
         * 把一个色按透明度调淡——用于"浅底"（选中态的底色、遮罩）。
         *
         * 只调 alpha，不另出一套浅色板：**浅色底和原色天生就是同一个色相**，
         * 分两套维护迟早漂。
         */
        fun tint(c: Color, alpha01: Float): Color =
            Color(c.hexColor and 0xFFFFFFL, alpha01)
    }

    // ══════════════════════════════════════════════════════════════
    // 排版：Major Third (1.25) 级数，基准 13。
    //
    // 只有**五级**。之前散着 7 个字号，10/11/12/13 四级挤在一起，
    // 远看全是"小字"，层次等于没有。
    // ══════════════════════════════════════════════════════════════

    object Type {
        /** 极小：只用于状态徽标这种一两个字的场合。 */
        const val micro = 10f

        /** 说明文字、副标题。 */
        const val caption = 11.5f

        /** 正文（默认）。 */
        const val body = 13f

        /** 小标题、按钮。 */
        const val title = 15f

        /** 区段标题、弹窗标题。 */
        const val display = 19f
    }

    // ══════════════════════════════════════════════════════════════
    // 间距：4 的倍数。8 是默认节奏。
    // ══════════════════════════════════════════════════════════════

    object Space {
        /** 4 —— 图标与文字之间这种贴身距离。 */
        const val xs = 4f

        /** 8 —— **默认**。大多数内外边距用它。 */
        const val sm = 8f

        /** 12 —— 控件内部（按钮、输入框）。 */
        const val md = 12f

        /** 16 —— 区块之间。 */
        const val lg = 16f

        /** 24 —— 大区块之间。 */
        const val xl = 24f
    }

    // ══════════════════════════════════════════════════════════════
    // 圆角：三档。
    // ══════════════════════════════════════════════════════════════

    object Radius {
        /** 6 —— 控件（按钮、输入框、列表行）。 */
        const val control = 6f

        /** 10 —— 卡片、弹窗。 */
        const val card = 10f

        /** 全圆 —— 状态点、徽标。给一个大到一定圆的值即可。 */
        const val pill = 999f
    }

    // ══════════════════════════════════════════════════════════════
    // 尺寸：控件高度统一，避免"按钮高矮不一"。
    // ══════════════════════════════════════════════════════════════

    object Size {
        /** 状态点。 */
        const val dot = 9f

        /** 图标（画出来的）。 */
        const val icon = 16f

        /** 小控件（列表行里的按钮、键条）。 */
        const val controlSm = 32f

        /** 标准控件（表单按钮、输入框）。 */
        const val control = 40f

        /** 列表行里动作按钮的固定宽度——**等宽才整齐**。 */
        const val actionBtnW = 56f
    }

    // ══════════════════════════════════════════════════════════════
    // 动效：只留三档。多档等于没有节奏。
    // ══════════════════════════════════════════════════════════════

    object Motion {
        /** 120ms —— 按下反馈这种"立刻"的。 */
        const val fastMs = 120

        /** 200ms —— 展开/收起、淡入淡出。 */
        const val baseMs = 200

        /** 320ms —— 抽屉、弹窗这种大块移动。 */
        const val slowMs = 320
    }
}
