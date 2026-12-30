# 流程编辑器迁移边界

- React / Semi Design 外层提供路由、流程结构检查、真实 mxGraph 缩放和适应画布。
- 内层是同源、完整的 `/editor.html`，沿用原有 23 种节点、扩展节点、原始 JSONProperty codec、撤销重做、节点调试、运行前检查、试跑、版本及草稿保存；没有另建简化节点格式。
- `graph/MxGraphAdapter` 仅桥接原画布实例，不抢占其模型、销毁或保存逻辑。React 生命周期卸载时只释放引用。
- `codec/inspectFlowXml` 只统计当前模型；原始 XML 字符串原样保留，不将未知节点或属性转为另一份可持久化 XML。禁止 DTD/实体声明，未知元数据不影响检查。
- 外部 React 路由通过 `window.crawlerEditorCanLeave(reason)` 委托原生编辑器未保存和保存中保护；退出成功后调用 `window.crawlerEditorSignedOut()`。原生工作台的完整编辑和配置功能可继续使用。

当前并非原生 React 重写完整 mxGraph 节点属性面板和工具条，而是无功能损失的迁移桥接；后续应逐项拆分后再替换。
