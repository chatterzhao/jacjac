#import "AirTerminal.h"

@implementation AirTerminal {
    UILabel *_label;
    NSString *_lastText;
}

- (instancetype)init {
    if (self = [super init]) {
        self.backgroundColor = [UIColor colorWithWhite:0.07 alpha:1.0];
        _label = [[UILabel alloc] init];
        _label.numberOfLines = 0;
        _label.font = [UIFont monospacedSystemFontOfSize:11 weight:UIFontWeightRegular];
        _label.textColor = [UIColor colorWithWhite:0.85 alpha:1.0];
        _label.text = @"iOS 终端视图：占位实现\n（真终端待做 —— Android 侧用的是 vendored Termux，是 Java）";
        [self addSubview:_label];
    }
    return self;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    _label.frame = CGRectInset(self.bounds, 8, 8);
}

#pragma mark - KuiklyRenderViewExportProtocol

/** Kuikly 每次更新属性都会调这里 ✓（**主线程** ✓）。 */
- (void)hrv_setPropWithKey:(NSString *)propKey propValue:(id)propValue {
    if (propValue == nil) return;
    // ⚠️ 这里**故意只做显示** ✗：先把"属性确实传到了原生"这件事坐实 ✓，
    //    真终端要的输入/输出、尺寸协商、光标那些，是下一步的事 ✓。
    NSString *text = [propValue isKindOfClass:[NSString class]] ? propValue : [propValue description];
    if (text.length > 4000) text = [text substringFromIndex:text.length - 4000];
    _lastText = text;
    _label.text = [NSString stringWithFormat:
        @"iOS 终端视图：占位实现（还没接真终端）\n\n最近一次 %@ 属性：\n%@", propKey, text];
    [self setNeedsLayout];
}

@end
