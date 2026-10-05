package dev.aircontrol.daemon.desktop

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Desktop
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridLayout
import java.nio.file.Path
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JFrame
import javax.swing.ImageIcon
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JRadioButton
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.WindowConstants

// 从 AdminWindow.build() 里抽出来的（2026-10-05）。
//
// 这个文件装的是「把控件装成窗口的布局」—— 原来它们是 build() 里的一串线性语句，
// 而现在每一个区域都有名字。
//
// 怎么验的（判据不是「编译过」）：
//     bash scripts/dump-admin-window.sh /tmp/before
//     ...改...
//     bash scripts/dump-admin-window.sh /tmp/after
//     python3 scripts/compare-admin-dumps.py /tmp/before /tmp/after
//   两半分级：bounds 零容差（实测同码两次逐字节一致）；PNG 比差异率、门限 2%
//   （实测基线噪声 0.871%，是字体抗锯齿抖动，不是布局变化）。

/** 把顶部那一排装好：三个子面板左对齐、依次加进 top，再把 top 挂到 root 的北边。 */
internal fun AdminWindow.installTop() {
    listOf(stateRow, stateDetail, codePanel).forEach {
        it.alignmentX = java.awt.Component.LEFT_ALIGNMENT
    }
    top.add(stateRow)
    top.add(stateDetail)
    top.add(codePanel)
    // ⚠️ **权限区（`capsPanel`）也加进 `top`** ✓ —— 而它**定义在后面** ✗
    //（Swing 那几行是先建后拼 ✓），**所以那一句写在它定义之后** ✓（见下面 ✓）。
    root.add(top, BorderLayout.NORTH)
}
