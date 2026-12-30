# 爬虫管理

原生 React + TypeScript + Semi Design。真实 API 分页、名称/调度状态/分组/标签/收藏/置顶过滤，新增、打开画布、正式运行、启停调度、组织标签、复制、导出、版本和回收站。正式运行、启停和回收均需用户确认；未自动执行任何外部操作。API 失败保留明确错误，不伪造成功。

完整旧版管理入口用于 Cron 配置、导入预览、参数化运行、批量管理等暂未原生化的功能；现有编辑器和后端权限仍保留。

离线浏览器测试：从前端目录运行 `npm run dev -- --port 18991`，另开终端执行 `python src/modules/workflow/tests/smoke.py`。使用 Playwright 自带 Chromium，环境变量 `WF_CHROMIUM_EXECUTABLE` 可指定本地浏览器。所有业务请求都被测试夹具拦截；真实任务不会被触发。
