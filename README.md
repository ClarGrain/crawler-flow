# crawler-flow

可视化数据采集与流程编排平台。拖拽节点完成网页/API 请求、结构化提取、字段映射与清洗、条件循环、数据输出、文件导出、通知及定时调度。支持安全小样本试跑、统一任务队列、断点续跑、版本回滚、数据治理、凭据库、多租户隔离与角色权限；在仪表盘、任务中心、运行记录、数据中心、告警中心查看执行状态，并可通过插件机制扩展函数与节点。

在 [ClarGrain 的个人主页](https://clargrain.github.io/) 可以了解 crawler-flow 的设计思路、查看界面演示，也可以逛逛「Agent 办公室」。

## 界面预览

### React 工作台（独立前端）

真实前端构建产物的离线演示截图，不代表生产运行结果。

| React 仪表盘 | 流程列表 |
| --- | --- |
| [![React 仪表盘](docs/images/react/dashboard.webp)](docs/images/react/dashboard.webp) | [![流程列表](docs/images/react/workflow.webp)](docs/images/react/workflow.webp) |
| **任务中心** | **调度日历** |
| [![任务中心](docs/images/react/tasks.webp)](docs/images/react/tasks.webp) | [![调度日历](docs/images/react/scheduler.webp)](docs/images/react/scheduler.webp) |
| **运行记录** | **React + mxGraph 兼容编辑器** |
| [![运行记录](docs/images/react/executions.webp)](docs/images/react/executions.webp) | [![流程编辑器](docs/images/react/editor.webp)](docs/images/react/editor.webp) |

### 原版兼容工作台

以下原有界面图展示可用的兼容工作台（离线演示数据，非生产运行结果）。新版 React 工作台与原版完整功能入口并行提供；各模块的改造范围见[前后端分离说明](docs/frontend-backend-split.md)。

![功能架构示意](docs/images/current/overview.svg)

| 仪表盘 | 流程编辑器 |
| --- | --- |
| [![仪表盘](docs/images/current/dashboard.webp)](docs/images/current/dashboard.webp) | [![流程编辑器](docs/images/current/editor.webp)](docs/images/current/editor.webp) |
| **运行记录** | **批量续跑预检** |
| [![运行记录](docs/images/current/history.webp)](docs/images/current/history.webp) | [![批量续跑预检](docs/images/current/batch-resume.webp)](docs/images/current/batch-resume.webp) |
| **周调度日历** | **调度冲突详情** |
| [![周调度日历](docs/images/current/calendar.webp)](docs/images/current/calendar.webp) | [![调度冲突](docs/images/current/calendar-conflicts.webp)](docs/images/current/calendar-conflicts.webp) |

更多界面：[任务中心](docs/images/current/tasks.webp) · [数据中心](docs/images/current/data-center.webp) · [平台治理](docs/images/current/platform.webp) · [AI 中心](docs/images/current/ai.webp)。[截图说明](docs/images/current/README.md)。

## 功能矩阵

| 能力 | 说明 |
| --- | --- |
| 可视化编排 | 23 种可选节点及固定开始节点，搜索、快捷键、撤销/重做、复制粘贴、框选、自动布局、分组折叠；支持协作草稿、预检及轨迹回放 |
| 仪表盘 | 流程/数据源/今日执行/成功率、近 7 天趋势、失败 TOP；输出量、质量、耗时、执行次数排行及流程联动、告警与最近执行 |
| 请求节点 | 请求头模板、代理池轮换、超时和重定向控制、响应解码、失败分类；代理协议与端口校验 |
| JSON API 节点 | JSON 请求体、JSONPath 提取、HTTP 错误分支；空结果 fail/skip/warn 策略 |
| 浏览器渲染节点 | 正式执行支持另装 Playwright 真浏览器、等待选择器、滚动懒加载；可允许静态 HTTP 兜底，要求动态渲染时无驱动会失败；试跑仅静态 HTTP |
| 增量去重与 SQL | 已采记录库按 skip/update 策略过滤旧数据；SQL upsert 可按主键冲突更新其他列 |
| 失败重试 | 节点重试次数/间隔、指数退避及 Retry-After；默认仅明确只读/纯计算节点的可重试故障，写入型 HTTP 需显式确认远端幂等 |
| 数据提取与清洗 | 容器级提取、字段映射/类型转换、列表合并拆分，trim/去重/空值过滤/排序/截取等操作 |
| 文件与通知节点 | CSV/JSON/XLSX、公开图片及附件下载、钉钉/企业微信/飞书通知及通用 Webhook；安全试跑拒绝外部写入 |
| 表达式引擎与函数库 | 内置函数分组搜索与示例，CSS、XPath、JSONPath、字符串/列表/日期处理 |
| 定时调度 | Quartz Cron、单流程时区/工作日/补班与错过策略、启停、周日历同刻冲突检测及覆盖范围提示 |
| 运行记录 | 按日期、触发、状态、归因、耗时和输出量筛选；执行版本快照、节点轨迹、请求详情及质量报告；批量续跑预检、逐条结果与报告下载 |
| 任务中心及统一执行队列 | 手动、定时、参数、REST、续跑和平台派发共用准入；排队、暂停、恢复、取消、优先处理；即时进度刷新失败后重试；满足共享库和密钥条件时可跨实例恢复等待任务 |
| 流程管理及版本 | 分组、标签、收藏、批量操作、复制、JSON 导入/导出与 18 个示例模板；保存留版、版本对比和回滚 |
| 数据源 | 多数据源连接、健康检测、依赖检查、表/字段详情、建表 SQL 预览确认及 SQL 落库；租户归属校验 |
| 多用户权限 | 四角色、租户级能力矩阵、PBKDF2 密码哈希、会话撤权、登录限流及同源请求检查；全局租户、配额及全局审计仅限 default 租户管理员 |
| 告警中心 | 失败率/连续失败/耗时/数据源离线/输出质量等规则、自动指派、漏调度宽限、恢复记录与通知重试 |
| 数据质量报告 | 行数/字段数/重复率/空值率/字段分布；支持质量规则、失败隔离、拦截模式与质量评分 |
| 实时进度及单节点调试 | 安全画布试跑节点高亮、WebSocket 变量与日志；单节点隔离调试可检查输入/输出，不需完整执行 |
| Checkpoint 断点续跑 | 保存已完成节点与变量快照，支持失败点、失败队列及显式完整重跑；不保证外部操作自动回滚或幂等 |
| 数据中心 | 全批/字段查询、排序、批次对比、变更规则、异步 CSV/JSON/JSONL/XLSX 导出、定时归档、清理预览、本地自然语言分析 |
| 数据出口 API | 正式结构化输出提供租户级只读 API Key、分页/增量查询与下载、限速及签名链接 |
| 选择器测试 | 目标页面/HTML CSS 或 XPath 即时测试，显示匹配数/预览；编辑器预检区分 HEAD 不支持与实际请求未验证 |
| 登录态管理 | 租户级 Cookie/Session/Header AES-256-GCM 凭据、脱敏列表、密钥轮换、流程绑定和域名约束；过期提醒、主动探活及熔断 |
| 参数化安全试跑 | Schema 类型校验、敏感参数脱敏、1–10 行临时集，独立目标 HTTP 请求上限 10 次；拒绝外部写入，人工质量验收后转正 |
| 限速与 robots | 按域名限速/公平并发、429 退避、robots.txt 检查提示（不自动拦截）、代理池健康监控 |
| 选择器健康检查 | 手动/定时检查本租户流程选择器匹配数及历史基线，0 匹配/骤降告警；不自动改流程，动态或含参数地址需结合试跑 |
| AI 助手 | 自然语言生成流程、选择器修复、清洗建议、失败诊断、文本分类/摘要/字段提取；未配置模型时本地规则兜底，结果需人工确认 |
| 平台中心 | 流程/插件市场、租户与估算用量/配额、Worker 登记/心跳及统一队列派发、推送设备、血缘 CSV、质量评分与人工修复建议；尚未实现指定远端 Worker 调度 |
| 移动监控 | 手机页面状态/告警/启停与自动刷新；推送测试只发给本租户当前账号的启用设备 |
| 系统监控 | JVM、CPU、线程、连接池、队列、存储与趋势，从部署后积累采样 |
| 插件机制 | ServiceLoader 加载 FunctionExecutor/ShapeExecutor/FunctionExtension，META-INF/services 注册与重启；GET /crawler/plugins 查看 |
| 性能配置 | 有界任务/流程线程队列、域名限速、Druid 连接池、结果保存上限及增量进度推送；非全量流式落盘引擎 |
| CI 与部署 | Maven 测试、真实 MySQL、Compose 冷启/重建及 Docker 构建；默认回环绑定、数据库/附件双卷、健康检查、显式生产安全模式 |

## 节点手册

| 节点 | 用途 | 关键配置 |
| --- | --- | --- |
| 开始 | 固定流程入口 | 全局配置（线程、参数等） |
| 请求 | HTTP 请求抓取页面 | url、method、header、proxy、timeout、retry-count、retry-idempotent |
| JSON API | 调用接口并提取字段 | url、body、extract-path（JSONPath）、empty-policy、retry-idempotent |
| 容器级提取 | 按重复容器的相对 CSS 选择器提取字段，保留行序 | row-source / row-selector / row-fields / row-target / row-limit |
| 字段映射 | 重命名、缺失默认值与字段类型转换 | map-source / map-fields / map-target |
| 列表合并拆分 | 字面分隔、拼接或展开一层列表 | list-source / list-operation / list-delimiter / list-target |
| 延迟等待 | 可暂停、取消的固定等待 | delay-ms（0–60000 毫秒） |
| 条件判断 | 计算布尔条件并生成两路连线 | 条件表达式和目标变量 |
| 分页与遍历 | 生成页码列表和循环请求 | 起始页、结束页、步长 |
| 受限正则提取 | 提取文本捕获组 | 输入、模式、捕获组、目标变量 |
| 图片与附件下载 | 下载公开文件到受控目录 | 地址、类型、输出变量 |
| Excel 输出 | 将对象列表写入 XLSX 文件 | 输入列表、文件路径变量 |
| 消息通知 | 钉钉、企业微信、飞书和通用回调 | 通道、通知地址、消息正文 |
| 定义变量 | 表达式赋值/提取 | variable-name / variable-value |
| 数据清洗 | 集合清洗流水线 | transform-source / operations / target |
| 输出 | 页面查看结果 | output-name / output-value，可循环 |
| 执行 SQL | 结果落库 | 数据源 + SQL 模板 |
| 执行函数 | 任意表达式 | 函数表达式 |
| 子流程 | 调用其他流程 | 目标流程 |
| 文件导出 | 导出 CSV/JSON | export-source / format / path |
| Webhook | 回调通知 | webhook-url / method / body / headers |
| 浏览器渲染 | 正式运行抓取 JS 动态页或允许静态兜底 | render-url / render-driver / render-wait-selector / render-scroll-times |
| 增量去重 | 只放行新数据 | dedup-source / dedup-key-field / dedup-scope / dedup-strategy |
| AI 处理 | 文本分类/摘要/字段提取 | ai-mode（classify/summarize/extract）/ ai-source / ai-prompt / ai-categories / ai-fields / ai-target；无密钥时本地规则兜底 |


节点通用能力：请求/渲染节点可复用**登录态**会话并设置**限速/robots** 策略；含选择器的节点可在编辑器用**选择器测试**即时看匹配数；支持**单节点调试**；长流程开启 **checkpoint** 后失败可断点续跑；流程变量支持**参数化试跑**传参覆盖；输出节点结果可开启**数据出口 API** 供外部系统拉取。选择器长期有效性由**选择器健康检查**定时监控（见功能矩阵）。**AI 处理**节点做文本分类/摘要/字段提取，编辑器「AI 生成」可由自然语言生成整条流程；未配置大模型密钥时本地规则兜底，生成结果人工确认后再加载/保存。
遵循 [安全试跑](docs/safe-trial.md) 的副作用限制。写入型 HTTP 请求只有显式设置 `retry-idempotent=1`（已确认服务支持幂等）才可重试，调用方必须保证接收方幂等（如每次重试使用一致的 Idempotency-Key）。

清洗操作支持：`trim`、`upper`、`lower`、`distinct`、`filterNotBlank`、`filterNotNull`、`sort`、`sortDesc`、`reverse`、`limit:N`、`skip:N`，每行一个。

## 示例模板库

`docs/templates/` 下 18 个场景模板，包括图书目录、新闻列表、商品价格/库存、招聘、公告、招标、行情、API、内容变更、附件下载及登录态、分页、参数化试跑和数据出口。站内「示例模板」页（templates.html）一键导入为停用状态（API `GET /templates`、`POST /templates/import?file=`），也可继续在列表页导入流程文件。模板不附带第三方凭据，需填写有权访问的目标及参数，验证后再正式启用。模板说明见 [docs/templates/README.md](docs/templates/README.md)。初始化脚本另内置「爬取码云GVP」「抓取每日菜价」两个示例。

## 页面清单

| 页面 | 说明 |
| --- | --- |
| 仪表盘 | 统计卡片、近 7 天趋势、失败 TOP、最近执行、告警卡片 |
| 流程编辑器 | 拖拽编排，撤销/重做、复制粘贴、框选、Ctrl+D 复制节点；测试运行节点高亮、变量实时查看；「AI 生成」自然语言建流程，人工确认后加载画布 |
| AI 中心（ai.html） | 大模型配置与 AI 能力入口：生成流程、选择器修复建议、数据清洗建议、失败诊断（API /ai/*）；未配置密钥时本地规则兜底，结果建议人工确认 |
| 流程列表 | 分组、标签、置顶、批量移动、复制、JSON 导入导出、版本管理和启停调度 |
| 任务中心（tasks.html） | 查看等待队列与进度、暂停、恢复、取消、等待队列置顶；进度请求失败后保留状态并重试 |
| 调度日历（calendar.html） | 周计划、时区及总开关；每流程每天展示最多 6 个触发时间，独立冲突扫描最多 10 万次触发并显示最多 1000 组冲突，超限或配置无效时说明覆盖范围 |
| 数据中心（data-center.html） | 批次对比、字段查询、质量规则、Excel 导出、本地分析与清理预览 |
| 回收站（trash.html） | 恢复原编号和版本，恢复后保持停用 |
| 系统监控（monitor.html） | 管理员查看 JVM、数据库、队列与运行配置 |
| 函数库 | 内置函数按分组搜索，含说明与示例 |
| 告警中心（alerts.html） | 失败率阈值/连续失败规则配置、告警记录确认、Webhook 通知与冷却设置（API /alerts/*） |
| 选择器健康（selector-health.html） | 流程选择器概览、立即检查全部/单个、检查历史（匹配数/基线/状态筛选），异常告警到告警中心确认（API /selector-health/*） |
| 示例模板（templates.html） | 18 个示例流程卡片，一键导入为停用流程（API /templates、/templates/import） |
| 移动监控（mobile.html） | 状态/告警/启停，自动刷新，适配手机查看 |
| 运行记录（history.html） | 执行历史、节点与请求详情、试跑/正式状态、质量报告、批量续跑预检和逐条结果 |
| 数据源 / 用户管理 / 审计日志 | 数据源与结构管理；四角色、租户级授权及审计 |
| 登录态与限速（credentials.html） | 凭据、绑定及探活、过期提醒、域名限速、代理健康 |
| 流程市场 / 平台中心（market.html / platform.html） | 流程/插件条目、租户、费用估算、统一队列派发、推送、血缘与质量 |

### 日常使用与边界

完整操作与行为边界见 [工作台功能与验收指南](docs/workspace-roadmap.md)、[安全试跑](docs/safe-trial.md)、[选择器／凭据／限速](docs/batch2-selector-credential-rate.md)、[平台中心](docs/platform.md)。[验收证据索引](docs/acceptance-evidence.md) 为历史验收记录，当前 CI 验证见下方。

- 新建流程时可先打开图书目录模板，检查网址和表达式。全部工具中提供自动布局、选择器、分组折叠、协作草稿和执行轨迹回放。跨设备同步由用户主动触发。连通性预检最多对 5 个公开地址发送 HEAD；405/501 表示目标响应但不支持 HEAD，并未验证实际方法或登录凭据。
- 参数化试跑和画布测试统一安全模式，默认最多 10 行输出，参数化可设 1–10 行；目标 HTTP 请求独立限额 10 次（含重定向、重试等，robots.txt 预检另计）。仅允许 GET/HEAD、静态 HTTP、保守检查及只读 JDBC 连接的 SQL 查询、内置安全计算、本地 AI 规则；拒绝动态浏览器 JavaScript、非只读请求、文件/Excel/消息/附件操作及未验证插件。第三方站点 GET/HEAD 仍可能留下访问日志或因不规范实现产生外部变更。参数化成功试跑经质量验收、人为确认后转正；画布测试不创建可转正数据集。试跑不推进去重标记、checkpoint 或发送执行完成通知。
- 历史试跑由本租户管理员核查原批次成功、保存行数一致、无临时集冲突后经质量验收恢复正式可见性，不重新写入原始数据。敏感参数（Schema 可声明 sensitive）在历史与临时集脱敏，含敏感值的历史须重新输入参数；旧数据库原值不自动删除或重写。
- 手动、定时、参数、REST、续跑和平台派发共享准入限制。配置 `crawler.execution.max-concurrent`、`crawler.execution.task-queue-capacity` 和 `crawler.execution.task-timeout-ms`，默认值分别是 4、64 和 0（超时关闭）。等待任务恢复需要持久的 `GF_CREDENTIAL_KEY`。共用数据库的实例应共享密钥及 `crawler.execution.dedup-secret`（默认沿用 `crawler.export.sign-secret`）。跨实例仅恢复等待任务，已开始的中断任务不自动重放。Worker 登记/心跳不代表定向远端执行；平台派发实际调用统一队列、返回执行编号，不向登记 endpoint 下发任务；其配额检查为提交前估算，并非跨入口全局原子额度。切勿提交密钥。
- 全局调度由 `crawler.job.enable` 控制。可单独配置流程时区、工作日、节假日、额外日期和错过执行策略。告警中心支持自动指派、漏调度宽限、恢复说明和通知重试。
- 数据中心支持全批查询与对比、按字段和排序条件异步导出 CSV/JSON/JSONL/XLSX、定时归档、质量隔离、数值变化规则及本地分析。每个异步导出任务最多 25 万行或 32 MB 原始内容，单次归档最多 64 MB。归档会校验可读性，原数据只在人工预览确认后清理。正式保存默认上限 10000 行，可为流程调低，未保存部分不推进去重标记。
- 公开页面动态取样可配置 `crawler.render.preview-python` 为安装 Playwright 的 Python 可执行文件绝对路径，`crawler.render.preview-channel` 默认为 `chrome`。需可启动的本地浏览器和支持 WebSocket 路由的 Playwright。独立取样使用全新浏览器上下文，网络请求仅由后端转发同源 GET，不附带登录凭据，跨域资源或需登录的页面可能无法完整渲染。
- 存量部署先备份数据库，再允许应用在启动期建表及扩展 `sp_datasource.password` 长度。不要在已有库直接执行含 DROP TABLE 的初始化脚本。旧数据源、API Key、存量凭据初次升级归入 default 租户，迁移后请核对归属。无法证明租户归属的旧推送设备和血缘记录不自动放行；推送设备由所属账号重新登记。

## 插件扩展

通过 Java SPI（ServiceLoader）加载外部插件，无需改平台源码：实现 `FunctionExecutor` 新增表达式函数、实现 `FunctionExtension` 给变量加链式方法、实现 `ShapeExecutor` 新增流程节点，在插件 jar 的 `META-INF/services/` 注册后放入 classpath 重启即可，`GET /crawler/plugins` 查看加载结果（同名时 Spring bean 优先）。详细说明与示例代码见 [插件开发指南](docs/plugin-development.md)。市场安装返回条目内容及版本信息，插件本体仍须 SPI 注册后重启。安全试跑拒绝未验证扩展，但 Java 插件运行于应用进程，不是进程沙箱；不应安装不可信代码。

## 架构

```
浏览器（React 18 / Semi Design 工作台 + 原有完整功能兼容入口）
        │ 同源 HTTP / WebSocket
Nginx（独立前端静态部署、REST API 与 /ws 反向代理）
        │
Spring Boot 3.5（REST 控制器 · Session / 租户及权限 · 参数校验）
        │
统一执行队列 / 流程引擎（安全试跑 · 节点执行器 · 表达式引擎 · Quartz · 插件）
        │
MySQL 8（流程、凭据、版本、执行记录等） + artifacts 文件卷
```

前后端可独立构建、运行和部署。现有 Java 执行引擎及 REST API 保持兼容，原版编辑器和高级操作作为迁移阶段的功能兼容入口，避免因界面重构丢失能力。

## 技术栈

- Java 17 / Spring Boot 3.5 / Spring Data JPA / MySQL 8 / Quartz
- 前端：React 18 + TypeScript + Vite + Semi Design + Zustand + React Router + Axios
- 样式：Tailwind CSS + Less；流程画布保留 mxGraph 和现有 XML 编解码兼容性
- 生产部署：Nginx + Spring Boot + MySQL；浏览器只访问同源入口

## 项目结构

```
crawler-flow/
├── crawler-flow-frontend/      # React、TypeScript；独立构建及静态部署
│   ├── src/modules/            # 按业务域组织，逐模块迁移
│   ├── src/services/           # HTTP 请求等公共服务
│   ├── public/                 # 现有完整功能兼容页与静态资源
│   └── Dockerfile
├── crawler-flow-backend/
│   ├── crawler-flow-api/       # 公共模型、接口与插件 SPI
│   ├── crawler-flow-core/      # 流程引擎、业务逻辑、调度、持久化
│   ├── crawler-flow-server/    # Spring Boot REST、鉴权、WebSocket
│   ├── pom.xml
│   └── Dockerfile
├── db/                         # 数据库初始化
├── deploy/                     # Nginx 配置
├── docs/                       # 设计、功能、插件说明
├── docker-compose.yml
└── .github/workflows/          # 独立前后端构建及集成验证
```

Java 包名：`com.crawler.flow`。插件仍依赖 `crawler-flow-api`，不依赖 HTTP 服务模块。

## 快速开始

### 环境要求

- JDK 17
- Maven 3.x
- Node.js 22 LTS（前端开发 / 构建）及 npm
- MySQL 8.0+（驱动 mysql-connector-j 8.4.0）

### 1. 初始化数据库

以下命令仅用于新库，存量库应先备份并按版本迁移。

```bash
mysql -u root -p -e "CREATE DATABASE crawlerflow DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
mysql -u root -p crawlerflow < db/crawlerflow.sql
```

### 2. 配置环境变量

数据库连接通过环境变量注入，不写死在配置文件里：

| 环境变量 | 说明 | 默认值 |
| --- | --- | --- |
| `DB_URL` | JDBC 连接串 | `jdbc:mysql://localhost:3306/crawlerflow?...` |
| `DB_USERNAME` | 数据库用户名 | `root` |
| `DB_PASSWORD` | 数据库密码 | 空 |

### 3. 构建与运行

分两个终端启动：

```bash
# 后端
mvn -f crawler-flow-backend/pom.xml clean package
java -jar crawler-flow-backend/crawler-flow-server/target/crawler-flow-server.jar
```

```bash
# 前端
cd crawler-flow-frontend
npm ci
npm run dev
```

独立开发时访问 http://localhost:5173 ，Vite 默认将已有接口及 WebSocket 代理到 http://127.0.0.1:8088；也可设置 `CRAWLER_API_TARGET` 指向其他授权测试后端。后端 JAR 不再包含前端页面。生产使用下方 Compose 启动同源入口。初始本地演示账号见「账号与权限」；生产必须配置独立密码、密钥和 HTTPS。

## Docker 部署

无需本地安装 JDK / Maven / Node.js / MySQL，一条命令启动 Nginx 前端 + Spring Boot 后端 + MySQL 8：

```bash
docker compose up -d --build
```

启动后访问 http://localhost:8088 。首次启动时 MySQL 会自动执行 `db/crawlerflow.sql`
初始化表结构与示例流程（「爬取码云GVP」「抓取每日菜价」），数据保存在 Docker
数据卷 `crawler-flow-mysql-data` 中，重启不丢失。应用附件、Excel 等 `/app/artifacts` 目录的数据写入 `crawler-flow-app-artifacts` 卷。

常用操作：

```bash
docker compose ps            # 查看状态（含健康检查）
docker compose logs -f frontend app # 查看前后端日志
docker compose down          # 停止（保留数据卷）
docker compose down -v       # 停止并删除数据卷，下次启动会重新初始化
```

可通过同目录 `.env` 文件或环境变量覆盖配置：

| 变量 | 说明 | 默认值 |
| --- | --- | --- |
| `DB_PASSWORD` | MySQL root 密码（应用与数据库共用） | `crawlerflow` |
| `DB_USERNAME` | 应用连接数据库的用户名 | `root` |
| `APP_PORT` | 前端同源入口映射到宿主机的端口 | `8088` |
| `GF_PUBLIC_SCHEME` | 外部入口协议；可信 HTTPS 终止代理下设置 https | `http` |
| `APP_BIND_HOST` | 应用绑定到宿主机的地址 | `127.0.0.1` |
| `MYSQL_PORT` | MySQL 仅映射到宿主机回环地址的端口 | `3306` |
| `GF_PRODUCTION` | 启用生产安全配置校验 | `false`（仅本地演示） |
| `GF_ADMIN_PASSWORD` | 首次启动管理员密码 | `admin123`（生产禁止） |
| `GF_EXPORT_SECRET` | 导出链接签名密钥 | 演示值（生产禁止） |
| `GF_CREDENTIAL_KEY` | 凭据加密密钥 | 空（生产必须显式配置） |
| `JAVA_OPTS` | JVM 参数 | `-Xms256m -Xmx512m` |

生产环境请先完成以下准备，再启动服务（后端容器只使用内部网络，不对外单独映射端口）：

1. 将 `GF_PRODUCTION=true` 与 `GF_PUBLIC_SCHEME=https` 写入私有环境配置，启用 HTTPS（例如通过宿主机可信反向代理，保留真实外部 Host）。生产模式默认设置 Secure 会话 Cookie；如果通过反向代理提供 HTTPS，请由可信代理覆盖转发头并配置 Spring Boot 信任对应代理，确保应用计算的请求源与外部地址一致。
2. 设置独立的高强度 `DB_PASSWORD`（至少 12 字符）和首次安装时的 `GF_ADMIN_PASSWORD`（至少 12 字符），以及独立随机的 `GF_EXPORT_SECRET`、`GF_CREDENTIAL_KEY`（均至少 32 字符）。密钥可用 `openssl rand -base64 32` 独立生成两次，不要提交到 Git；保存旧密钥以便迁移既有加密数据。生产模式发现默认管理员密码、鉴权关闭或缺少必要配置会停止启动。
3. 本地演示默认只允许本机访问映射端口。生产请勿将演示模式暴露到公网；MySQL 仍仅绑定回环地址，应用默认也只绑定回环地址。

注意：

- 若已有容器但尚无附件数据卷，先备份其 `/app/artifacts` 及其他自定义输出目录，再重建容器；恢复文件到新卷。自定义任意导出路径不在此卷内的，需改为持久化目录（容器内推荐 `/app/artifacts/exports`），或单独配置卷。数据库和附件卷都应独立备份；`docker compose down -v` 将删除两者。
- 生产环境请务必修改 `DB_PASSWORD`，且修改后已有数据卷中的 root 密码不会随之
  变更，存量环境需同步在 MySQL 改密并更新应用；不要为改密删除数据卷。
- `DB_USERNAME` 默认使用 root；如改用其他账号，需先在 MySQL 中创建该账号并授权
  `crawlerflow` 库。
- 初始化脚本只在数据卷为空时执行一次；不要将包含初始建表和种子数据的
  `db/crawlerflow.sql` 直接导入已有数据库。存量更新前备份并按版本迁移，不能通过删除数据卷代替迁移。
- 构建独立服务镜像：`docker build -t crawler-flow-server ./crawler-flow-backend`；前端镜像：`docker build -t crawler-flow-frontend -f crawler-flow-frontend/Dockerfile .`。后端运行时通过
  `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` 环境变量指向已有 MySQL。

## 配置说明

主要配置位于 `crawler-flow-backend/crawler-flow-server/src/main/resources/application.properties`：

| 配置项 | 说明 | 默认值 |
| --- | --- | --- |
| `server.port` | 服务端口 | `8088` |
| `crawler.job.enable` | 是否启用定时调度 | `false` |
| `spring.datasource.*` | 数据源配置，支持环境变量覆盖（见上表） | — |
| `crawler.selector-health.enabled` | 选择器健康定时检查开关（手动检查不受影响） | `true` |
| `crawler.selector-health.interval-minutes` | 定时检查间隔（分钟） | `360` |
| `crawler.selector-health.drop-ratio` | 骤降判定跌幅阈值（0~1，基线>=5 时生效） | `0.5` |
| `crawler.selector-health.cooldown-minutes` | 同流程同选择器告警冷却（分钟），期内复用未确认告警 | `360` |
| `crawler.business.timezone` | 运行记录日期过滤时区（独立运行可用 GF_BUSINESS_TIMEZONE 设置，显示时区需保持一致） | `Asia/Shanghai` |
| `crawler.job.timezone` | 默认调度时区；单流程可覆盖 | 空（系统时区） |
| `crawler.execution.max-concurrent` | 统一任务准入同时运行上限 | `4` |
| `crawler.execution.task-queue-capacity` | 等待任务容量 | `64` |
| `crawler.execution.task-timeout-ms` | 任务超时毫秒；0 不启用 | `0` |
| `crawler.execution.max-threads` | 单流程线程池上限 | `32` |
| `crawler.execution.queue-capacity` | 流程内有界任务队列；0 为自动设置 | `0` |
| `crawler.output.persist-max-rows` | 每次正式输出保存上限 | `10000` |
| `crawler.render.driver` | 正式渲染方式 auto / playwright / http | `auto` |
| `crawler.debug.max-concurrent` / `crawler.debug.timeout-ms` | 单节点调试并发/超时 | `4` / `120000` |
| `crawler.export.link-expire-minutes` | 签名导出链接有效期（分钟） | `60` |
| `spring.datasource.druid.initial-size` | Druid 连接池初始连接数 | 见配置文件 |
| `spring.datasource.druid.min-idle` | Druid 连接池最小空闲连接数 | 见配置文件 |
| `spring.datasource.druid.max-active` | Druid 连接池最大活跃连接数，应与执行线程数、MySQL `max_connections` 匹配 | 见配置文件 |
| `spring.datasource.druid.max-wait` | 获取连接最长等待时间（毫秒），超时抛异常 | 见配置文件 |

进度支持 WebSocket 增量推送，但当前仍在内存中汇总结果用于执行历史与质量计算。`crawler.output.streaming` 为预留开关（默认 false），不代表已实现全量流式落盘。单次数据量很大时请配合分页、增量去重、保存上限及导出容量限制，并监控 JVM、线程和连接池压力。

## License

MIT License

## 账号与权限

鉴权默认开启。本地演示首次启动自动创建管理员：默认 `admin / admin123`，可用环境变量 `GF_ADMIN_USERNAME` / `GF_ADMIN_PASSWORD` 预置，登录后请尽快在「用户管理」改密。生产模式拒绝默认密码。登录时轮换会话 ID；密码重置与用户禁用会撤销现有会话。登录每来源 IP 与账号有试错次数限制（当前为每实例每分钟账号/IP 5 次、IP 共 30 次；集群部署建议在可信反向代理处追加统一限流）。使用 Session 的非浏览器客户端在登录或改变状态的请求中需附加 `X-Crawler-CSRF: 1`，浏览器依靠同源请求检查，不允许跨源请求。只读 API Key 接口不受此要求影响。默认租户的 admin 具有系统管理权限；其他租户 admin 只管理本租户用户。未按租户分隔的旧版审计总表仅向系统管理员开放。角色：`admin` 本租户管理员、`editor` 可编辑运行、`operator` 可运行与启停、`viewer` 只读。仅隔离本地演示可关闭鉴权（独立运行 `GF_AUTH_ENABLED=false`），生产模式禁止关闭。对受支持的写操作记录审计日志。

流程版本：每次保存自动留版，列表页「版本」可看历史、与当前对比、一键回滚（回滚记为新版本）。

## 迁移与命名说明

本项目从原仓库最新已验证版本完整迁移，保留原有功能与测试。Maven 模块统一为 `crawler-flow-api/core/server`，Java 包为 `com.crawler.flow`，REST 入口为 `/crawler/…`，应用配置前缀为 `crawler.*`，默认数据库为 `crawlerflow`。既有 `GF_*` 环境变量名保持兼容。

如已有部署，请先备份数据库和附件目录，再另行规划数据迁移、连接串及 API 调用方切换；新项目默认使用独立容器和数据卷，不会自动迁移或删除原部署数据。外部 SPI 插件需使用新的 API 坐标、包名和服务注册文件重新编译。历史验证记录仅用于说明基线，不能替代当前提交验收。

已部署早期命名版本时，请在改名前停止原容器并备份数据库与附件。若继续使用原数据卷，可通过 `MYSQL_VOLUME_NAME`、`ARTIFACT_VOLUME_NAME` 指定现有卷名（先用 `docker volume ls` 确认），并保留原有数据库连接、密码和加密密钥；不要删除原卷。新部署默认使用新名称的数据卷。

## CI 与验收

`.github/workflows/ci.yml` 在 push/PR 到 main 时自动运行 Maven 构建、单元测试、真实 MySQL 验证、Compose 冷启动与容器重建、前端 npm ci / TypeScript / Vite 构建及功能回归测试、双镜像构建和产物上传。Docker 镜像默认只构建，仓库变量 `GF_PUSH_IMAGE=true` 且 push 到 main 时才推送 GHCR。

迁移前原项目的生产可靠性修复版本（源仓库提交 `a97841b`，[原 CI #37](https://github.com/ClarGrain/gitlee-flow/actions/runs/52689605724)；以下为迁移前基线，新仓库 CI 请查看 [Actions](https://github.com/ClarGrain/crawler-flow/actions)）：

- Java 单元测试 321 项通过；
- 真实 MySQL 102 项断言、8 项环境检查通过；
- Docker Compose 18 项断言通过，包括新卷冷启动、登录、重启、容器重建及附件持久化；
- Maven、真实 MySQL、Docker 镜像构建三项作业成功。

迁移后的首次 CI（[CI #1](https://github.com/ClarGrain/crawler-flow/actions/runs/52695153058)）也已通过 Maven 构建与测试、真实 MySQL 验证、Docker 镜像构建。以上为对应提交的验收记录，不代表对未验证生产场景或后续代码的保证。浏览器端测试与大规模负载仍需按实际环境验证。

## FAQ

**JS 动态页面抓不到数据？** 正式运行使用浏览器渲染节点。Java Playwright 真渲染需额外提供 `com.microsoft.playwright:playwright` 和已安装可启动的浏览器（如 Chromium）；默认 Docker 镜像没有打包真实浏览器。节点 render-driver 选 playwright（或全局 `crawler.render.driver=playwright`）；如果配置允许静态兜底，无可用动态驱动时退回 HTTP。要求动态 JS 的节点会明确失败。安全试跑不执行浏览器 JavaScript。

**重复采集怎么避免？** 提取后接增量去重节点（skip 只放行新数据），落库用执行 SQL 的 upsert 类型并填主键列，冲突自动更新。

**抓取失败怎么办？** 查看运行记录的失败分类、请求状态、节点详情和告警：检查凭据有效性、选择器及目标授权，按目标要求降低请求频率。需要动态渲染时确认已安装真实浏览器。

**流程怎么备份/迁移？** 列表页「导出」得到脱敏 JSON，另一实例「导入流程」可还原定义；凭据及数据源引用仍需按新环境配置，执行历史和数据库记录应另行备份。

**定时任务没跑？** 确认流程已启用且 `crawler.job.enable=true`，Cron 表达式保存时会校验合法性。

**数据能导出吗？** 正式运行可用文件导出节点 CSV/JSON、Excel 节点或 SQL 落库；数据中心可按字段/排序异步导出 CSV/JSON/JSONL/XLSX，并通过签名链接下载。

**表达式怎么写？** 打开站内「函数库」页搜索，可按函数分组查看说明与示例。

**流程老失败怎么第一时间知道？** 在告警中心配置规则与负责人，条件满足时生成告警记录；配置 Webhook 后可通知并按策略重试，冷却期内复用未确认告警。仪表盘也有告警卡片。

**采回来的数据质量怎么样？** 每次执行后自动生成数据质量报告（行数/字段数/重复率/空值率/字段分布 top 值），在运行记录详情里看。

**手机上能盯流程吗？** 打开 mobile.html 移动监控页，可看状态与告警、启停流程，页面自动刷新。

**能自己加函数或节点吗？** 可以，走插件机制：实现对应接口、META-INF/services 注册、jar 放 classpath 重启，详见 [docs/plugin-development.md](docs/plugin-development.md)。

**改了一个选择器，怎么快速验证？** 用编辑器「选择器测试」对目标页即时看匹配数与命中预览；或选中提取节点「单节点调试」只跑该节点看输出变量，不必整流程重跑。

**长流程跑到一半失败，要从头再来吗？** 开启 checkpoint 后执行中保存检查点，失败/中断可从检查点续跑，失败点/失败队列续跑会跳过已有完成记录的节点；显式完整重跑会重新执行。外部系统写入无法自动回滚，须自行保证幂等。

**采集结果怎么给外部系统用？** 通过 `X-API-Key` 调用本租户只读数据出口 API 获取正式结构化结果，不包含未转正试跑数据；也可使用导出任务或 SQL 落库。

**需要登录才能看的页面怎么采？** 在登录态管理保存/刷新会话，请求/渲染节点复用；模板「07-登录态采集」可一键导入改 Cookie。登录态失效时选择器健康检查会出现 0 匹配告警。

**同一流程换关键词/页码怎么试？** 用参数化安全试跑覆盖默认值，不改流程定义；临时集最多 10 行，质量验收后人工转正。不能在试跑中验证外部写入或实际浏览器 JS；详见 [试跑边界](docs/safe-trial.md)。

**抓取速度超过目标限制怎么办？** 先检查访问授权与 robots.txt，设置域名限速（请求间隔/并发），按照 429/Retry-After 降速或停止访问。

**页面改版导致选择器失效，怎么第一时间知道？** 选择器健康检查（selector-health.html）定时统计各流程选择器匹配数，0 匹配或较历史基线骤降（默认跌幅>=50%）生成告警进告警中心，人工确认后到编辑器修复——健康检查不会自动改流程。URL 含参数的流程会记为跳过，请用参数化试跑/选择器测试人工验证；渲染节点按静态 HTML 检查，JS 渲染后才出现的元素请结合选择器测试判断。


**有流程/插件市场、多租户、分布式节点吗？** 有流程/插件条目市场、租户、Worker 登记/心跳、用量估算/配额、推送设备、血缘与质量评分。平台派发实际受理到统一执行队列，返回运行编号；支持共享 MySQL 和稳定密钥条件下的等待任务恢复，但未实现指定远端 Worker 或向登记 endpoint 发送任务。详见 [平台中心](docs/platform.md)。

**节假日没数据会误报失败吗？** JSON API 节点可设空结果策略 `empty-policy=skip/warn`（无数据合法/告警继续），种子菜价流程已默认 skip。
