# React 工作台预览（离线演示）

这些图片由本仓库独立前端的真实 Vite 构建产物在 Chromium 中渲染并截取，API 请求全部通过浏览器测试夹具返回合成数据，未连接生产或外部站点、未执行正式爬虫任务。用户名标注离线演示，使用原有 JSON/XML 示例流程。完整测试位于 `crawler-flow-frontend/tests/test_react_smoke.py`。

- dashboard：原生 React 仪表盘、趋势及实时运行统计。
- workflow：原生流程列表和管理入口。
- tasks：任务中心。
- scheduler：周调度日历及冲突视图。
- executions：运行记录及筛选。
- editor：React 外层与原有 mxGraph 兼容画布，保留 XML 格式与原有工具条。
