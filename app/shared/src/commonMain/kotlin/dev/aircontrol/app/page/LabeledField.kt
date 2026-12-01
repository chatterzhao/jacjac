package dev.aircontrol.app.page

// ⚠️ **这个文件是从 ConsolePage.kt 里搬出来的【页面模型】** ✗✓（2026-10-04 ✓）。
//
// 起因（用户原话 ✓）：「**这么大哥的文件早就应该重构了。一般超过 500 行就是不好的设计**」✓
//
// 搬过来的是 `labeledField`（带标题/提示/占位符的输入框 ✓） ✓ —— 它们本来就是【连着的】一片 ✓，
// 而且都是「页面自己用的数据形状」✓ ⇒ 住在一起 ✓。
//
// ⚠️ 只改了 `private` → `internal` ✓（跨文件要可见 ✓），**一个字没动** ✗。
// ⚠️ 判据是【逐像素】✗ 不是「编译过」✓。

import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.views.Input
import com.tencent.kuikly.core.views.Text
import com.tencent.kuikly.core.views.View
import dev.aircontrol.app.design.Ds


internal fun ViewContainer<*, *>.labeledField(
    title: String,
    hint: String,
    placeholder: String,
    value: String,
    /**
     * 用户点进这个输入框时叫一下。
     *
     * ⚠️ 存在的理由：软键盘一起来，**表单底部的按钮被推到可视区外** ✗ ——
     * 而 Kuikly 的 `pageHeight` **不随键盘缩小** ✗（2026-09-22 探测盒实测），
     * "把按钮固定在浮层底部"这条根本不通 ✗。能走的只剩**让表单自己滚** ✓。
     *
     * ⚠️ **必须排在 `onChange` 前面** —— 调用方用的是尾 lambda（`{ onChange }`），
     * 而 Kotlin 把尾 lambda 绑给**最后一个**参数；`onTap` 若排最后，
     * 那个 lambda 就会绑错、`onChange` 反而没传（实测编译报"Too many arguments"）。
     */
    onTap: () -> Unit = {},
    onChange: (String) -> Unit,
) {
    // 字段标题用次要文字 token：原来 #CFD8DC 是手挑的一个"不算亮也不算暗"的灰，
    // 和 hint 行的 textFaint、输入内容的 text 都不成体系。改成 textDim 后，
    // 标题 / 说明 / 内容正好是 textDim / textFaint / text 三级，层级清楚。
    Text { attr { text(title); fontSize(Ds.Type.body); color(Ds.Color2.textDim); marginTop(12f) } }
    Text {
        attr {
            text(hint)
            fontSize(11f)
            color(Ds.Color2.textFaint)
            marginTop(2f)
            marginBottom(4f)
        }
    }
    // ⚠️⚠️ **必须套一层横向容器，输入框才拿得到宽度** ✓✓（2026-09-25 修，用户实测 ✓）。
    //
    // 病根 ✓：原来这个 `Input` 只写了 `height(42f)` ✗、**没有宽度** ✓ → Kuikly 背后那个
    // **原生输入视图**（`KRTextFieldView`）被缩成 **2x2 像素** ✗✓ —— `dumpsys input_method` 里的原话：
    //     mServedView=…KRTextFieldView{… 32,663-34,665 …}      ← 2 像素宽
    // 而画面上那个灰底圆角框是 **Kuikly 自己画的** ✓ → 所以"看着像个输入框" ✓，
    // **点上去却什么都没有** ✗：软键盘不弹 ✓、`adb input text` 打进去的字也无处显示 ✓
    //（用户原话："所有文本框都无法输入" ✓）。
    //
    // 写法照同文件里**能用的那几处** ✓（675 行、4998 行 ✓）：**横向容器 + `flex(1f)`** ✓ ——
    // 在 Row 里 `flex(1f)` 才是"横向铺满" ✓（在 Column 里它管的是纵向 ✓，那是另一回事 ✓）。
    View {
        attr {
            flexDirectionRow()
            // ⚠️⚠️ **样式和内边距【都归这层 View】** ✗✓（2026-10-04 修 ✓✓，用户两次指出：
            //   「输入框内容好像没有左右边距，看着太丑了」✓）
            // ★ 依据是【官方文档】✓ —— `docs/API/components/basic-attr-event.md:1058` 原文：
            //     「**叶子组件不支持 padding 方法**，可使用 margin 方法达到相同的效果」✓
            //   而 `Input` 正是叶子组件 ✓ ⇒ `padding(...)` 和 `paddingLeft = …` **都编不过** ✗
            //   （我为此白编译了两次 ✗ —— 该一开始就查文档 ✓）
            // ★ 正解：让这层 View 承担 ✓ —— 背景 / 描边 / 圆角 / 高度 / **内边距** ✓，
            //   而 `Input` 在里面透明 + `flex(1f)` ✓ ⇒ 文字自然内缩 ✓，点哪儿都是这个可见的框 ✓✓。
            backgroundColor(Ds.Color2.surface)
            borderRadius(6f)
            border(inputStroke())
            height(42f)
            padding(left = 12f, right = 12f)
        }
        Input {
            attr {
                // ★ 就是这一句 ✓ —— 少了它，原生输入视图就缩成 2x2 ✓（见上面的注释 ✓）
                flex(1f)
                fontSize(13f)
                color(Ds.Color2.text)
                placeholder(placeholder)
                placeholderColor(Ds.Color2.textFaint)
            }
            ref { it.view?.setText(value) }
            event {
                // ⚠️ **这里绝不能再挂 `click`** ✗✓（2026-09-25 修 ✓）：
                // `Input` 上的 click 会挡输入 ✓（它不是本轮的根因 ✗，但确实是个隐患 ✓）。
                // 滚动改在**打字时**顺手做 ✓ —— 那时键盘已经起来了 ✓，逻辑上正是该滚的时刻 ✓✓。
                // ⚠️⚠️ **这里不能再调 `onTap()`** ✗✓（2026-10-25 修 ✓，由模拟器 E2E 抓出 ✓）：
                //   `ref { setText(value) }` 在每次组合时都会跑 ✓ ⇒ 每个字段都触发一次
                //   `textDidChange` ✓ ⇒ **一打开表单就调用三次 `scheduleFormScroll()`** ✓
                //   ⇒ 700ms 后表单自己滚到**底部** ✗（实测：点「+ 新建连接」后先被
                //   `scrollFormToTop()` 设回 0，又被这三条迟到 700ms 的滚动拽到底 ✓✓）。
                //   而"滚"真正要解决的是**键盘挡住按钮** ✓ —— 那件事已经由下面的
                //   `inputFocus` 覆盖 ✓（聚焦时键盘刚起，正是该滚的时刻 ✓）。
                textDidChange { onChange(it.text) }
                // ★★ **焦点一到就滚** ✗✓（2026-10-04 加 ✓✓，用户原话：
                //   「输入框光标选中还是不会自动上推」✓）
                // 病根 ✓：滚动原来只挂在 `textDidChange` 上 ✗ ⇒ **打完字才滚** ✓，
                //   而"框被键盘遮住"时**根本打不了字** ✗ ⇒ **死锁** ✓✓。
                // ★ 正解在官方文档里 ✓：`docs/API/components/input.md` 的 **`inputFocus` 事件** ——
                //   「输入框获取到焦点时触发」✓ ⇒ 一聚焦就滚 ✓，键盘刚起来就把框带到可视区 ✓✓。
                inputFocus { onTap() }
            }
        }
    }
}
