-- MySQL 8.x 初始化脚本
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS=0;

DROP TABLE IF EXISTS `sp_flow`;
CREATE TABLE `sp_flow` (
  `id` varchar(32) NOT NULL,
  `name` varchar(64) DEFAULT NULL,
  `xml` longtext,
  `cron` varchar(255) DEFAULT NULL,
  `enabled` char(1) DEFAULT '0',
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  `last_execute_time` datetime DEFAULT NULL,
  `next_execute_time` datetime DEFAULT NULL,
  `execute_count` int DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO `sp_flow` VALUES ('b45fb98d2a564c23ba623a377d5e12e9', '爬取码云GVP', '<mxGraphModel>\n  <root>\n    <mxCell id=\"0\">\n      <JsonProperty as=\"data\">\n        {&quot;flowName&quot;:&quot;爬取码云GVP&quot;,&quot;threadCount&quot;:&quot;&quot;}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"1\" parent=\"0\"/>\n    <mxCell id=\"2\" value=\"开始\" style=\"start\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"80\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\"/>\n      <JsonProperty as=\"data\">\n        {&quot;shape&quot;:&quot;start&quot;}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"5\" value=\"抓取GVP列表\" style=\"request\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"180\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\"/>\n      <JsonProperty as=\"data\">\n        {&quot;value&quot;:&quot;抓取GVP列表&quot;,&quot;loopVariableName&quot;:&quot;&quot;,&quot;sleep&quot;:&quot;&quot;,&quot;timeout&quot;:&quot;30000&quot;,&quot;response-charset&quot;:&quot;&quot;,&quot;method&quot;:&quot;GET&quot;,&quot;body-type&quot;:&quot;none&quot;,&quot;body-content-type&quot;:&quot;text/plain&quot;,&quot;loopCount&quot;:&quot;&quot;,&quot;url&quot;:&quot;https://gitee.com/gvp/all&quot;,&quot;proxy&quot;:&quot;&quot;,&quot;request-body&quot;:[&quot;&quot;],&quot;follow-redirect&quot;:&quot;1&quot;,&quot;header-name&quot;:[&quot;User-Agent&quot;],&quot;header-value&quot;:[&quot;Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36&quot;],&quot;shape&quot;:&quot;request&quot;}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"6\" value=\"\" parent=\"1\" source=\"2\" target=\"5\" edge=\"1\">\n      <mxGeometry relative=\"1\" as=\"geometry\"/>\n      <JsonProperty as=\"data\">\n        {&quot;value&quot;:&quot;&quot;,&quot;condition&quot;:&quot;&quot;}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"7\" value=\"提取项目名、地址、描述\" style=\"variable\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"330\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\"/>\n      <JsonProperty as=\"data\">\n        {&quot;value&quot;:&quot;提取项目名、地址、描述&quot;,&quot;loopVariableName&quot;:&quot;&quot;,&quot;variable-name&quot;:[&quot;projectUrls&quot;,&quot;projectNames&quot;,&quot;projectDescs&quot;],&quot;loopCount&quot;:&quot;&quot;,&quot;variable-value&quot;:[&quot;${extract.selectors(resp.html,&#x27;.categorical-project-card &gt; a&#x27;,&#x27;attr&#x27;,&#x27;href&#x27;)}&quot;,&quot;${extract.selectors(resp.html,&#x27;.categorical-project-card .project-name&#x27;,&#x27;text&#x27;)}&quot;,&quot;${extract.selectors(resp.html,&#x27;.categorical-project-card .project-description&#x27;,&#x27;text&#x27;)}&quot;],&quot;shape&quot;:&quot;variable&quot;}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"8\" value=\"\" parent=\"1\" source=\"5\" target=\"7\" edge=\"1\">\n      <mxGeometry relative=\"1\" as=\"geometry\"/>\n      <JsonProperty as=\"data\">\n        {&quot;value&quot;:&quot;&quot;,&quot;condition&quot;:&quot;&quot;}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"14\" value=\"输出\" style=\"output\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"480\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\"/>\n      <JsonProperty as=\"data\">\n        {&quot;value&quot;:&quot;输出&quot;,&quot;loopVariableName&quot;:&quot;projectIndex&quot;,&quot;loopCount&quot;:&quot;10&quot;,&quot;output-name&quot;:[&quot;项目名&quot;,&quot;项目地址&quot;,&quot;项目描述&quot;],&quot;output-value&quot;:[&quot;${projectNames[projectIndex]}&quot;,&quot;https://gitee.com${projectUrls[projectIndex]}&quot;,&quot;${projectDescs[projectIndex]}&quot;],&quot;shape&quot;:&quot;output&quot;}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"15\" value=\"\" parent=\"1\" source=\"7\" target=\"14\" edge=\"1\">\n      <mxGeometry relative=\"1\" as=\"geometry\"/>\n      <JsonProperty as=\"data\">\n        {&quot;value&quot;:&quot;&quot;,&quot;condition&quot;:&quot;&quot;}\n      </JsonProperty>\n    </mxCell>\n  </root>\n</mxGraphModel>\n', null, '0', '2019-08-22 13:46:54', null, null, null);
INSERT INTO `sp_flow` VALUES ('f0a67f17ee1a498a9b2f4ca30556f3c3', '抓取每日菜价', '<mxGraphModel>\n  <root>\n    <mxCell id=\"0\">\n      <JsonProperty as=\"data\">\n        {\"flowName\":\"抓取每日菜价\",\"threadCount\":\"\"}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"1\" parent=\"0\" />\n    <mxCell id=\"2\" value=\"开始\" style=\"start\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"80\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\" />\n      <JsonProperty as=\"data\">\n        {\"shape\":\"start\"}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"3\" value=\"设置报价日期\" style=\"variable\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"219.83334350585938\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\" />\n      <JsonProperty as=\"data\">\n        {\"value\":\"设置报价日期\",\"shape\":\"variable\",\"variable-name\":[\"quoteDay\"],\"variable-value\":[\"${date.format(date.now(),\'yyyy/MM/dd\')}\"]}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"4\" value=\"\" parent=\"1\" source=\"2\" target=\"3\" edge=\"1\">\n      <mxGeometry relative=\"1\" as=\"geometry\" />\n      <JsonProperty as=\"data\">\n        {\"value\":\"\",\"condition\":\"\"}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"5\" value=\"查询当日蔬菜报价\" style=\"jsonApi\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"350\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\" />\n      <JsonProperty as=\"data\">{\"value\":\"查询当日蔬菜报价\",\"shape\":\"jsonApi\",\"url\":\"http://www.xinfadi.com.cn/getPriceData.html\",\"method\":\"POST\",\"body-type\":\"form\",\"timeout\":\"30000\",\"parameter-name\":[\"limit\",\"current\",\"prodPcatid\",\"pubDateStartTime\",\"pubDateEndTime\"],\"parameter-value\":[\"500\",\"1\",\"1186\",\"${quoteDay}\",\"${quoteDay}\"],\"header-template\":\"none\",\"header-name\":[\"User-Agent\"],\"header-value\":[\"CrawlerFlow\"],\"follow-redirect\":\"1\",\"fail-on-http-error\":\"1\",\"fail-on-empty\":\"1\",\"empty-policy\":\"warn\",\"result-variable\":\"market\",\"extract-name\":[\"rows\"],\"extract-path\":[\"$.list\"]}</JsonProperty>\n    </mxCell>\n    <mxCell id=\"6\" value=\"\" parent=\"1\" source=\"3\" target=\"5\" edge=\"1\">\n      <mxGeometry relative=\"1\" as=\"geometry\" />\n      <JsonProperty as=\"data\">\n        {\"value\":\"\",\"condition\":\"${ex == null}\"}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"7\" value=\"输出\" style=\"output\" parent=\"1\" vertex=\"1\">\n      <mxGeometry x=\"480.16668701171875\" y=\"80\" width=\"24\" height=\"24\" as=\"geometry\" />\n      <JsonProperty as=\"data\">\n        {\"value\":\"输出\",\"shape\":\"output\",\"loopVariableName\":\"i\",\"loopCount\":\"${list.length(rows)}\",\"output-name\":[\"菜名\",\"菜价\",\"单位\",\"发布日期\",\"规格\",\"产地\"],\"output-value\":[\"${rows[i].prodName}\",\"${rows[i].avgPrice}\",\"元/${rows[i].unitInfo}\",\"${rows[i].pubDate}\",\"${rows[i].specInfo}\",\"${rows[i].place}\"]}\n      </JsonProperty>\n    </mxCell>\n    <mxCell id=\"8\" value=\"当天有报价\" parent=\"1\" source=\"5\" target=\"7\" edge=\"1\">\n      <mxGeometry relative=\"1\" as=\"geometry\" />\n      <JsonProperty as=\"data\">{\"value\":\"当天有报价\",\"condition\":\"${ex == null &amp;&amp; list.length(rows) &gt; 0}\"}</JsonProperty>\n    </mxCell>\n  <mxCell id=\"9\" value=\"查近七日最新发布日\" style=\"jsonApi\" parent=\"1\" vertex=\"1\"><mxGeometry x=\"420\" y=\"240\" width=\"24\" height=\"24\" as=\"geometry\" /><JsonProperty as=\"data\">{\"value\":\"查近七日最新发布日\",\"shape\":\"jsonApi\",\"url\":\"http://www.xinfadi.com.cn/getPriceData.html\",\"method\":\"POST\",\"body-type\":\"form\",\"timeout\":\"30000\",\"parameter-name\":[\"limit\",\"current\",\"prodPcatid\",\"pubDateStartTime\",\"pubDateEndTime\"],\"parameter-value\":[\"1\",\"1\",\"1186\",\"${date.format(date.addDays(date.now(),-7),\'yyyy/MM/dd\')}\",\"${quoteDay}\"],\"header-template\":\"none\",\"header-name\":[\"User-Agent\"],\"header-value\":[\"CrawlerFlow\"],\"follow-redirect\":\"1\",\"fail-on-http-error\":\"1\",\"fail-on-empty\":\"1\",\"empty-policy\":\"fail\",\"result-variable\":\"latestPriceResponse\",\"extract-name\":[\"latestRows\"],\"extract-path\":[\"$.list\"]}</JsonProperty></mxCell><mxCell id=\"10\" value=\"取真实发布日期\" style=\"variable\" parent=\"1\" vertex=\"1\"><mxGeometry x=\"600\" y=\"240\" width=\"24\" height=\"24\" as=\"geometry\" /><JsonProperty as=\"data\">{\"variable-name\":[\"quoteDay\"],\"variable-value\":[\"${string.replace(string.substring(latestRows[0].pubDate,0,10),\'-\',\'/\')}\"],\"shape\":\"variable\",\"value\":\"取真实发布日期\"}</JsonProperty></mxCell><mxCell id=\"11\" value=\"查询最近已发布日全部报价\" style=\"jsonApi\" parent=\"1\" vertex=\"1\"><mxGeometry x=\"780\" y=\"240\" width=\"24\" height=\"24\" as=\"geometry\" /><JsonProperty as=\"data\">{\"value\":\"查询最近已发布日全部报价\",\"shape\":\"jsonApi\",\"url\":\"http://www.xinfadi.com.cn/getPriceData.html\",\"method\":\"POST\",\"body-type\":\"form\",\"timeout\":\"30000\",\"parameter-name\":[\"limit\",\"current\",\"prodPcatid\",\"pubDateStartTime\",\"pubDateEndTime\"],\"parameter-value\":[\"500\",\"1\",\"1186\",\"${quoteDay}\",\"${quoteDay}\"],\"header-template\":\"none\",\"header-name\":[\"User-Agent\"],\"header-value\":[\"CrawlerFlow\"],\"follow-redirect\":\"1\",\"fail-on-http-error\":\"1\",\"fail-on-empty\":\"1\",\"empty-policy\":\"fail\",\"result-variable\":\"market\",\"extract-name\":[\"rows\"],\"extract-path\":[\"$.list\"]}</JsonProperty></mxCell><mxCell id=\"12\" value=\"当天尚未发布\" edge=\"1\" source=\"5\" target=\"9\" parent=\"1\"><mxGeometry relative=\"1\" as=\"geometry\" /><JsonProperty as=\"data\">{\"value\":\"当天尚未发布\",\"condition\":\"${ex == null &amp;&amp; list.length(rows) == 0}\"}</JsonProperty></mxCell><mxCell id=\"13\" value=\"\" edge=\"1\" source=\"9\" target=\"10\" parent=\"1\"><mxGeometry relative=\"1\" as=\"geometry\" /><JsonProperty as=\"data\">{\"value\":\"\",\"condition\":\"${ex == null}\"}</JsonProperty></mxCell><mxCell id=\"14\" value=\"\" edge=\"1\" source=\"10\" target=\"11\" parent=\"1\"><mxGeometry relative=\"1\" as=\"geometry\" /><JsonProperty as=\"data\">{\"value\":\"\",\"condition\":\"${ex == null}\"}</JsonProperty></mxCell><mxCell id=\"15\" value=\"最近已发布\" edge=\"1\" source=\"11\" target=\"7\" parent=\"1\"><mxGeometry relative=\"1\" as=\"geometry\" /><JsonProperty as=\"data\">{\"value\":\"最近已发布\",\"condition\":\"${ex == null}\"}</JsonProperty></mxCell></root>\n</mxGraphModel>\n', null, '0', '2019-08-22 13:48:22', null, null, null);

DROP TABLE IF EXISTS `sp_datasource`;
CREATE TABLE `sp_datasource` (
  `id` varchar(32) NOT NULL,
  `name` varchar(255) DEFAULT NULL,
  `driver_class_name` varchar(255) DEFAULT NULL,
  `jdbc_url` varchar(255) DEFAULT NULL,
  `username` varchar(64) DEFAULT NULL,
  `password` varchar(1024) DEFAULT NULL,
  `create_date` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
-- 执行历史（每次流程执行一行：定时/手动/REST/编辑器测试）
DROP TABLE IF EXISTS `sp_execution_request_log`;
DROP TABLE IF EXISTS `sp_execution_record`;
CREATE TABLE `sp_execution_record` (
  `id` varchar(32) NOT NULL,
  `flow_id` varchar(64) DEFAULT NULL,
  `flow_name` varchar(128) DEFAULT NULL,
  `trigger_type` varchar(16) DEFAULT NULL COMMENT 'SCHEDULED/MANUAL/REST/TEST/RESUME',
  `status` varchar(32) DEFAULT NULL COMMENT 'RUNNING/SUCCESS/FAILED/PARTIALLY_SUCCEEDED',
  `start_time` datetime DEFAULT NULL,
  `end_time` datetime DEFAULT NULL,
  `duration_ms` bigint DEFAULT NULL,
  `output_count` int DEFAULT NULL,
  `error_message` text,
  `quality_json` longtext COMMENT '输出数据质量报告JSON',
  `failure_category` varchar(32) DEFAULT NULL COMMENT '失败归因分类',
  `snapshot_html` longtext COMMENT '失败页面快照',
  `node_timings_json` longtext COMMENT '节点耗时瀑布JSON',
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_exec_flow_time` (`flow_id`, `start_time`),
  KEY `idx_exec_status_time` (`status`, `start_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
-- 存量库补宽（旧 status varchar(16) 装不下 PARTIALLY_SUCCEEDED；新库已是 32，重复执行无害，
-- SchemaInitializer 启动时也会自动补宽）
ALTER TABLE `sp_execution_record` MODIFY COLUMN `status` varchar(32) DEFAULT NULL COMMENT 'RUNNING/SUCCESS/FAILED/PARTIALLY_SUCCEEDED';

-- 请求日志只保存脱敏响应片段，删除运行记录时同步清除。
CREATE TABLE `sp_execution_request_log` (
  id varchar(32) PRIMARY KEY, execution_id varchar(32) NOT NULL,
  node_id varchar(64), node_name varchar(128), node_shape varchar(32), attempt int,
  method varchar(16), url varchar(1024), status_code int, success boolean,
  duration_ms bigint, started_at datetime(3), error_message varchar(128),
  response_body text, body_truncated boolean,
  KEY idx_request_log_execution (execution_id, started_at, id),
  CONSTRAINT fk_request_log_execution FOREIGN KEY (execution_id) REFERENCES sp_execution_record(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;


-- 全局代理池（enabled='1' 参与轮换，与 crawler.proxy.pool 配置合并）
DROP TABLE IF EXISTS `sp_proxy`;
CREATE TABLE `sp_proxy` (
  `id` varchar(32) NOT NULL,
  `host` varchar(255) DEFAULT NULL,
  `port` int DEFAULT NULL,
  `protocol` varchar(16) DEFAULT 'http' COMMENT 'http/https/socks5',
  `username` varchar(128) DEFAULT NULL,
  `password` varchar(255) DEFAULT NULL,
  `enabled` char(1) DEFAULT '1',
  `remark` varchar(255) DEFAULT NULL,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_proxy_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 增量采集去重库（scope 隔离，key_hash 唯一）
DROP TABLE IF EXISTS `sp_dedup_record`;
CREATE TABLE `sp_dedup_record` (
  `id` varchar(32) NOT NULL,
  `scope` varchar(128) DEFAULT NULL,
  `key_hash` varchar(64) NOT NULL,
  `key_value` varchar(512) DEFAULT NULL,
  `flow_id` varchar(64) DEFAULT NULL,
  `hit_count` int DEFAULT 1,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dedup_key_hash` (`key_hash`),
  KEY `idx_dedup_scope` (`scope`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 流程版本（每次保存自动留版，回滚也留版）
DROP TABLE IF EXISTS `sp_flow_version`;
CREATE TABLE `sp_flow_version` (
  `id` varchar(32) NOT NULL,
  `flow_id` varchar(64) DEFAULT NULL,
  `version_no` int DEFAULT NULL,
  `name` varchar(128) DEFAULT NULL,
  `xml` longtext,
  `cron` varchar(255) DEFAULT NULL,
  `remark` varchar(512) DEFAULT NULL,
  `created_by` varchar(64) DEFAULT NULL,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_flow_version` (`flow_id`,`version_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 多用户（role: admin/editor/viewer；密码 PBKDF2 哈希）
DROP TABLE IF EXISTS `sp_user`;
CREATE TABLE `sp_user` (
  `id` varchar(32) NOT NULL,
  `username` varchar(64) NOT NULL,
  `password_hash` varchar(255) DEFAULT NULL,
  `session_version` bigint NOT NULL DEFAULT 0,
  `role` varchar(16) DEFAULT 'viewer',
  `enabled` char(1) DEFAULT '1',
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  `last_login` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 操作审计
DROP TABLE IF EXISTS `sp_audit_log`;
CREATE TABLE `sp_audit_log` (
  `id` varchar(32) NOT NULL,
  `username` varchar(64) DEFAULT NULL,
  `action` varchar(128) DEFAULT NULL,
  `target` varchar(255) DEFAULT NULL,
  `detail` varchar(512) DEFAULT NULL,
  `ip` varchar(64) DEFAULT NULL,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_audit_time` (`create_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 告警中心：规则（flow_id 为空=全部流程；type FAILURE_RATE 失败率% / CONSECUTIVE_FAILURES 连续失败次数）
DROP TABLE IF EXISTS `sp_alert_rule`;
CREATE TABLE `sp_alert_rule` (
  `tenant_id` varchar(64) DEFAULT 'default',
  `id` varchar(32) NOT NULL,
  `name` varchar(128) DEFAULT NULL,
  `flow_id` varchar(64) DEFAULT NULL COMMENT '空=全部流程',
  `type` varchar(32) DEFAULT NULL COMMENT 'FAILURE_RATE/CONSECUTIVE_FAILURES',
  `threshold` double DEFAULT NULL COMMENT '失败率%或连续次数',
  `window_minutes` int DEFAULT NULL,
  `min_samples` int DEFAULT NULL,
  `webhook_url` varchar(512) DEFAULT NULL,
  `enabled` char(1) DEFAULT '1',
  `cooldown_minutes` int DEFAULT NULL,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_alert_rule_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 告警记录（status OPEN/ACK；notified 1=webhook通知成功 0=未通知/失败）
DROP TABLE IF EXISTS `sp_alert_record`;
CREATE TABLE `sp_alert_record` (
  `id` varchar(32) NOT NULL,
  `tenant_id` varchar(64) DEFAULT 'default',
  `rule_id` varchar(32) DEFAULT NULL,
  `rule_name` varchar(128) DEFAULT NULL,
  `flow_id` varchar(64) DEFAULT NULL,
  `flow_name` varchar(128) DEFAULT NULL,
  `level` varchar(16) DEFAULT NULL COMMENT 'WARN/CRITICAL',
  `message` varchar(1024) DEFAULT NULL,
  `status` varchar(16) DEFAULT 'OPEN' COMMENT 'OPEN/ACK',
  `notified` char(1) DEFAULT '0',
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_alert_record_status_time` (`status`, `create_date`),
  KEY `idx_alert_record_rule_flow_time` (`rule_id`, `flow_id`, `create_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 断点续爬 checkpoint（失败/停止时保存快照，续跑租约防双跑）
DROP TABLE IF EXISTS `sp_execution_checkpoint`;
CREATE TABLE `sp_execution_checkpoint` (
  `id` varchar(32) NOT NULL,
  `execution_id` varchar(32) DEFAULT NULL,
  `flow_id` varchar(64) DEFAULT NULL,
  `flow_name` varchar(128) DEFAULT NULL,
  `flow_xml` longtext,
  `status` varchar(16) DEFAULT NULL COMMENT 'READY/CONSUMED',
  `failed_node_id` varchar(64) DEFAULT NULL,
  `failed_node_name` varchar(128) DEFAULT NULL,
  `variables_json` longtext,
  `completed_nodes_json` longtext,
  `loop_progress_json` longtext,
  `cursor_json` longtext COMMENT '游标(循环进度)',
  `success_count` int DEFAULT NULL,
  `failure_count` int DEFAULT NULL,
  `failed_queue_json` longtext,
  `lease_owner` varchar(64) DEFAULT NULL,
  `lease_until` datetime DEFAULT NULL,
  `lease_version` bigint DEFAULT 0 COMMENT '租约 fencing token',
  `error_message` text,
  `failure_category` varchar(32) DEFAULT NULL,
  `status_code` int DEFAULT NULL,
  `snapshot_html` longtext,
  `resumed_execution_id` varchar(32) DEFAULT NULL,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_checkpoint_execution` (`execution_id`,`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 试跑临时集（新批次以执行编号作为主键，转正前不进入正式数据出口）
CREATE TABLE IF NOT EXISTS `sp_trial_result` (
  `id` varchar(32) NOT NULL,
  `flow_id` varchar(64), `flow_name` varchar(128),
  `params_json` longtext, `outputs_json` longtext, `output_count` int,
  `status` varchar(16) DEFAULT 'TEMP',
  `create_date` datetime, `promote_date` datetime,
  PRIMARY KEY (`id`),
  KEY `idx_trial_flow` (`flow_id`, `create_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 执行输出落库（数据出口：JSON/CSV/JSONL 查询，写入幂等键唯一）
DROP TABLE IF EXISTS `sp_execution_output`;
CREATE TABLE `sp_execution_output` (
  `id` varchar(32) NOT NULL,
  `execution_id` varchar(32) DEFAULT NULL,
  `flow_id` varchar(64) DEFAULT NULL,
  `node_id` varchar(64) DEFAULT NULL,
  `node_name` varchar(128) DEFAULT NULL,
  `row_index` int DEFAULT NULL,
  `data_json` longtext,
  `idempotency_key` varchar(96) DEFAULT NULL COMMENT 'executionId:rowIndex',
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_output_idempotency` (`idempotency_key`),
  KEY `idx_output_execution` (`execution_id`,`row_index`),
  KEY `idx_output_flow_time` (`flow_id`,`create_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 只读 API Key（只存 SHA-256 哈希，可禁用/轮换/限速）
DROP TABLE IF EXISTS `sp_api_key`;
CREATE TABLE `sp_api_key` (
  `id` varchar(32) NOT NULL,
  `name` varchar(128) DEFAULT NULL,
  `key_hash` varchar(64) DEFAULT NULL,
  `enabled` char(1) DEFAULT '1',
  `rate_limit_per_min` int DEFAULT 60,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  `last_used_date` datetime DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_api_key_hash` (`key_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 异步导出任务（签名链接过期下载）
DROP TABLE IF EXISTS `sp_export_task`;
CREATE TABLE `sp_export_task` (
  `id` varchar(32) NOT NULL,
  `execution_id` varchar(32) DEFAULT NULL,
  `flow_id` varchar(64) DEFAULT NULL,
  `format` varchar(16) DEFAULT NULL COMMENT 'csv/json/jsonl',
  `status` varchar(16) DEFAULT NULL COMMENT 'PENDING/RUNNING/DONE/FAILED',
  `content` longtext,
  `row_count` int DEFAULT NULL,
  `error_message` varchar(512) DEFAULT NULL,
  `expires_at` datetime DEFAULT NULL,
  `create_date` datetime DEFAULT CURRENT_TIMESTAMP,
  `update_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- AI 配置（单例 id=default；provider=local 或未配齐时走本地规则，否则 OpenAI 兼容 LLM；api_key_cipher 为加密密文，永不回显）
DROP TABLE IF EXISTS `sp_ai_config`;
CREATE TABLE `sp_ai_config` (
  `id` varchar(32) NOT NULL COMMENT '单例固定 default',
  `enabled` tinyint(1) DEFAULT 0 COMMENT '是否启用 LLM',
  `provider` varchar(64) DEFAULT 'local' COMMENT 'local=本地规则，其余按 OpenAI 兼容协议',
  `base_url` varchar(512) DEFAULT NULL COMMENT '如 https://api.openai.com/v1',
  `model` varchar(128) DEFAULT NULL,
  `api_key_cipher` longtext COMMENT 'API Key 密文（CredentialCrypto），永不回显',
  `timeout_ms` int DEFAULT 30000,
  `update_date` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 工作空间分组与回收站（存量库由 WorkspaceService 启动时补建）

create table if not exists sp_flow_label (
  flow_id varchar(64) primary key, folder varchar(64), tags varchar(255), pinned int default 0
);

create table if not exists sp_flow_trash (
  id varchar(64) primary key, tenant_id varchar(64) not null, name varchar(128), xml longtext,
  cron varchar(255), create_date datetime, last_execute_time datetime, execute_count int,
  deleted_by varchar(128), deleted_at datetime not null
);

-- 数据质量规则与执行验收记录
create table if not exists sp_data_quality_rule (
 flow_id varchar(64) not null primary key, tenant_id varchar(64) not null,
 rules_json longtext not null, version bigint not null default 1,
 enabled char(1) not null default '1', updated_date datetime not null
);
create table if not exists sp_data_quality_check (
 id varchar(32) not null primary key, execution_id varchar(32) not null,
 flow_id varchar(64) not null, tenant_id varchar(64) not null,
 rule_version bigint not null, passed char(1) not null,
 report_json longtext, create_date datetime not null,
 unique key uk_quality_execution_rule (execution_id,rule_version)
);

-- 告警处理说明与通知重试
create table if not exists sp_alert_delivery (
    id varchar(32) primary key, attempts int default 0, last_error varchar(512),
    next_retry datetime(3), last_attempt datetime(3), process_note varchar(1000),
    handled_by varchar(128), resolved_at datetime(3)
);

-- Workbench extension schema

create table if not exists sp_role_policy (
  tenant_id varchar(64) not null, role_name varchar(16) not null,
  grants_json text not null, updated_by varchar(128) not null, updated_at datetime not null,
  primary key(tenant_id, role_name)
);
create table if not exists sp_monitor_sample (
  sample_time bigint not null primary key, cpu_pct double, used_mb double, threads int,
  connections int, waiting int, active_jobs int, storage_mb double
);
create table if not exists sp_alert_routing (
  tenant_id varchar(64) not null, flow_id varchar(64) not null, assignee varchar(128),
  grace_minutes int not null default 0, last_checked datetime, updated_at datetime not null,
  primary key (tenant_id, flow_id)
);
create table if not exists sp_alert_owner (
  alert_id varchar(32) primary key, tenant_id varchar(64) not null, assignee varchar(128) not null,
  assigned_at datetime not null, assigned_by varchar(128) not null
);
create table if not exists sp_change_log (
  id varchar(32) primary key, tenant_id varchar(64) not null, actor varchar(128) not null,
  action varchar(96) not null, subject_id varchar(128) not null, changes longtext not null, created_at datetime(3) not null,
  index idx_change_time(tenant_id, created_at)
);
create table if not exists sp_flow_schedule(flow_id varchar(64) primary key, timezone varchar(64), weekdays varchar(32), excluded_dates text, included_dates text, misfire_policy varchar(20));
create table if not exists sp_flow_favorite(flow_id varchar(64), username varchar(128), tenant_id varchar(64), primary key(flow_id,username,tenant_id));
create table if not exists sp_execution_request (
  request_key varchar(64) primary key,execution_id varchar(32)
);
create table if not exists sp_execution_queue(
  id varchar(32) primary key,flow_id varchar(64),flow_name varchar(128),flow_xml longtext,
  variables_json longtext,trigger_type varchar(16),next_fire datetime,state varchar(16),
  queued_at bigint,priority bigint default 0,owner varchar(64),lease_until bigint,
  payload_protection varchar(16)
);
create table if not exists sp_execution_admission (
  id varchar(64) primary key, owner varchar(64), max_concurrent int,
  lease_until bigint, execution_id varchar(32), requested_action varchar(12)
);
create table if not exists sp_api_key_owner (
  api_key_id varchar(32) primary key,tenant_id varchar(64) not null default 'default'
);
create table if not exists sp_datasource_ownership(datasource_id varchar(64) primary key,tenant_id varchar(64) not null);
create table if not exists sp_data_quality_quarantine (
  id varchar(32) primary key,flow_id varchar(64),tenant_id varchar(64),
  report_json longtext,rows_json longtext,create_date datetime
);
create table if not exists sp_export_task_scope (
  task_id varchar(32) primary key,tenant_id varchar(64),query_text varchar(1000),columns_json text
);
create table if not exists sp_data_comparison (
  id varchar(32) primary key,tenant_id varchar(64) not null,flow_id varchar(64) not null,
  before_id varchar(32),after_id varchar(32),key_field varchar(500),status varchar(16),
  create_date datetime not null,error_message varchar(512)
);
create table if not exists sp_data_compare_row (
  job_id varchar(32) not null,side char(1) not null,key_hash varchar(64) not null,
  data_hash varchar(64),data_json longtext,key_json text,
  primary key(job_id,side,key_hash)
);
create table if not exists sp_dataset_policy (
  flow_id varchar(64) primary key,tenant_id varchar(64) not null,
  export_cron varchar(255),export_format varchar(16),export_enabled char(1) default '0',
  next_export datetime,last_export datetime,archive_enabled char(1) default '0',
  retention_days int default 90,persist_rows int default 0,last_archive datetime,last_error varchar(512),
  archive_claim varchar(64),archive_lease_until datetime(3),
  export_claim varchar(64),export_lease_until datetime(3),last_attempt datetime(3)
);
create table if not exists sp_dataset_archive (
  id varchar(32) primary key,flow_id varchar(64),tenant_id varchar(64),
  cutoff datetime,row_count bigint,status varchar(16),sha256 varchar(64),
  content longblob,create_date datetime,error_message varchar(512)
);
create table if not exists sp_datasource_health (
  id varchar(64) primary key,status varchar(16),duration_ms bigint,checked_at datetime,
  automatic char(1) default '0',check_minutes int default 15,next_check datetime,
  failure_count int default 0,last_error varchar(512)
);
create table if not exists sp_datasource_schema_preview (
  id varchar(32) primary key,datasource_id varchar(64),tenant_id varchar(64),
  ddl text,expires_at datetime,consumed char(1) default '0'
);
create table if not exists sp_data_change_rule (
  flow_id varchar(64) primary key,tenant_id varchar(64),key_field varchar(500),
  value_field varchar(500),threshold_percent double default 10,enabled char(1) default '0',
  last_execution varchar(32),updated_date datetime
);
create table if not exists sp_data_change_event (
  id varchar(32) primary key,flow_id varchar(64),tenant_id varchar(64),before_execution varchar(32),
  after_execution varchar(32),comparison_id varchar(32),change_count bigint,create_date datetime,
  unique key uk_change_execution(flow_id,after_execution)
);
create table if not exists sp_editor_draft (
  tenant_id varchar(64) not null, username varchar(128) not null, draft_key varchar(64) not null,
  xml longtext not null, base_revision varchar(64), updated_at datetime(3) not null,
  primary key(tenant_id,username,draft_key)
);
