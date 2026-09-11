// 以「手机」的身份连上 daemon 的 /term 端点，驱动一个真 TUI，并把收到的字节渲染成屏幕。
//
// 这是终端管道服务端的端到端验证——手机侧要做的正是同一件事：
//   收到二进制帧 → 喂给终端模拟器 → 屏幕
//   按键 → 翻译成字节 → 发回去
//
// 用法：node tools/term-client-check.mjs [port] [pin]
import pkg from '@xterm/headless';

const { Terminal } = pkg;

const port = Number(process.argv[2] ?? 8080);
const pin = process.argv[3] ?? '1234';
const COLS = 80;
const ROWS = 24;

const term = new Terminal({ cols: COLS, rows: ROWS, allowProposedApi: true });
const ws = new WebSocket(`ws://127.0.0.1:${port}/term?pin=${pin}&cols=${COLS}&rows=${ROWS}`);
ws.binaryType = 'arraybuffer';

let received = 0;
ws.onmessage = (event) => {
    const bytes =
        event.data instanceof ArrayBuffer ? new Uint8Array(event.data) : new Uint8Array(event.data.buffer ?? []);
    received += bytes.length;
    term.write(bytes);
};

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** 把当前屏幕打印出来（等模拟器把已收到的字节消化完）。 */
function screen() {
    return new Promise((resolve) => {
        // write('') 的回调在队列排空后触发，确保渲染的是最新状态
        term.write('', () => {
            const buf = term.buffer.active;
            const lines = [];
            for (let y = 0; y < term.rows; y++) {
                const line = buf.getLine(buf.baseY + y);
                lines.push(line ? line.translateToString(true) : '');
            }
            resolve(lines.join('\n'));
        });
    });
}

/** 按键：这里只演示最朴素的一种——直接发字节。真实客户端由模拟器翻译按键。 */
const keys = (text) => ws.send(new TextEncoder().encode(text));

/** 控制指令：resize 走文本帧。 */
const resize = (cols, rows) => ws.send(JSON.stringify({ type: 'resize', cols, rows }));

ws.onopen = async () => {
    await sleep(1200); // 等 tmux attach 完成并重绘

    console.log('=== 1) attach 后的尺寸 ===');
    keys('stty size\r');
    await sleep(1200);
    console.log(await screen());

    console.log('\n=== 2) 客户端把尺寸改成 46x22 后 ===');
    resize(46, 22);
    await sleep(800);
    keys('stty size\r');
    await sleep(1200);
    console.log(await screen());

    console.log('\n=== 3) 在真终端里跑 vim（备用屏 TUI）===');
    // 尺寸被改小了，vim 会按 46 列重排——这正是「尺寸由手机决定」的效果
    keys('vim\r');
    await sleep(2000);
    console.log(await screen());

    keys(':q!\r');
    await sleep(500);
    console.log(`\n[term-client] 共收到 ${received} 字节原始输出`);

    ws.close();
    process.exit(0);
};

ws.onerror = (e) => {
    console.error('[term-client] 连接失败：', e.message ?? e);
    process.exit(1);
};
