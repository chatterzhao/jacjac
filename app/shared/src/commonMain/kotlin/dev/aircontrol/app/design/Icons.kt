package dev.aircontrol.app.design

import com.tencent.kuikly.core.base.Border
import com.tencent.kuikly.core.base.BorderStyle
import com.tencent.kuikly.core.base.Color
import com.tencent.kuikly.core.base.ViewContainer
import com.tencent.kuikly.core.views.View

/**
 * 图标集 —— **用 View 画出来的矢量图形**，不引任何图标字体或图片资源。
 *
 * ## 为什么自己画
 *
 * 1. **Kuikly 是三个平台共用的**（Android / iOS / 鸿蒙）。图标字体要各平台配资源、
 *    字形还可能不一致；位图要出 @2x/@3x 好几套。用 `View` 画是**一份代码三个平台同形**，
 *    而且天然随主题色走。
 * 2. **设计规范里「零 emoji」是硬规则**。emoji 是机器生成感最强的痕迹，
 *    而且各平台字形差异极大（同一个感叹号在 Android 上是彩色方框）。
 *    要么用图标，要么用文字——不能用 emoji 顶替。
 * 3. 这个应用需要的图标很少（十来个），引一整套图标库反而更重。
 *
 * ## 约定
 *
 * ⚠️ 每个图标容器都带 `minWidth/minHeight`：Kuikly **没有 `flexShrink`**，
 * 放在行内布局里时固定宽度的子元素会被压扁（实测：图标被挤到 10px 宽，
 * 画出来的圆点溢到旁边的文字上）。`min` 尺寸是这里唯一能顶住的写法。
 *
 * 只**用矩形 + 圆角 + 描边拼**，不用旋转/路径——Kuikly 的跨平台一致性在基础图形上最稳。
 * 所有图标画在 `size × size` 的方框里（默认 [Ds.Size.icon]），[color] 决定颜色。
 */

/** 描边简写。Kuikly 的 `border()` 只收 [Border] 对象，没有 `border(w, color)`。 */
private fun stroke(width: Float, color: Color) = Border(width, BorderStyle.SOLID, color)

/** 一根小横条——图标的基本零件。 */
private fun ViewContainer<*, *>.bar(w: Float, h: Float, color: Color, top: Float = 0f, left: Float? = null) {
    View {
        attr {
            width(w)
            height(h)
            borderRadius(h / 2f)
            backgroundColor(color)
            if (left != null) absolutePosition(left, top) else marginTop(top)
        }
    }
}

/**
 * 汉堡菜单 —— 开抽屉。
 *
 * 三横线**长度递减**（等长的读起来像等号，递减的才像"还有内容"）。
 */
fun ViewContainer<*, *>.IconMenu(color: Color, size: Float = Ds.Size.icon) {
    val h = size * 0.1f
    View {
        attr { size(size, size); minWidth(size); minHeight(size); justifyContentCenter() }
        bar(size, h, color, top = 0f)
        bar(size * 0.78f, h, color, top = size * 0.24f)
        bar(size * 0.56f, h, color, top = size * 0.24f)
    }
}

/**
 * 更多 / 控制 —— **三点**。
 *
 * 为什么不是齿轮也不是滑杆：试过两版滑杆都画糊了——Kuikly 在这个场景下
 * 绝对定位不稳（容器被行内 flex 压扁时，绝对定位的子元素会溢出到文字上），
 * 而**行内排列的方块是这个框架里最可靠的原语**（汉堡图标一版就成了）。
 *
 * 三点是通用且无歧义的"更多"符号，配合旁边的「控制」二字，
 * 比一个画糊的齿轮清楚得多。**能画准的简单图形 > 画不准的精美图形。**
 */
fun ViewContainer<*, *>.IconMore(color: Color, size: Float = Ds.Size.icon) {
    val d = size * 0.22f
    View {
        attr {
            size(size, size)
            minWidth(size); minHeight(size)
            flexDirectionRow()
            alignItemsCenter()
            justifyContentCenter()
        }
        repeat(3) { i ->
            View {
                attr {
                    size(d, d)
                    borderRadius(Ds.Radius.pill)
                    backgroundColor(color)
                    marginLeft(if (i == 0) 0f else size * 0.17f)
                }
            }
        }
    }
}

/** 键盘 —— 圆角框 + 两行按键点。 */
fun ViewContainer<*, *>.IconKeyboard(color: Color, size: Float = Ds.Size.icon) {
    View {
        attr {
            width(size)
            height(size * 0.74f)
            borderRadius(3f)
            border(stroke(1.2f, color))
            padding(2.5f)
            justifyContentCenter()
        }
        repeat(2) { row ->
            View {
                attr {
                    flexDirectionRow()
                    justifyContentCenter()
                    marginTop(if (row == 0) 0f else 2.5f)
                }
                repeat(if (row == 0) 4 else 3) { i ->
                    View {
                        attr {
                            size(2.2f, 2.2f)
                            borderRadius(1f)
                            backgroundColor(color)
                            marginLeft(if (i == 0) 0f else 2.2f)
                        }
                    }
                }
            }
        }
    }
}

/** 垃圾桶 —— 删除。比一个叉号更能表达"删掉这条记录"。 */
fun ViewContainer<*, *>.IconTrash(color: Color, size: Float = Ds.Size.icon) {
    View {
        attr { width(size); height(size); minWidth(size); minHeight(size); alignItemsCenter(); justifyContentCenter() }
        bar(size * 0.82f, 1.6f, color, top = 0f)
        bar(size * 0.28f, 2f, color, top = size * 0.05f)
        View {
            attr {
                width(size * 0.68f)
                height(size * 0.56f)
                borderRadius(2f)
                border(stroke(1.3f, color))
                marginTop(size * 0.05f)
            }
        }
    }
}

/** 复制 —— 两张错开的纸。 */
fun ViewContainer<*, *>.IconCopy(color: Color, size: Float = Ds.Size.icon) {
    View {
        attr { width(size); height(size); minWidth(size); minHeight(size) }
        View {
            attr {
                absolutePosition(size * 0.26f, 0f)
                size(size * 0.6f, size * 0.6f)
                borderRadius(2f)
                border(stroke(1.3f, color))
            }
        }
        View {
            attr {
                absolutePosition(0f, size * 0.32f)
                size(size * 0.6f, size * 0.6f)
                borderRadius(2f)
                border(stroke(1.3f, color))
                backgroundColor(Ds.Color2.bg)
            }
        }
    }
}

/** 加号 —— 「新建」用。比文字「+」对齐更准、粗细可控。 */
fun ViewContainer<*, *>.IconPlus(color: Color, size: Float = Ds.Size.icon) {
    View {
        attr { size(size, size); minWidth(size); minHeight(size); justifyContentCenter() }
        bar(size * 0.8f, 1.8f, color, top = size * 0.4f)
        View {
            attr {
                width(1.8f)
                height(size * 0.8f)
                borderRadius(1f)
                backgroundColor(color)
                absolutePosition((size - 1.8f) / 2f, size * 0.1f)
            }
        }
    }
}

/**
 * 展开 / 收起指示。
 *
 * 画真正的雪佛龙要旋转，Kuikly 跨平台不稳；这里用**两段错开的短横**表达折角——
 * 形变最小、三个平台一致。[down] = true 时读作"可展开"。
 */
fun ViewContainer<*, *>.IconChevron(color: Color, down: Boolean, size: Float = Ds.Size.icon) {
    View {
        attr { size(size, size); minWidth(size); minHeight(size) }
        val yA = if (down) size * 0.34f else size * 0.5f
        val yB = if (down) size * 0.5f else size * 0.34f
        bar(size * 0.42f, 1.8f, color, top = yA, left = size * 0.06f)
        bar(size * 0.42f, 1.8f, color, top = yB, left = size * 0.52f)
    }
}

/**
 * 状态指示点。
 *
 * **所有状态同一个形状、只有颜色不同**，语义交给旁边的文字标签——
 * 这样色盲用户也能靠文字读懂，而不用去分辨一个 emoji 的表情。
 */
fun ViewContainer<*, *>.StatusDot(color: Color, size: Float = Ds.Size.dot) {
    View {
        attr {
            size(size, size)
            borderRadius(Ds.Radius.pill)
            backgroundColor(color)
        }
    }
}
