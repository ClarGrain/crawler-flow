package org.crawler.flow.core.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Additional opt-in features are provisioned without touching existing business rows. */
@Component @Order(2)
public class DataCenterInitializer implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    public DataCenterInitializer(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(ApplicationArguments args){
        // 仅扩展旧的短密码列，不触碰已足够长的列和已有连接参数。
        if(jdbc.queryForObject("""
                select count(*) from information_schema.columns where table_schema=database()
                and table_name='sp_datasource' and column_name='password' and data_type='varchar'
                and character_maximum_length < 1024
                """,Integer.class)>0) {
            jdbc.execute("alter table sp_datasource modify column password varchar(1024) default null");
        }
        jdbc.execute("create table if not exists sp_datasource_ownership(datasource_id varchar(64) primary key,tenant_id varchar(64) not null)");
        jdbc.update("insert into sp_datasource_ownership(datasource_id,tenant_id) select d.id,'default' from sp_datasource d where not exists(select 1 from sp_datasource_ownership o where o.datasource_id=d.id)");
        jdbc.execute("""
            create table if not exists sp_data_quality_quarantine (
              id varchar(32) primary key,flow_id varchar(64),tenant_id varchar(64),
              report_json longtext,rows_json longtext,create_date datetime
            )""");
        jdbc.execute("""
            create table if not exists sp_export_task_scope (
              task_id varchar(32) primary key,tenant_id varchar(64),query_text varchar(1000),columns_json text
            )""");
        jdbc.execute("""
            create table if not exists sp_data_comparison (
              id varchar(32) primary key,tenant_id varchar(64) not null,flow_id varchar(64) not null,
              before_id varchar(32),after_id varchar(32),key_field varchar(500),status varchar(16),
              create_date datetime not null,error_message varchar(512)
            )""");
        jdbc.execute("""
            create table if not exists sp_data_compare_row (
              job_id varchar(32) not null,side char(1) not null,key_hash varchar(64) not null,
              data_hash varchar(64),data_json longtext,key_json text,
              primary key(job_id,side,key_hash)
            )""");
        createDatasetPolicyTable(jdbc);
        if(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema=database() and table_name='sp_dataset_policy' and column_name='persist_rows'",Integer.class)==0)
            jdbc.execute("alter table sp_dataset_policy add column persist_rows int default 0");
        for(var column:java.util.Map.of("archive_claim","varchar(64)","archive_lease_until","datetime(3)",
                "export_claim","varchar(64)","export_lease_until","datetime(3)","last_attempt","datetime(3)").entrySet()){
            if(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema=database() and table_name='sp_dataset_policy' and column_name=?",Integer.class,column.getKey())==0){
                try{jdbc.execute("alter table sp_dataset_policy add column "+column.getKey()+" "+column.getValue());}
                catch(org.springframework.dao.DataAccessException failure){
                    if(jdbc.queryForObject("select count(*) from information_schema.columns where table_schema=database() and table_name='sp_dataset_policy' and column_name=?",Integer.class,column.getKey())==0)throw failure;
                }
            }
        }
        jdbc.execute("""
            create table if not exists sp_dataset_archive (
              id varchar(32) primary key,flow_id varchar(64),tenant_id varchar(64),
              cutoff datetime,row_count bigint,status varchar(16),sha256 varchar(64),
              content longblob,create_date datetime,error_message varchar(512)
            )""");
        jdbc.execute("""
            create table if not exists sp_datasource_health (
              id varchar(64) primary key,status varchar(16),duration_ms bigint,checked_at datetime,
              automatic char(1) default '0',check_minutes int default 15,next_check datetime,
              failure_count int default 0,last_error varchar(512)
            )""");
        jdbc.execute("""
            create table if not exists sp_datasource_schema_preview (
              id varchar(32) primary key,datasource_id varchar(64),tenant_id varchar(64),
              ddl text,expires_at datetime,consumed char(1) default '0'
            )""");
        jdbc.execute("""
            create table if not exists sp_data_change_rule (
              flow_id varchar(64) primary key,tenant_id varchar(64),key_field varchar(500),
              value_field varchar(500),threshold_percent double default 10,enabled char(1) default '0',
              last_execution varchar(32),updated_date datetime
            )""");
        jdbc.execute("""
            create table if not exists sp_data_change_event (
              id varchar(32) primary key,flow_id varchar(64),tenant_id varchar(64),before_execution varchar(32),
              after_execution varchar(32),comparison_id varchar(32),change_count bigint,create_date datetime,
              unique key uk_change_execution(flow_id,after_execution)
            )""");
    }

    static void createDatasetPolicyTable(JdbcTemplate jdbc) {
        jdbc.execute("""
            create table if not exists sp_dataset_policy (
              flow_id varchar(64) primary key,tenant_id varchar(64) not null,
              export_cron varchar(255),export_format varchar(16),export_enabled char(1) default '0',
              next_export datetime,last_export datetime,archive_enabled char(1) default '0',
              retention_days int default 90,persist_rows int default 0,last_archive datetime,last_error varchar(512),
              archive_claim varchar(64),archive_lease_until datetime(3),
              export_claim varchar(64),export_lease_until datetime(3),last_attempt datetime(3)
            )""");
    }
}
