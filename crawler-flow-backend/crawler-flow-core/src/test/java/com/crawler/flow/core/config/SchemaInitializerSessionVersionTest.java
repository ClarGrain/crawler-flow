package com.crawler.flow.core.config;

import java.sql.SQLException;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class SchemaInitializerSessionVersionTest {
    static final class Schema extends JdbcTemplate {
        boolean userTable,versionColumn;
        final List<String> statements=new ArrayList<>();
        Schema(boolean userTable,boolean versionColumn){this.userTable=userTable;this.versionColumn=versionColumn;}
        @Override public void execute(String sql){
            statements.add(sql);
            if(sql.startsWith("create table if not exists sp_user (")&&!userTable){
                userTable=true;versionColumn=sql.contains("session_version bigint not null default 0");
            }
            if(sql.startsWith("alter table sp_user add column session_version"))versionColumn=true;
        }
        @Override public List<Map<String,Object>> queryForList(String sql){
            assertEquals("select session_version from sp_user where 1=0",sql);
            if(!versionColumn)throw new BadSqlGrammarException("probe",sql,new SQLException("Unknown column","42S22",1054));
            return List.of();
        }
        long versionAlters(){return statements.stream().filter(sql->sql.startsWith("alter table sp_user add column session_version")).count();}
    }
    @Test void newUserTableContainsDefaultVersionWithoutRedundantAlter(){
        Schema db=new Schema(false,false);new SchemaInitializer(db).run(null);
        assertTrue(db.versionColumn);assertEquals(0,db.versionAlters());
        assertTrue(db.statements.stream().anyMatch(sql->sql.startsWith("create table if not exists sp_user (")&&sql.contains("session_version bigint not null default 0")));
    }
    @Test void legacyTableIsUpgradedOnce(){
        Schema db=new Schema(true,false);SchemaInitializer initializer=new SchemaInitializer(db);
        initializer.run(null);initializer.run(null);
        assertTrue(db.versionColumn);assertEquals(1,db.versionAlters());
    }
    @Test void preinstalledVersionRequiresOnlyAReadProbe(){
        Schema db=new Schema(true,true);new SchemaInitializer(db).run(null);
        assertEquals(0,db.versionAlters(),"runtime account must not need ALTER for this preinstalled column");
    }
}
