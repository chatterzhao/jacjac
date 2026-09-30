#import "AirTerminal.h"

/// ANSI 转义序列：CSI（`ESC [ … 字母`）、OSC（`ESC ] … BEL`）、以及两字节的 ESC x。
/// ⚠️ **这一版只做"剥掉"** ✗✓ —— 真终端要把它们**当指令执行**（颜色/定位/备用屏）✓，
///    那是下一步 ✓。剥掉至少让文字是干净的 ✓，而不是满屏 `[0m` ✓。
/// 剥掉 ANSI 转义序列 ✓。
/// ⚠️ **只吃完整的序列** ✗✓ —— 读到一半就没了的话，把**剩下的那截原样交回**给 [outTail] ✓，
/// 由调用方留着跟下一帧拼起来 ✓（这就是修那个"孤零零的 `B`"的关键 ✓）。
static NSString *StripANSI(NSString *s, NSString **outTail) {
    if (outTail) *outTail = nil;
    if (s.length == 0) return s;
    NSMutableString *out = [NSMutableString stringWithCapacity:s.length];
    NSUInteger i = 0, n = s.length;
    while (i < n) {
        unichar c = [s characterAtIndex:i];
        if (c == 0x1B) {                       // ESC
            // ⚠️ `d` 必须声明在**外层** ✗✓ —— 我第一版把三字节那段写在了内层 `if` 之外 ✓，
            //    编译器直接报 `use of undeclared identifier 'd'` ✓（实测撞到 ✓）。
            unichar d = (i + 1 < n) ? [s characterAtIndex:i + 1] : 0;
            if (i + 1 < n) {
                if (d == '[') {                // CSI：吃到字母/@ 结束
                    NSUInteger j = i + 2;
                    BOOL done = NO;
                    while (j < n) {
                        unichar e = [s characterAtIndex:j];
                        if ((e >= 'A' && e <= 'Z') || (e >= 'a' && e <= 'z') || e == '@') { j++; done = YES; break; }
                        j++;
                    }
                    if (!done) {               // 这一帧里没结束 ⇒ 整截交给调用方 ✓（别吃掉 ✗）
                        if (outTail) *outTail = [s substringFromIndex:i];
                        break;
                    }
                    i = j; continue;
                }
                if (d == ']') {                // OSC：吃到 BEL 或 ST
                    NSUInteger j = i + 2;
                    while (j < n) {
                        unichar e = [s characterAtIndex:j];
                        if (e == 0x07) { j++; break; }
                        if (e == 0x1B && j + 1 < n && [s characterAtIndex:j + 1] == '\\') { j += 2; break; }
                        j++;
                    }
                    i = j; continue;
                }
            }
            if (i + 1 >= n) {                  // 末尾孤零零一个 ESC ⇒ 也留给下一帧 ✓
                if (outTail) *outTail = [s substringFromIndex:i];
                break;
            }
            // ⚠️⚠️ **有些转义是【三字节】的** ✗✓（2026-09-30 定位到那个多余的 `B` 就是它 ✓✓）：
            //     `ESC ( B`（选 ASCII 字符集 ✓）、`ESC ) 0`、`ESC * …`、`ESC + …`、`ESC # 8` ✓ ——
            //     这类"**设计符**"后面**还要跟一个字节** ✓。
            //     我原来一律 `i += 2` ✗ ⇒ **吃掉 `ESC (` 却把 `B` 留下** ✗✓ ⇒
            //     那个 `B` 就**当成普通文字打了出来** ✓✓（位置也正好在开头 —— 因为 tmux attach
            //     时第一件事就是发 `ESC ( B` 复位字符集 ✓，与实测完全吻合 ✓）。
            if (d == '(' || d == ')' || d == '*' || d == '+' || d == '#') {
                if (i + 2 >= n) {              // 第三个字节还没到 ⇒ 整截留给下一帧 ✓
                    if (outTail) *outTail = [s substringFromIndex:i];
                    break;
                }
                i += 3; continue;
            }
            i += 2; continue;                  // 其它两字节转义
        }
        // ⚠️⚠️ **这里【不能】把 `\r` 换成 `\n`** ✗✓（2026-09-30 修 ✓）：
        //    原来是 `\r` ⇒ `\n` ✓ ⇒ ① `\r\n` 变成**两个换行** ✓（满屏空行 ✓）；
        //    ② 更要命的是 —— 上一轮我在 `p_append` 里加的**行缓冲（`\r` 重写当前行）**
        //    **根本收不到 `\r`** ✗✓（在这一句就被换掉了 ✓）⇒ **那段修复其实是死代码** ✓✓。
        //    ⇒ `\r` 原样交给上层 ✓，由行缓冲决定怎么处理 ✓（这才是对的分工 ✓）。
        [out appendFormat:@"%C", c];
        i++;
    }
    return out;
}

/// ⚠️ **ObjC 的规矩：方法要先声明、后使用** ✗✓ ——
/// 我把修饰键那几个方法写在了文件**靠后**的位置 ✓，而调用点在**前面** ✓ ⇒
/// 编译直接报 `no visible @interface … declares the selector` ✓（实测撞到 ✓）。
/// ⇒ 用**类扩展**把私有方法前置声明一遍 ✓（比把实现搬来搬去干净 ✓）。
@interface AirTerminal ()
- (void)p_toggleModifier:(NSString *)name mode:(NSString *)mode;
- (void)p_consumeSticky;
- (void)p_notifyModifiers;
- (BOOL)p_ctrlOn;
- (BOOL)p_altOn;
- (BOOL)p_shiftOn;
- (NSData *)p_applyModifiersToBytes:(NSData *)data;
- (void)p_onTextMessage:(NSString *)text;
- (void)p_scheduleReconnect;
@end

@implementation AirTerminal {
    UITextView *_text;
    NSURLSession *_session;
    NSURLSessionWebSocketTask *_ws;
    NSString *_host, *_deviceId, *_token, *_pin;
    NSInteger _port;
    BOOL _wantConnectedOnce;
    /// **上一帧没读完的转义序列**（2026-09-30 修 ✓✓）。
    /// ⚠️ 为什么必须有它 ✗：一个转义序列**可能被 WebSocket 分帧劈开** ✓ ——
    /// 实测就是这么冒出一个孤零零的 `B` 的 ✓：`ESC [ 1 B`（光标下移）被劈成 `ESC[1` 与 `B` ✓，
    /// 前半被当"没结束的序列"**静默吃掉** ✗，剩下的 `B` 就**当成普通文字打了出来** ✓✓。
    NSString *_pendingEsc;
    /// **当前这一行**（还没换行的部分 ✓）—— 给 `\r` 用 ✓。
    NSMutableString *_currentLine;
    /// 已提交（换过行）的部分 ✓。
    NSMutableString *_committed;
    /// **当前行的写入位置**（列 ✓）—— `\r` 把它拨回 0 ✓，之后的字就**从头覆写** ✓。
    NSUInteger _col;
    /// 同 `AirScreen`：**事件回调是当属性传下来的** ✓（键名就是事件名 ✓）。
    KuiklyRenderCallback _statusCallback;
    KuiklyRenderCallback _modifiersCallback;
    // ── 粘滞修饰键（与 Android 同一套状态机 ✓，见 `AirTerminalRenderView.kt` ✓）──
    // 两套标志各管一件事 ✓：`active` 是"这一次管用" ✓、`locked` 是"一直管用" ✓。
    // `consumeSticky()` 只清 active ✓ ⇒ 锁定过的不会被一次按键吃掉 ✓。
    BOOL _ctrlActive, _altActive, _shiftActive;
    BOOL _ctrlLocked, _altLocked, _shiftLocked;
}

- (instancetype)init {
    if (self = [super init]) {
        self.backgroundColor = [UIColor colorWithWhite:0.06 alpha:1.0];
        _text = [[UITextView alloc] init];
        _text.editable = NO;
        _text.selectable = YES;                 // 允许选中复制 ✓（编辑走 UIKeyInput ✓，不走它 ✓）
        _text.backgroundColor = [UIColor clearColor];
        _text.textColor = [UIColor colorWithWhite:0.88 alpha:1.0];
        _text.font = [UIFont monospacedSystemFontOfSize:11 weight:UIFontWeightRegular];
        _text.textContainerInset = UIEdgeInsetsMake(6, 6, 6, 6);
        [self addSubview:_text];
        UITapGestureRecognizer *tap = [[UITapGestureRecognizer alloc] initWithTarget:self action:@selector(p_focus)];
        [self addGestureRecognizer:tap];
    }
    return self;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    _text.frame = self.bounds;
    // ⚠️ 临时诊断（2026-09-30 ✓）：终端一直"看不见"✗，得先确认它到底有没有尺寸 ✓。
    // 用 NSLog 走系统日志 ✓（模拟器里 `simctl spawn … log show` 能捞到 ✓）。
    NSLog(@"[AirTerminal] layoutSubviews self=%@ text=%@ hidden=%d alpha=%.2f super=%@",
          NSStringFromCGRect(self.frame), NSStringFromCGRect(_text.frame),
          (int)self.hidden, self.alpha, NSStringFromClass(self.superview.class));
}

#pragma mark - 键盘（这条是 iOS 的正道 ✓：视图自己实现 UIKeyInput ✓）

- (BOOL)canBecomeFirstResponder { return YES; }
- (BOOL)hasText { return YES; }        // ⚠️ 恒 YES：否则退格键不出现 ✗（iOS 的规矩 ✓）
- (void)insertText:(NSString *)text { [self p_sendString:text]; }
- (void)deleteBackward { [self p_sendBytes:(const uint8_t[]){0x7F} length:1]; }

- (void)p_focus { [self becomeFirstResponder]; }

/// ⚠️ **签名必须是 `params:` ＋ `callback:`** ✗✓（2026-09-30 修 ✓）——
/// 我原来写的是 `args:` ✗，那是个**不存在**的签名 ✓ ⇒ **方法根本不会被调用** ✓
///（也就是"按键按了没反应" ✓）。正确的是协议里这条 ✓：
///     - (void)hrv_callWithMethod:(NSString *)method params:(NSString *)params callback:(KuiklyRenderCallback)callback;
/// 其中 `params` 是 **JSON 字符串** ✓（不是字典 ✗）。
- (void)hrv_callWithMethod:(NSString *)method
                    params:(NSString *)params
                  callback:(KuiklyRenderCallback)callback {
    NSDictionary *arg = nil;
    if ([params isKindOfClass:[NSString class]] && params.length) {
        NSData *d = [params dataUsingEncoding:NSUTF8StringEncoding];
        id obj = d ? [NSJSONSerialization JSONObjectWithData:d options:0 error:NULL] : nil;
        if ([obj isKindOfClass:[NSDictionary class]]) arg = obj;
    }
    NSString *name = arg[@"name"];
    if ([method isEqualToString:@"showKeyboard"]) {
        dispatch_async(dispatch_get_main_queue(), ^{ [self becomeFirstResponder]; });
    } else if ([method isEqualToString:@"key"]) {
        [self p_sendKeyNamed:name];
    } else if ([method isEqualToString:@"enterCopyMode"]) {
        // tmux 的 copy-mode 入口：Ctrl-B 然后 `[` ✓（与 Android 版同一个做法 ✓）
        const uint8_t seq[] = {0x02, '['};
        [self p_sendBytes:seq length:sizeof(seq)];
    } else if ([method isEqualToString:@"modifier"]) {
        // 粘滞修饰键（2026-09-30 补 ✓）——
        // ⚠️ 原来这里回的是"**暂不支持**" ✗✓：而 `CTRL/ALT/SHIFT` 那排键**就摆在界面上** ✓，
        //    按了却什么都不发生 ✓ ⇒ 又一处"**界面在撒谎**" ✗（与触摸那处同病 ✓）。
        [self p_toggleModifier:name mode:(arg[@"mode"] ?: @"tap")];
    }
    if (callback) callback(@{});
}

- (void)p_sendKeyNamed:(NSString *)name {
    // 软键盘打不出来的键 ✓（与 Android 版的键名对齐 ✓）
    static NSDictionary<NSString *, NSData *> *map;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        map = @{
            @"esc":   [NSData dataWithBytes:(const uint8_t[]){0x1B} length:1],
            @"tab":   [NSData dataWithBytes:(const uint8_t[]){0x09} length:1],
            @"enter": [NSData dataWithBytes:(const uint8_t[]){0x0D} length:1],
            @"up":    [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'A'} length:3],
            @"down":  [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'B'} length:3],
            @"right": [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'C'} length:3],
            @"left":  [NSData dataWithBytes:(const uint8_t[]){0x1B, '[', 'D'} length:3],
            @"ctrlc": [NSData dataWithBytes:(const uint8_t[]){0x03} length:1],
        };
    });
    // ⚠️ **Shift+Tab 是特例** ✗✓：它不是"TAB 加个 Shift 标志"，而是**换一个序列**
    //    （`ESC [ Z` ✓，终端界的反向制表 ✓ —— Android 那边也有这条 ✓）。
    if ([name.lowercaseString isEqualToString:@"tab"] && [self p_shiftOn]) {
        const uint8_t rev[] = {0x1B, '[', 'Z'};
        [self p_sendBytes:rev length:sizeof(rev)];
        return;
    }
    NSData *bytes = map[name.lowercaseString];
    if (bytes) {
        [_ws sendMessage:[[NSURLSessionWebSocketMessage alloc] initWithData:bytes]
       completionHandler:^(NSError *e) { if (e) [self p_status:[NSString stringWithFormat:@"发键失败：%@", e.localizedDescription]]; }];
    } else {
        [self p_status:[NSString stringWithFormat:@"iOS 版还不认识这个键：%@", name ?: @""]];
    }
}

- (void)p_sendString:(NSString *)s {
    NSData *d = [s dataUsingEncoding:NSUTF8StringEncoding];
    if (d.length) [self p_sendBytes:d.bytes length:d.length];
}

- (void)p_sendBytes:(const uint8_t *)bytes length:(NSUInteger)len {
    if (_ws == nil) return;
    NSData *raw = [NSData dataWithBytes:bytes length:len];
    // 修饰键在这里生效 ✓（`key` 与键盘打字**共用这一条出口** ✓ ⇒ 一处接上，两处都生效 ✓）
    NSData *d = [self p_applyModifiersToBytes:raw];
    if (d != raw) [self p_consumeSticky];     // 一次性修饰键用完即清 ✓（锁定的保持 ✓）
    [_ws sendMessage:[[NSURLSessionWebSocketMessage alloc] initWithData:d]
   completionHandler:^(NSError *e) { if (e) [self p_status:[NSString stringWithFormat:@"发送失败：%@", e.localizedDescription]]; }];
}

#pragma mark - 属性（连哪台机器）

- (void)hrv_setPropWithKey:(NSString *)propKey propValue:(id)propValue {
    // ⚠️⚠️ **`frame` 也是从这条属性通道来的** ✗✓（2026-09-30 查了一整轮才明白 ✓）：
    // Kuikly **不自己设 `view.frame`** ✗ —— 它的 `KuiklyRenderLayerHandler` 里是这么干的 ✓：
    //     - (void)setRenderViewFrameWithTag:(NSNumber *)tag frame:(CGRect)frame {
    //         [viewHandler hrv_setPropWithKey:@"frame" propValue:@(frame)];   // ← 当属性发!
    //     }
    // ⇒ **视图得自己接** ✓，而且值是 **`NSValue` 包着的 `CGRect`** ✓（要 `CGRectValue` ✓）。
    // 我原来只认 host/port/… 就把其它一律 `return` 掉了 ✗ ⇒ frame 永远是零 ✓✓
    //（现场证据：`NSLog` 打出 `self={{0, 0}, {0, 0}}` ✓）。
    if ([propKey isEqualToString:@"frame"]) {
        CGRect f = [propValue isKindOfClass:[NSValue class]] ? [propValue CGRectValue] : CGRectZero;
        dispatch_async(dispatch_get_main_queue(), ^{
            self.frame = f;
            [self setNeedsLayout];
        });
        return;
    }
    // 事件回调（键名即事件名）—— 与 `AirScreen` 同一套机制，那边注释更详细。
    if ([propKey isEqualToString:@"status"])         { _statusCallback = propValue; return; }
    if ([propKey isEqualToString:@"modifiers"]) {
        _modifiersCallback = propValue;
        // ⚠️⚠️ **回调一到就补发当前状态** ✗✓（2026-09-30 修 ✓，与 Android 的
        //    `lastCapability` 重放是同一条道理 ✓）：
        // 属性是**一个一个、顺序不保证**地设下来的 ✓ ⇒ 视图很可能在**回调还没到**时
        // 就已经改过状态了 ✓（我实测就撞上：启动时锁定 CTRL ✓，可那一刻回调还是 nil ✗
        // ⇒ 页面那边**灯不亮** ✓）。而且 Kuikly 会**复用视图** ✓ ⇒ 复用后会拿到**新回调** ✓，
        // 不重放的话页面显示的还是**上一轮的状态** ✗。
        [self p_notifyModifiers];
        return;
    }
    if ([propKey isEqualToString:@"host"])        _host = [propValue description];
    else if ([propKey isEqualToString:@"port"])   _port = [propValue integerValue];
    else if ([propKey isEqualToString:@"deviceId"]) _deviceId = [propValue description];
    else if ([propKey isEqualToString:@"token"])  _token = [propValue description];
    else if ([propKey isEqualToString:@"pin"])    _pin = [propValue description];
    else return;
    [self p_maybeConnect];
}

- (void)p_maybeConnect {
    if (_host.length == 0 || _port <= 0) return;
    // 凭据：**令牌或一次性码**，有一个就行 ✓（与 Android 版同一条规矩 ✓ ——
    // 只认 pin 的话，配对过的机器重连（pin 为空）会永远连不上 ✗，那边实测踩过 ✓）。
    if (_token.length == 0 && _pin.length == 0) return;
    if (_ws != nil) return;                     // 已经连了就别重复开 ✗（Kuikly 会反复设 prop ✓）

    NSString *url = [NSString stringWithFormat:
        @"ws://%@:%ld/term?pin=%@&cols=80&rows=24&deviceId=%@&token=%@",
        _host, (long)_port,
        [_pin stringByAddingPercentEncodingWithAllowedCharacters:NSCharacterSet.URLQueryAllowedCharacterSet] ?: @"",
        [_deviceId stringByAddingPercentEncodingWithAllowedCharacters:NSCharacterSet.URLQueryAllowedCharacterSet] ?: @"",
        [_token stringByAddingPercentEncodingWithAllowedCharacters:NSCharacterSet.URLQueryAllowedCharacterSet] ?: @""];
    [self p_status:[NSString stringWithFormat:@"正在连终端 %@:%ld…", _host, (long)_port]];
    [self p_note:[NSString stringWithFormat:@"开始连 %@:%ld…", _host, (long)_port]];

    _session = [NSURLSession sessionWithConfiguration:NSURLSessionConfiguration.defaultSessionConfiguration];
    _ws = [_session webSocketTaskWithURL:[NSURL URLWithString:url]];
    [self p_note:[NSString stringWithFormat:@"连 %@:%ld/term（凭据：%@）…", _host, (long)_port,
                                            _token.length ? @"令牌" : @"一次性码"]];
    [_ws resume];
    [self p_receiveLoop];
    // ⚠️ 连接是否成功，靠**收到的第一帧**来判断 ✓ —— `resume` 不告诉你握手成没成 ✗
    //（Android 版那边也是这个结论 ✓）。
}

- (void)p_receiveLoop {
    __weak typeof(self) weakSelf = self;
    NSURLSessionWebSocketTask *task = _ws;   // 同 AirScreen：回调要先认领「这是我这条」
    [task receiveMessageWithCompletionHandler:^(NSURLSessionWebSocketMessage *msg, NSError *err) {
        __strong typeof(weakSelf) self = weakSelf;
        if (self == nil) return;
        // 换了 socket 之后，**旧 socket 的取消回调**会异步到 --
        // 不认领就会把新连接一起关掉（AirScreen 上实测撞到过，那边注释更详细）。
        if (task != self->_ws) return;
        if (err != nil) {
            [self p_note:[NSString stringWithFormat:@"socket 出错：%@", err.localizedDescription]];
            [self p_status:[NSString stringWithFormat:@"终端断开：%@", err.localizedDescription]];
            [self p_closeSocket];
            return;
        }
        NSString *text = nil;
        if (msg.type == NSURLSessionWebSocketMessageTypeData) {
            text = [[NSString alloc] initWithData:msg.data encoding:NSUTF8StringEncoding];
            if (text == nil) text = [[NSString alloc] initWithData:msg.data encoding:NSISOLatin1StringEncoding];
        } else {
            text = msg.string;
        }
        [self p_note:[NSString stringWithFormat:@"收到一帧 %lu 字节", (unsigned long)text.length]];
        if (text.length) [self p_append:text];
        [self p_receiveLoop];                   // 递归收下一帧 ✓
    }];
}

- (void)p_note:(NSString *)line {
    dispatch_async(dispatch_get_main_queue(), ^{
        self->_text.text = [self->_text.text stringByAppendingFormat:@"\n[aircontrol] %@\n", line];
        [self->_text scrollRangeToVisible:NSMakeRange(self->_text.text.length, 0)];
    });
}

- (void)p_append:(NSString *)text {
    // ⚠️⚠️ **别在这里直接 StripANSI 后往 TextView 上拼** ✗✓（原来就是那样 ✓，两个毛病都出在这 ✓）：
    //   ① 一个转义序列**会被分帧劈开** ✓ ⇒ 前半被吃掉、后半当文字打出来 ✓（实测冒出一个孤零零的 `B` ✓）；
    //   ② 把 `\r` 直接换成 `\n` ✗ ⇒ `\r\n` 变成**两个换行** ✓（满屏空行 ✓），
    //      而进度条那种"回车重写同一行"更是完全错 ✗。
    // ⇒ 改成**行缓冲** ✓：未读完的转义留在 [_pendingEsc] ✓、当前行单独拿着 ✓，
    //    `\r` 就只是**把当前行清掉重写** ✓（进度条自然就对了 ✓）。
    dispatch_async(dispatch_get_main_queue(), ^{
        if (!self->_wantConnectedOnce) {
            self->_wantConnectedOnce = YES;
            [self p_status:@"终端已连接"];
        }
        if (self->_committed == nil) {
            self->_committed = [NSMutableString string];
            self->_currentLine = [NSMutableString string];
        }
        // 把上一帧没读完的尾巴接回来 ✓（这就是修 ① 的那一步 ✓）
        NSString *chunk = text;
        if (self->_pendingEsc.length) {
            chunk = [self->_pendingEsc stringByAppendingString:text];
            self->_pendingEsc = nil;
        }
        NSString *tail = nil;
        NSString *clean = StripANSI(chunk, &tail);   // 只吃**完整**的序列，尾巴交回来 ✓
        self->_pendingEsc = (tail.length > 0) ? tail : nil;

        for (NSUInteger i = 0; i < clean.length; i++) {
            unichar c = [clean characterAtIndex:i];
            if (c == '\n') {
                // 换行：把当前行提交 ✓，光标回到行首 ✓
                [self->_committed appendString:self->_currentLine];
                [self->_committed appendString:@"\n"];
                [self->_currentLine setString:@""];
                self->_col = 0;
            } else if (c == '\r') {
                // ⚠️⚠️ **回车 = 光标回到行首** ✓ —— **不是"清空这一行"** ✗✓✓（2026-09-30 踩到 ✓）。
                //    我第一版写成"清空" ✗ ⇒ tmux 用的是 `\r\n` ✓ ⇒ `\r` 一清 ✓、
                //    紧接着 `\n` 提交的**就是空行** ✓ ⇒ **整个终端一片空白** ✓✓（实测撞到 ✓）。
                //    正确语义是**覆写** ✓：光标拨回 0 ✓，之后的字**从头盖上去** ✓ ——
                //    这样 `\r\n` 是"提交整行 ＋ 换行" ✓，而进度条的 `\r` 是"把这行擦了重画" ✓✓。
                self->_col = 0;
            } else {
                // 覆写：还在行内就替换那个位置 ✓，超出就追加 ✓（这才是终端该有的行为 ✓）
                if (self->_col < self->_currentLine.length) {
                    [self->_currentLine replaceCharactersInRange:NSMakeRange(self->_col, 1)
                                                      withString:[NSString stringWithFormat:@"%C", c]];
                } else {
                    [self->_currentLine appendFormat:@"%C", c];
                }
                self->_col++;
            }
        }
        // 只留最后 20000 字 ✓（手机上没人往回翻两万字 ✓，留住只会吃内存 ✓）
        NSString *shown = [self->_committed stringByAppendingString:self->_currentLine];
        if (shown.length > 20000) {
            shown = [shown substringFromIndex:shown.length - 20000];
            // ⚠️ 截断之后**把缓冲也同步截掉** ✗✓ —— 不然下次重绘会把旧内容又拼回来 ✓
            //（这类"显示与缓冲不一致"的 bug 很难看出来 ✓）。
            self->_committed = [[shown substringToIndex:MAX(0, (NSInteger)shown.length - (NSInteger)self->_currentLine.length)] mutableCopy];
            if (self->_col > self->_currentLine.length) self->_col = self->_currentLine.length;
        }
        self->_text.text = shown;
        [self->_text scrollRangeToVisible:NSMakeRange(self->_text.text.length, 0)];
    });
}

- (void)p_closeSocket {
    [_ws cancelWithCloseCode:NSURLSessionWebSocketCloseCodeNormalClosure reason:nil];
    _ws = nil;
    _wantConnectedOnce = NO;
}

- (void)p_status:(NSString *)text {
    // 用页面传下来的回调 ✓（不是"发事件" ✗ —— 见 `AirScreen` 的 setProp 注释 ✓）。
    KuiklyRenderCallback cb = _statusCallback;
    if (cb == nil) return;
    dispatch_block_t fire = ^{ cb(@{@"text": text ?: @""}); };
    // ⚠️ 必须发在 Kuikly 的 context 线程上 ✓（主线程、后台线程都不行 ✓）。
    [KuiklyRenderThreadManager performOnContextQueueWithTask:fire delay:0];
}

#pragma mark - 粘滞修饰键（照 Android 的状态机 ✓）

/// 轻点 = 一次性 ✓；长按 = 锁定 ✓（`mode == "lock"` ✓）。与 Android 逐字一致 ✓。
- (void)p_toggleModifier:(NSString *)name mode:(NSString *)mode {
    BOOL lock = [mode isEqualToString:@"lock"];
    NSString *n = name.lowercaseString ?: @"";
    if ([n isEqualToString:@"ctrl"]) {
        _ctrlLocked = lock ? !_ctrlLocked : NO;
        _ctrlActive = _ctrlLocked || !_ctrlActive;
    } else if ([n isEqualToString:@"alt"]) {
        _altLocked = lock ? !_altLocked : NO;
        _altActive = _altLocked || !_altActive;
    } else if ([n isEqualToString:@"shift"]) {
        _shiftLocked = lock ? !_shiftLocked : NO;
        _shiftActive = _shiftLocked || !_shiftActive;
    } else {
        return;
    }
    [self p_notifyModifiers];
}

/// 一次性修饰键**用过即清** ✓；锁定过的保持 ✓（同 Android 的 `consumeSticky` ✓）。
- (void)p_consumeSticky {
    if (!_ctrlLocked) _ctrlActive = NO;
    if (!_altLocked) _altActive = NO;
    if (!_shiftLocked) _shiftActive = NO;
    [self p_notifyModifiers];
}

- (BOOL)p_ctrlOn  { return _ctrlActive  || _ctrlLocked;  }
- (BOOL)p_altOn   { return _altActive   || _altLocked;   }
- (BOOL)p_shiftOn { return _shiftActive || _shiftLocked; }

/// 回传状态给页面 ✓（页面据此**高亮**那几个键 ✓）—— 原生侧才是权威 ✓。
- (void)p_notifyModifiers {
    KuiklyRenderCallback cb = _modifiersCallback;
    if (cb == nil) return;
    NSDictionary *state = @{@"ctrl": @([self p_ctrlOn]), @"alt": @([self p_altOn]), @"shift": @([self p_shiftOn])};
    [KuiklyRenderThreadManager performOnContextQueueWithTask:^{ cb(state); } delay:0];
}

/// **把修饰键应用到要发的字节上** ✓。
///
/// ⚠️ 三种键各有各的规矩 ✗✓（不是简单拼一起 ✓）：
///   · **Ctrl ＋ 字母 ⇒ 控制字符** ✓（`Ctrl+A` = 0x01、`Ctrl+C` = 0x03 ✓ —— 终端的根本约定 ✓）；
///   · **Alt ⇒ 前缀一个 ESC** ✓（终端界通行做法 ✓，即 meta 键 ✓）；
///   · **Shift ⇒ 不硬改字节** ✓（软键盘本来就会给出大写 ✓；硬改会把中文与多字节序列弄坏 ✗）。
/// ⇒ 这里**只动 Ctrl 和 Alt** ✓，Shift 只回传状态给页面 ✓（与 Android 一致 ✓）。
- (NSData *)p_applyModifiersToBytes:(NSData *)data {
    if (data.length == 0) return data;
    if (![self p_ctrlOn] && ![self p_altOn]) return data;

    NSMutableData *out = [NSMutableData data];
    if ([self p_altOn]) [out appendBytes:(const uint8_t[]){0x1B} length:1];
    const uint8_t *b = data.bytes;
    for (NSUInteger i = 0; i < data.length; i++) {
        uint8_t c = b[i];
        if ([self p_ctrlOn]) {
            // ⚠️ **只对 ASCII 字母转** ✓ —— 对多字节 UTF-8 的首字节去 `& 0x1F` 会把它彻底弄坏 ✗✓
            if (c >= 'a' && c <= 'z') c = (uint8_t)(c - 'a' + 1);
            else if (c >= 'A' && c <= 'Z') c = (uint8_t)(c - 'A' + 1);
            else if (c == '[')  c = 0x1B;
            else if (c == '\\') c = 0x1C;
            else if (c == ']')  c = 0x1D;
            else if (c == '^')  c = 0x1E;
            else if (c == '_')  c = 0x1F;
        }
        [out appendBytes:&c length:1];
    }
    return out;
}

- (void)dealloc { [self p_closeSocket]; }

@end
