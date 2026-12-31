# 前后端分离改造

## 架构与开发

前端为独立 React 18 / TypeScript / Semi Design / Vite SPA，后端为独立 Spring Boot REST 和 WebSocket 服务。部署入口为 Nginx，由它提供静态文件并将已有 API、下载与 WebSocket 按原路径转发到后端；后端不再打包前端静态文件。不改变现有数据库、流程 XML、执行引擎及 SPI 插件接口。

- 开发：前端运行 `npm run dev`，Vite 同源代理默认后端 8088；后端从 `crawler-flow-backend/pom.xml` 独立构建。
- 部署：根目录 `docker compose up -d --build`，外部入口默认为本机 8088；前端和后端内部服务独立，MySQL 数据卷与 artifacts 附件卷保留。
- 生产：显式开启生产模式并配置随机密钥、强密码、HTTPS；可信 TLS 代理保留外部 Host，设置 `GF_PUBLIC_SCHEME=https`。不要直接向公网暴露后端服务。
- API 请求通过 Axios 使用同源会话，后端负责认证、角色授权、租户边界和 CSRF 校验；前端权限展示不是授权边界。WebSocket 的原有地址仍由同源入口提供。

## 渐进迁移和兼容

原有前端静态页面已移至独立前端 `public/`，完整兼容工作台位于 `/legacy-index.html`，原页面地址仍可使用。React 路由为 `/app/<module>`。管理功能收敛在统一 React 路由，使用相同后端接口和数据模型；历史页面源文件仅供回归和画布相关资源保留。

流程编辑器保留已有 mxGraph、原 XML 编解码、节点配置和调试逻辑，逐步封装为 React 模块；切换工作台页面时仍须保护未保存草稿。更换图引擎需另外建立可双向验证的格式兼容测试，不在本阶段做隐式格式转换。

## 回归验收标准

1. 后端 Maven 全量测试和可独立执行的 JAR，JAR 不包含前端静态页面。
2. 前端 npm ci、TypeScript 类型检查、Vite 构建，保留旧版 JS 逻辑测试。
3. 前端各模块可加载真实接口的返回格式；隔离模拟数据不代表正式生产验收。
4. Compose 冷启动、同源登录和权限、静态资源、WebSocket、数据库和附件持久化；运行 CI 后核验真实 MySQL 与镜像构建。
5. 不改动原有数据库或删除已有卷；先备份并核验现有卷名，再切换部署。保持原有项目名、连接参数和加密密钥。

## 第二阶段：统一 React 工作台

生产构建只提供一个工作台，历史管理页面地址（包括 legacy-index.html）重定向到 React 路由。开发源目录的历史页面、样式和测试仍保留，作为回归参考，不再作为独立应用发布。画布本身使用隔离的同源 mxGraph 引擎及原有节点控制代码，不能将这一点描述为图引擎重写。

| 功能域 | React 界面中的能力 |
| --- | --- |
| 仪表盘、任务、调度、系统监控 | 指标、趋势、质量排行、队列控制、冲突详情、Cron、日历策略及采样趋势 |
| 流程与模板 | 导入预览、停用导入、参数运行、试跑转正、历史原参数、批量管理、收藏、版本对比与草稿恢复 |
| 运行记录 | 真实输出游标分页、日志、增量进度、质量报告、三种单任务续跑及批量预检、全量筛选选择 |
| 数据治理 | 连接测试、数据源表结构、建表预检与确认、数据检索、批次对比、质量规则、分析、导出、归档、清理预览 |
| 安全与管理 | 凭据、限速、代理探活、API Key、用户角色、租户权限矩阵、审计、回收站与严格清除确认 |
| 平台、AI、告警 | 市场条目、用量配额、统一派发、推送设备、血缘与质量、AI 方案、选择器修复、清洗及诊断、规则、指派与重投 |
| 图形编辑 | React 路由、保留经回归验证的 mxGraph 节点引擎、XML、草稿及调试 |

前端构建成功不等同于全部功能已经验收。CI 增加真实 Docker Compose、MySQL 和浏览器端到端生命周期测试（tests/e2e）；无外部采集请求，使用合成流程、独立账号和数据卷。每次发布以当前提交 CI 为准；未经真实测试的外部集成、大规模负载及生产环境配置不作通过声明。

## 本地验证

```bash
mvn -f crawler-flow-backend/pom.xml clean package
cd crawler-flow-frontend
npm ci
npm run build
node tests/legacy/batch2-editor.test.cjs
node tests/legacy/data-center.test.cjs
# 浏览器回归（安装 Playwright 和 Chromium 后，全部请求为离线 fixture）
python tests/test_react_smoke.py
```

实际 CI 状态见仓库 Actions。不要使用测试示例数据作为生产验收记录。
