# 迁移前历史验收记录（名称与示例路径已更新）

本文件保存原项目的历史验收证据，非本仓库新 CI 执行结果。

# 12 项优化验收证据索引

CI 的 build job 执行 `mvn -B clean package`，Surefire 默认包含 `**/*Test.java`，
下列 JUnit 测试均在 CI 实际执行（不是本地通过代替）。

| 项 | 证据（测试类 / 方法） | 性质与边界 |
|---|---|---|
| emptyPolicy 回归 | `JsonApiExecutorTest`（10 方法，参数化展开）：skip/warn/ignore 别名容忍空正文/空根/空提取并置 `emptyResult`+`EMPTY_RESULT`；fail/非法值抛错；`fail-on-empty` 未开行为不变。`FailOnEmptyClassificationTest`：200 空响应 OTHER/parse 不可重试、502 可重试 | 节假日示例流程设 warn；水位不推进由 `ExecutionOutputWatermarkTest` + 失败路径无输出行保证 |
| 多租户越权 | `PlatformServiceTest#marketPublishRedactsSecretsAndTenantGuardsPrivateItems`、`#workerTenantIsolationFourGroups`：private 市场条目跨租户列表不可见/安装/删除被拒（按不存在处理），public 可安装不可跨租户删除；Worker 同名不同租户独立、列表/心跳/派发只限本租户。租户只从 session 取，注册接口不接受前端 `tenantId` 定归属 | 流程侧另有 `CrawlerFlowService.assertTenant` 校验保存/删除/启停/运行/复制/导出 |
| SSRF | `UrlGuardTest` 38 用例 + `GuardedHttpTest` 3 用例（逐跳/剥头/转 GET，CI 实跑）：全部 HTTP 出站面初始+重定向逐跳校验，清单见下「SSRF 出站面」 | DNS rebinding TOCTOU 边界见下 |
| 分布式四组 | `PlatformServiceTest#workerRegisterHeartbeatDispatchAndOffline` + `#workerTenantIsolationFourGroups`：①注册（同租户同名复用、跨租户独立）②心跳（>90s OFFLINE、跨租户心跳被拒）③派发（在线负载最低、本租户内选点、记 DISPATCH 血缘）④离线（全离线/未知租户返回 null 不借用他租户节点） | 当前为选点+血缘+用量记账，节点远程执行走 endpoint 约定；租约/fencing 复用断点续爬已验证机制 |
| 市场脱敏 | `marketPublishRedactsSecretsAndTenantGuardsPrivateItems`：发布时 content/name/description/tags 中 password/apiKey/token/secret/Cookie/Authorization/URL userinfo/敏感 query 值替换为 `***`，`credentialRef` 引用保留可安装后绑定本租户凭据 | 脱敏在落库前执行，列表与安装返回均无明文 |
| 质量评分性质 | `PlatformServiceTest#qualityScoreFromRecordAndPureLogic`、`#qualityScoreIsSuggestionOnlyAndLineageSampleChain`：评分返回 `repairMode=suggestion-only`、`autoRepairApplied=false`、`requiresHumanConfirmation=true` | **只给修复建议，不自动改流程/选择器**，人工确认后才处置 |
| 血缘样本 | `#qualityScoreIsSuggestionOnlyAndLineageSampleChain`：同 execution 串联 START→NODE→OUTPUT，列表与 CSV 导出含三类事件；`#lineageAndAuditCsvEscapeFormulaInjection`：CSV 公式注入转义 | 派发自动记 DISPATCH；执行链路可写 sp_lineage_event |
| 样式规范 | [design-system.md](design-system.md)：令牌以 `static/css/modern.css` 的 `--gf-*` 变量为唯一来源 | 新页面复用 gf-page/gf-card/gf-stat 等骨架类 |
| 插件市场确认 | 市场 `type=plugin` 与 flow 同表同接口；种子含 `seed-plugin-dedup`、`seed-plugin-webhook`；`tenantSeedAndMarketFlow` 断言 plugin 列表=2。插件本体走 ServiceLoader SPI（plugin-development.md），市场负责分发/版本/下载量 | 市场条目是分发元数据+说明 content，不在服务端执行插件代码 |


## 验收映射表（逐条对应）

### emptyPolicy 三条回归

| # | 验收条 | 对应测试（CI Surefire 实跑） | 合并覆盖说明 |
|---|---|---|---|
| 1 | 默认/未开启行为不变：`fail-on-empty` 未开时空 list 正常返回、不置标记；缺失/非法 `empty-policy` 按 fail 抛错 | `JsonApiExecutorTest#allowsEmptyListsByDefaultAndKeepsValidRows`、`#failPolicyAndFailOnEmptyOffKeepOriginalBehavior`、`#processBodyFailAndOffKeepOriginalBehavior`、`#emptyPolicyNormalization`（null/空→fail、ignore→skip 别名） | HTTP 版与无 HTTP `processBody` 版合并覆盖同一语义，非两条独立验收 |
| 2 | warn/skip 容忍空结果：空正文/空根/空提取不判失败，rows 置空并置 `emptyResult`+`EMPTY_RESULT`；warn 另记 error 级告警日志；非空不置标记。种子菜价流程首查当天 `empty-policy=warn`，当天无数据时查近七日最近发布日；回退查询无数据时明确失败 | `#skipPolicyToleratesEmptyAndMarksEmptyResult`（6 参数）、`#warnPolicyToleratesEmptyLikeSkip`、`#processBodySkipToleratesEmpty`（5 参数×skip/warn）、`#skipPolicyKeepsNonEmptyRowsAndDoesNotMark` | skip 与 warn 共用容忍路径，仅日志级别不同，合并为一条；连续为空阈值未实现，不在此条内 |
| 3 | fail 仍失败且不推进水位：fail/缺失策略空响应抛「为空」；200 空分类 OTHER/parse 不可重试、5xx 可重试；失败路径无输出行、增量水位只在末页推进 | `#rejectsEmptyResponseOrMissingRows`（7 参数）、`#keepsHttpErrorWhenGatewayReturnsNoBody`、`FailOnEmptyClassificationTest#empty200IsParseAndNotRetryable`/`#empty5xxStillRetryableByStatus`、`ExecutionOutputWatermarkTest`（null/0/-1 从头、中间页不推进） | 水位由既有水位测试+失败无输出行合并保证，无单独 fail→水位端到端用例；节点重试封顶退避为通用重试机制，未做 empty 专属重试 |

### SSRF 出站面（全量清单）

护栏逻辑由 `UrlGuardTest` 统一覆盖（38 用例：私网/回环/链路本地/云元数据/数字编码 IP/localhost/.local/.internal/坏 scheme；公网放行；DNS 失败拦截；allow-private 开关）；逐跳跟随由 `GuardedHttpTest` 覆盖（3 用例：跨主机剥 Authorization/Cookie、303 POST 转 GET、重定向到云元数据逐跳拦截；本地沙箱拦截 Java TCP 时 assume 跳过，CI 实跑）。

| 面 | 调用点 | 初始校验 | 重定向逐跳 |
|---|---|---|---|
| 请求节点 | `RequestExecutor` → `HttpRequest` | ✅ 节点+传输层双校验 | ✅ HttpRequest 手动跟随逐跳 |
| JSON API 节点 | `JsonApiExecutor` → `HttpRequest` | ✅ 同上 | ✅ 同上 |
| Webhook 节点 | `WebhookExecutor` → `GuardedHttp` | ✅ | ✅ 手动跟随逐跳，跨主机剥敏感头 |
| 渲染节点（http 驱动） | `RenderExecutor`/`HttpRenderDriver` → `HttpRequest` | ✅ | ✅ 同 HttpRequest |
| 渲染节点（Playwright） | `PlaywrightRenderDriver.installSsrfRouteGuard` | ✅ RenderExecutor | ✅ route 拦截每请求（含子资源）逐个校验，私网 abort，注册失败 fail-closed |
| 移动推送 | `PlatformService.pushDispatch` | ✅ | 不跟随（Redirect.NEVER 默认），3xx 记失败 |
| 告警 Webhook | `AlertService.notifyWebhook` → `GuardedHttp` | ✅ | ✅ 逐跳 |
| 事件 Webhook | `WebhookEventService` → `GuardedHttp` | ✅ | ✅ 逐跳，跨主机剥签名头 |
| 选择器测试 | `SelectorTestService` → `GuardedHttp` | ✅ | ✅ 逐跳 |
| 选择器健康检查 | `SelectorHealthService.fetch` → `GuardedHttp` | ✅ | ✅ 逐跳，跨主机剥登录态头 |
| 登录态探活 | `CredentialService.probe` → `GuardedHttp` | ✅ | ✅ 逐跳，跨主机剥凭据头 |
| robots 抓取 | `RobotsService` → `GuardedHttp` | ✅ | ✅ 逐跳 |
| AI 自定义 base_url | `LlmClient.chat` 发送前 `UrlGuard.assertPublicUrl(endpoint)` | ✅ | 不跟随（NEVER），防 302 跳内网与 Authorization 外泄；私网 LLM（Ollama 等）需 `GF_SSRF_ALLOW_PRIVATE=true` |

有意不接（管理员配置的内网目标，接了会误杀正常部署，权限面靠登录+角色控制）：数据源 JDBC 连接（`DataSourceController`，目标即用户配置的数据库）、代理池健康 TCP 探测（`ProxyHealthService`，目标即配置的代理本身）。

边界（如实标注）：DNS rebinding TOCTOU 仍在（校验解析与连接解析两次，彻底防御需连接层钉 IP）；Playwright route 拦截未经真浏览器联调（无 playwright 依赖环境，代码 fail-closed）；`GF_SSRF_ALLOW_PRIVATE=true` 打开后全部面放行私网，仅限内网部署。

### PlatformServiceTest 11 方法逐名对应 11 面

| 方法 | 对应面 |
|---|---|
| `tenantSeedAndMarketFlow` | 租户创建/校验 + 市场种子幂等（3 flow+2 plugin）、发布/安装下载量/删除 |
| `workerRegisterHeartbeatDispatchAndOffline` | 分布式：注册复用、心跳、最低负载派发+DISPATCH 血缘、>90s 离线全离线返回 null |
| `pushRegisterListAndDispatchFailureDoesNotThrow` | 推送设备注册复用/按用户列表、发送失败不抛错记 error |
| `lineageAndAuditCsvEscapeFormulaInjection` | 血缘/审计 CSV 导出与公式注入转义、按用户过滤 |
| `qualityScoreFromRecordAndPureLogic` | 质量评分计算（好 98/A、坏 0/E、无报告 90）与分类建议 |
| `usageRecordingCostEstimateAndQuota` | 租户用量累计、费用估算、月配额超限判断、派发记账 |
| `dingtalkSignedUrlDeterministicAndOfficialAlgorithm` | 钉钉加签算法与官方公式复算一致 |
| `pushDingtalkSecretNotEchoedAndDispatchSignedAndCounted` | 钉钉 secret 不回显、实际请求带 timestamp/sign、成功记 push_count（沙箱连不上时网络段 assume 跳过，CI 实跑） |
| `marketPublishRedactsSecretsAndTenantGuardsPrivateItems` | 市场发布脱敏 + private 跨租户不可见/不可装/不可删、public 可装不可跨删 |
| `workerTenantIsolationFourGroups` | Worker 租户隔离四组：注册独立、列表/心跳、派发只限本租户、未知租户无节点 |
| `qualityScoreIsSuggestionOnlyAndLineageSampleChain` | 质量评分 suggestion-only 不自动修复 + 血缘 START→NODE→OUTPUT 样本链导出 |

合并覆盖：质量面由 2 方法分工（计算+性质）、血缘面由 3 方法分工（CSV 转义/派发血缘/样本链）、推送面由 3 方法分工（注册/签名算法/下发记账）、租户面由 3 方法分工（创建/市场守卫/Worker 隔离）；11 方法不等于 11 个互不重叠功能面。

### 插件沙箱 / 权限 / 签名现状

- 沙箱：**无**。SPI 插件 jar 放 classpath、重启后由 `PluginLoader`（ServiceLoader）同 JVM 加载，与平台同进程同权限，可访问文件/网络/环境变量；仅有 Spring bean 优先防覆盖同 prefix/shape/type、加载失败只告警。
- 权限：无插件级权限声明/授权模型；谁能放 jar 谁就能装插件（部署者权限）。市场侧只有租户可见性（private/public）与跨租户删除守卫；`GET /crawler/plugins` 只列已注册 prefix/shape。
- 签名：**无**签名校验/来源审核/版本兼容强制检查。市场条目是分发元数据+说明 content，安装只增下载量并返回 content，不下载、不加载、不执行插件代码；真插件仍需部署者手动放 jar 重启。对外开放第三方插件前需补签名+沙箱+权限三件。

### 样式截图与规范

- 规范：[design-system.md](design-system.md)（`--gf-*` 令牌唯一来源、gf-page/gf-card/gf-stat 骨架、焦点可见、reduced-motion、≤860px 响应式）。
- 截图（v9，美化后）：`~/workspace/your_files/crawler-flow-screenshots/v9/` 下 dashboard.png / market.png / platform.png / templates.png；仓库内 `docs/images/` 为 dashboard/editor/functions/list + preview.gif。截图时静态服务器接口 404 空状态属预期，版式/令牌以截图为准、数据以 CI 为准。

### 外网验证站点 / 频率 / robots

- 站点：`CiExternalVerifyMain` 两项——GET https://example.com（200 且含 Example Domain）；POST http://www.xinfadi.com.cn/getPriceData.html（种子流程同参数、近 7 天、limit=5，验 JSON list 结构，节假日 0 行也过）。CI 实跑结果 example 200、新发地 200 listRows=5。
- 频率：仅 CI build job 每次推送各 1 次请求（UA `CrawlerFlow-CI-Verify`），无定时高频抓取；失败只发 ::warning:: 不红 CI。
- robots：外网验证本身未查 robots.txt（如实标注）；平台内 robots 为提示不拦截——`RobotsService`（UA 分组/最长匹配/Crawl-delay/缓存 10 分钟，`GET /crawler/robots/check`）+ 节点 `robots-check=1` 请求前日志提示，`Batch2Test` 覆盖 evaluate 逻辑。种子菜价流程频率由其 cron 决定，部署者应按目标站 robots/限速配置域名限速。

### Compose 14 项含全新卷与重启确认

`CiComposeVerifyMain`（CI 实跑 passed=14 failed=0）逐项：1 定位 compose 文件；2 全新卷冷启动（先 down -v + 删同名容器/卷 `crawler-flow-mysql-data` 后 `up -d --build`）；3 登录页 200；4 首页未登录 302/200；5 流程列表未登录 401/200；6 表数≥15（初始化脚本自动导入）；7 种子流程 sp_flow≥1；8 app health=healthy；9 冷启动登录 admin+示例流程「抓取每日菜价」可见；10 app 容器 restart；11 重启后登录页 200；12 重启后表数≥15；13 重启后种子流程≥1；14 重启后登录+示例流程可见（数据不丢）。确认含全新数据卷与重启不丢两项。

### 菜价发布日期回退回归

`PriceSeedGraphTest` 从初始化脚本读取真实菜价流程图，在受控 JSON 样本中验证：当天有数据不执行回退；当天无数据则按最近七日查询最新发布日并对该实际日期提取结果；仍无报价或网络错误不伪造数据。此测试不访问外部网站。实际本机演示曾验证 2026-12-31 当天 0 条、2026-12-30 发布的 134 条真实报价均可入库。后续运行应以届时实际源站数据为准。
