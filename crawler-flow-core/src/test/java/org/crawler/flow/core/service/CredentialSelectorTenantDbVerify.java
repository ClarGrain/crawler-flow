package org.crawler.flow.core.service;

import java.nio.file.Path;
import java.util.Date;
import org.crawler.flow.core.config.Batch2SchemaInitializer;
import org.crawler.flow.core.config.SelectorHealthSchemaInitializer;
import org.crawler.flow.core.repository.*;
import org.springframework.data.domain.PageRequest;

/** Synthetic rows in the isolated dbverify database; no network/production credentials. */
final class CredentialSelectorTenantDbVerify {
    private CredentialSelectorTenantDbVerify(){}
    static void run(Path dir)throws Exception{
        try(var env=new DbIntegrationVerifyTest.Env(dir,"tenant_credentials")){
            var db=env.jdbc;
            // The shared harness uses Hibernate's standard physical naming, not Spring Boot's
            // snake-case naming; explicit tenant_id remains a non-JPA column in either.
            db.execute("create table if not exists sp_flow(id varchar(64) primary key,name varchar(128),xml longtext,enabled char(1),cron varchar(255),createDate datetime,lastExecuteTime datetime,nextExecuteTime datetime,executeCount int,tenant_id varchar(64))");
            db.execute("create table sp_credential(id varchar(32) primary key,name varchar(128),type varchar(16),domain varchar(255),secret_cipher longtext,expires_at datetime,enabled char(1),remark varchar(512),create_date datetime,update_date datetime)");
            db.execute("create unique index uk_credential_name on sp_credential(name)");
            db.update("insert into sp_credential(id,name) values('legacy','same')");
            var batch=new Batch2SchemaInitializer(db);batch.run(null);
            new SelectorHealthSchemaInitializer(db).run(null);
            DbIntegrationVerifyTest.eq("6 legacy credential defaults to default", "default",
                db.queryForObject("select tenant_id from sp_credential where id='legacy'",String.class));
            var creds=env.ctx.getBean(CredentialRepository.class);
            var service=new CredentialService(creds,new CredentialCrypto("test-fixture-key-not-for-deployment"),db);
            String id=(String)service.save(null,"same","cookie",null,"session=fixture",null,null,null,null,null,null,"a").get("id");
            batch.run(null); // repeat migrations after creating same-name credentials in different tenants
            DbIntegrationVerifyTest.eq("6 migration retains explicit owner","a",
                db.queryForObject("select tenant_id from sp_credential where id=?",String.class,id));
            DbIntegrationVerifyTest.eq("6 tenant a credential count",1,service.listMasked("a").size());
            DbIntegrationVerifyTest.eq("6 default credential count",1,service.listMasked("default").size());
            DbIntegrationVerifyTest.eq("6 name lookup uses owning tenant","session=fixture",
                service.resolveHeaders("same","fixture","https://example.test","a").get("Cookie"));
            boolean rejected=false;try{service.resolveHeaders(id,"fixture","https://example.test","default");}
            catch(IllegalArgumentException denied){rejected=true;}
            DbIntegrationVerifyTest.check("6 foreign credential id not resolved",rejected,"");
            db.update("insert into sp_flow(id,name,tenant_id,enabled,xml) values('a','A','a','1','')");
            db.update("insert into sp_flow(id,name,tenant_id,enabled,xml) values('b','B','b','1','')");
            var flows=env.ctx.getBean(CrawlerFlowRepository.class);
            DbIntegrationVerifyTest.eq("6 list flows scoped",1,flows.findAllInTenant("a").size());
            DbIntegrationVerifyTest.check("6 foreign single flow not visible", flows.findInTenant("b","a").isEmpty(),"");
            DbIntegrationVerifyTest.eq("6 scheduled owner read from DB","b",flows.tenantOfFlow("b").orElseThrow());
            db.update("insert into sp_selector_health_record(id,flow_id,status,create_date) values('a','a','ZERO',current_timestamp),('b','b','ERROR',current_timestamp)");
            var records=env.ctx.getBean(SelectorHealthRecordRepository.class);
            DbIntegrationVerifyTest.eq("6 health history scoped",1L,records.searchTenant("a",null,null,PageRequest.of(0,20)).getTotalElements());
            DbIntegrationVerifyTest.check("6 foreign history hidden",records.searchTenant("a","b",null,PageRequest.of(0,20)).isEmpty(),"");
            DbIntegrationVerifyTest.eq("6 health summary scoped",1L,records.countTenant("a",null,new Date(0)));
            service.recordAuthAlert("fixture","same alert","WARN","a");
            service.recordAuthAlert("fixture","same alert","WARN","b");
            var alerts=env.ctx.getBean(AlertRecordRepository.class);
            DbIntegrationVerifyTest.eq("6 tenant a credential alert",1L,alerts.countTenant("a","OPEN",null));
            DbIntegrationVerifyTest.eq("6 tenant b credential alert",1L,alerts.countTenant("b","OPEN",null));
            DbIntegrationVerifyTest.eq("6 default does not see foreign credentials alerts",0L,alerts.countTenant("default","OPEN",null));
            DbIntegrationVerifyTest.eq("6 alert record tenant persisted","a",alerts.searchTenant("a",null,PageRequest.of(0,20)).getContent().get(0).getTenantId());
        }
    }
}
