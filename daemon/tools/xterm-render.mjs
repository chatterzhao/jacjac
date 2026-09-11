// 把 PTY 的原始字节用终端模拟器渲染成字符网格，打印出来。
//
// 用途：证明「字节 + 终端模拟器 = 屏幕」这条链路——这正是手机侧要做的事。
// PTY 吐出来的不是画面，是指令（ESC[2J 清屏、ESC[3;5H 定位…），
// 必须有东西**执行**它们、维护一张 (行,列) 网格。这个脚本用的就是这个东西。
//
// 用法：node tools/xterm-render.mjs <capture.bin> [cols] [rows]
// @xterm/headless 是 CJS 包，ESM 下要用 default import 解构
import pkg from '@xterm/headless';
import { readFileSync } from 'node:fs';

const { Terminal } = pkg;

const [file, cols = '80', rows = '24'] = process.argv.slice(2);
if (!file) {
    console.error('usage: node tools/xterm-render.mjs <capture.bin> [cols] [rows]');
    process.exit(2);
}

const term = new Terminal({
    cols: Number(cols),
    rows: Number(rows),
    allowProposedApi: true,
});

term.write(new Uint8Array(readFileSync(file)), () => {
    const buf = term.buffer.active;
    const lines = [];
    for (let y = 0; y < term.rows; y++) {
        const line = buf.getLine(buf.baseY + y);
        lines.push(line ? line.translateToString(true) : '');
    }
    process.stdout.write(lines.join('\n') + '\n');
});
