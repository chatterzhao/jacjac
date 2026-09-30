#import "AirScreen.h"

@implementation AirScreen {
    UILabel *_label;
}

- (instancetype)init {
    if (self = [super init]) {
        self.backgroundColor = [UIColor colorWithWhite:0.10 alpha:1.0];
        _label = [[UILabel alloc] init];
        _label.numberOfLines = 0;
        _label.font = [UIFont systemFontOfSize:11];
        _label.textColor = [UIColor colorWithWhite:0.8 alpha:1.0];
        _label.text = @"iOS 屏幕视图：占位实现\n（真画面待做）";
        [self addSubview:_label];
    }
    return self;
}

- (void)layoutSubviews {
    [super layoutSubviews];
    _label.frame = CGRectInset(self.bounds, 8, 8);
}

- (void)hrv_setPropWithKey:(NSString *)propKey propValue:(id)propValue {
    if (propValue == nil) return;
    NSString *text = [propValue isKindOfClass:[NSString class]] ? propValue : [propValue description];
    _label.text = [NSString stringWithFormat:@"iOS 屏幕视图：占位实现\n\n最近一次 %@ 属性：\n%@", propKey, text];
    [self setNeedsLayout];
}

@end
