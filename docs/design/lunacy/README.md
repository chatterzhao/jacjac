# UI/UX 线框（Lunacy 源文件）

按任务视图/三视图做的**手机端线框**放这里，**源文件一起入库** ✓。

## 约定

```
docs/design/lunacy/
  task-view.free         ← Lunacy 源文件（Save 到这里）
  exports/task-view@2x.png
  exports/runtime-picker@2x.png
```

- **源文件必须提交** ✓（`.free` 是纯文本/压缩包，可 diff 大小、可回溯）；
- 导出图放 `exports/` ✓，命名 `<屏幕>@2x.png` ✓；
- 别把 Lunacy 的缓存/自动备份放进来 ✗（只放 `.free` 与导出 ✓）。

## 当前线框（设计稿阶段，尚未绘制）

| 屏幕 | 要表达什么 | 对应文档 |
|---|---|---|
| 任务列表 | 运行中置顶；每条显示 runtime + 状态 | [../../three-views-and-task-model.md](../../three-views-and-task-model.md) §5 |
| 新建任务 / **选 Runtime** | 跟随 Agent 设置 + 每主机 runtime 列表 + **健康失败原因** | §4 |
| 任务详情 | 消息流 + 工具卡片（批准/拒绝）+ 顶部 runtime/model | §5 |
| 换运行时 | 说明"新开一轮、保留上下文摘要" | §2.1 |
| 远程视图 | 观察/操作两模式；全屏/小窗 | §5 |

> 架构图/交互图用 archify 生成（见 `../three-views-architecture.html`、`../three-views-flow.html`）；
> Lunacy 只用来画**手机端线框** ✓。
