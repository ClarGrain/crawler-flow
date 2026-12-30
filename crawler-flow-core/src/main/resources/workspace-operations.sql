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
