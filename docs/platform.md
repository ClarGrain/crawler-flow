# 平台中心（市场 / 租户 / 用量 / 节点 / 推送 / 血缘 / 质量）

入口：侧栏「流程市场」「平台中心」。接口前缀 `/platform`，viewer 只读、editor/admin 可写，写操作记审计。

## 流程市场与插件市场
- `GET /platform/market?type=flow|plugin&keyword=` 列表搜索；首次启动种子 3 个流程模板 + 2 个插件条目。
- `POST /platform/market` 发布（name/description/version/tags/content/visibility）；`POST /platform/market/{id}/install` 安装（返回 content，下载量 +1）；`DELETE /platform/market/{id}` 删除。
- 插件本体仍走 ServiceLoader SPI（见 plugin-development.md），市场负责分发与版本信息，不在服务端执行插件代码。发布时 content/name/description/tags 自动脱敏（password/apiKey/token/Cookie/Authorization/URL 凭据值替换为 ***，credentialRef 引用保留）；private 条目仅本租户可见/安装，删除仅限所属租户。

## 多租户
- `sp_tenant` 租户表，默认租户 `default`；用户（sp_user.tenant_id）、流程（sp_flow.tenant_id）、市场条目、Worker 节点均带租户。
- 对外标准：流程列表按租户过滤，保存/删除/启停/运行/复制/导出均校验租户归属，越权直接拒绝；登录后 session 携带租户，`/auth/me` 返回 tenantId；管理员建用户可指定租户。`GET /platform/tenants` 普通账号和其他租户管理员只查看本租户；只有 default 租户的 admin（系统管理员）可查看全部租户、新建租户、设置各租户配额及导出全局审计。

## 费用 / 用量与配额
- `sp_tenant_usage(tenant_id,month,executions,ai_calls,push_count,worker_dispatches)` 按租户按月计数，`(tenant_id,month)` 唯一；`recordUsage(tenant,field)` 白名单字段 upsert 当月计数。
- `GET /platform/usage?month=yyyy-MM`（缺省当月）按当前租户返回用量（系统管理员可查询全部租户）与 `estimatedCostCny` 估算费用（元）：执行×0.01 + AI 调用×0.05 + 推送×0.001，Worker 派发已含在执行里不另计。
- 配额：`sp_tenant.monthly_quota_cny`（元，0=不限），`POST /platform/tenants/quota {code,monthlyQuotaCny}` 设置；`quotaCheck(tenant)` 当月估算费用超配额返回 false（等于不算超，租户不存在/未设配额视为不限）。
- 自动记账：统一执行队列新受理成功（非复用）按执行归属租户记 `worker_dispatches`+`executions`；推送每成功一条按设备租户记 `push_count`。平台中心「费用 / 用量」区块可查月度表格并设置配额。

## 分布式执行节点
- Worker 注册 `POST /platform/workers/register {name,endpoint,capabilities}`，心跳 `POST /platform/workers/{id}/heartbeat {loadPct}`（>90s 无心跳标 OFFLINE）。
- `POST /platform/workers/dispatch {flowId}` 实际调用统一执行队列（需要平台与运行权限、按本租户检查流程与现有月度估算配额），返回 executionId、state、reused 和 durableWaiting，可在任务中心或运行记录查看进度与结果。新受理后才以执行编号记录 DISPATCH 血缘与用量；复用、拒绝、非法流程不重复计费。节点登记没有可信执行进程绑定，故目前不支持指定 Worker/endpoint，不向注册地址发送任务。统一队列由本实例受理，启用持久凭据密钥且各实例共享数据库及密钥时才具有跨实例恢复能力；运行节点最终归属不作承诺。该入口配额为提交前的估算检查，不是跨入口全局原子额度。

## 移动端推送告警
- `POST /platform/push/devices {platform,endpoint,secret?}` 注册设备（endpoint 为推送网关/Webhook 地址），`POST /platform/push/test` 仅向本租户当前账户的启用设备 POST JSON {title,body} 并逐个返回结果。platform=wecom 按企业微信机器人报文、dingtalk 按钉钉机器人报文发送（endpoint 填机器人 Webhook 地址）；接 FCM/APNs 时指向自有推送网关。
- 钉钉加签：注册时可填 `secret`（钉钉机器人加签密钥，存 `sp_push_device.secret`，列表/返回不回显、只回 `hasSecret`；重复注册不填保留原密钥）。下发 dingtalk 且有 secret 时按官方算法加签：`timestamp=当前毫秒`，`sign=URLEncode(Base64(HmacSHA256(timestamp+"\n"+secret, secret)))`，拼到 endpoint 的 `timestamp`/`sign` 查询参。

- 设备新增 tenant_id 归属；升级前无法证明租户归属的旧设备不参与列表及推送，需用所属账号重新注册。显式关闭登录的本地演示模式使用固定账户 local-demo，不接受请求体伪造用户名。

## 数据血缘与审计导出
- `GET /platform/lineage?flowId=` 只查询本租户血缘事件（派发等自动记录，也可由执行链路写入 sp_lineage_event；写入时保存租户标识）。升级前不带租户标识的历史血缘保留原始数据但不向任何租户自动放行。
- `GET /platform/lineage/export.csv?flowId=`、`GET /platform/audit/export.csv?keyword=` 导出 CSV（UTF-8 BOM、公式注入转义）；血缘导出只含本租户，审计全局导出仅系统管理员可用。

## 采集质量评分与自动修复建议
- `GET /platform/quality/{executionId}`：仅当执行归属本租户的流程（含回收站）时，按质量报告（空值率/重复率/行数）与失败分类算 0~100 分、A~E 等级，并给出修复建议（选择器、去重、重试、登录态等）。性质为 suggestion-only：返回 autoRepairApplied=false、requiresHumanConfirmation=true，不自动改流程。

## 空结果策略（节假日无数据）
JSON API 节点 `empty-policy`：`fail`（默认）/`skip`（别名 `ignore`，无数据合法，变量置空、emptyResult=true）/`warn`（告警日志后继续）。仅 `fail-on-empty=1` 时生效。种子「抓取每日菜价」首查当天使用 warn；当天无数据时查近七日最新发布日，再按实际发布日期采集；没有任何已发布报价时明确报告失败。已部署的流程不会被初始化 SQL 覆盖，需在编辑器中另行升级并保留历史记录。

## CI 验证
- build job 内依次跑真 MySQL 四场景、Docker Compose 冷启动（全新卷、表数/种子/登录页/健康）、真实外网探活（example.com + 北京新发地，失败只 warning 不红 CI）。
- AI 联调：`POST /ai/config/test`，未配 Key 返回 local-rules 模式说明，配了真发最小请求验连通（Key 不回显）。

验收证据索引见 [acceptance-evidence.md](acceptance-evidence.md)，样式令牌见 [design-system.md](design-system.md)。
