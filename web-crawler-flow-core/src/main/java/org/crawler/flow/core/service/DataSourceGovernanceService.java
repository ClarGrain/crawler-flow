package org.crawler.flow.core.service;

import java.sql.*;
import java.util.*;
import java.util.Date;
import javax.sql.DataSource;
import org.crawler.flow.core.utils.DataSourceUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Tenant ownership, opt-in health checks and confirmed generated schema DDL. No arbitrary SQL. */
@Service
public class DataSourceGovernanceService {
    private final JdbcTemplate jdbc;
    private final DataSourceUsageService usage;
    public DataSourceGovernanceService(JdbcTemplate jdbc,DataSourceUsageService usage){this.jdbc=jdbc;this.usage=usage;}
    public void require(String tenant,String id){
        if(id==null||jdbc.queryForObject("select count(*) from sp_datasource_ownership where datasource_id=? and tenant_id=?",Long.class,id,tenant)!=1)
            throw new IllegalArgumentException("数据源不存在或不属于当前租户");
    }
    public void forget(String id){
        jdbc.update("delete from sp_datasource_ownership where datasource_id=?",id);
        jdbc.update("delete from sp_datasource_health where id=?",id);
        jdbc.update("delete from sp_datasource_schema_preview where datasource_id=?",id);
    }
    public void own(String tenant,String id){
        jdbc.update("insert into sp_datasource_ownership(datasource_id,tenant_id) values(?,?)",id,tenant);
    }
    public List<String> ids(String tenant){return jdbc.queryForList("select datasource_id from sp_datasource_ownership where tenant_id=?",String.class,tenant);}
    public void healthPolicy(String tenant,String id,boolean enabled,int minutes){
        require(tenant,id);
        if(minutes<1||minutes>1440)throw new IllegalArgumentException("检测周期为 1–1440 分钟");
        jdbc.update("insert into sp_datasource_health(id,status,automatic,check_minutes,next_check) values(?,'NOT_TESTED',?,?,current_timestamp) on duplicate key update automatic=values(automatic),check_minutes=values(check_minutes),next_check=values(next_check)",id,enabled?"1":"0",minutes);
    }
    private Connection connect(String id)throws SQLException{
        DataSource data=DataSourceUtils.getDataSource(id);
        if(data==null)throw new IllegalArgumentException("数据源不存在");
        Connection c=data.getConnection();c.setReadOnly(false);return c;
    }
    public List<Map<String,Object>> tables(String tenant,String id){
        require(tenant,id);
        try(Connection c=connect(id);ResultSet rs=c.getMetaData().getTables(c.getCatalog(),null,"%",new String[]{"TABLE","VIEW"})){
            var rows=new ArrayList<Map<String,Object>>();
            while(rs.next()&&rows.size()<500)rows.add(Map.of("name",rs.getString("TABLE_NAME"),"type",Objects.toString(rs.getString("TABLE_TYPE"),"TABLE")));
            return rows;
        }catch(SQLException e){throw new IllegalArgumentException("读取表结构失败，请检查连接和元数据权限");}
    }
    public List<Map<String,Object>> columns(String tenant,String id,String table){
        require(tenant,id);identifier(table);
        try(Connection c=connect(id);ResultSet rs=c.getMetaData().getColumns(c.getCatalog(),null,table,"%")){
            var rows=new ArrayList<Map<String,Object>>();
            while(rs.next()&&rows.size()<500)rows.add(Map.of("name",rs.getString("COLUMN_NAME"),"type",rs.getString("TYPE_NAME"),"nullable",rs.getInt("NULLABLE")!=DatabaseMetaData.columnNoNulls,"size",rs.getInt("COLUMN_SIZE")));
            return rows;
        }catch(SQLException e){throw new IllegalArgumentException("读取字段失败，请检查表名和权限");}
    }
    static String identifier(String name){if(name==null||!name.matches("[A-Za-z_][A-Za-z0-9_]{0,62}"))throw new IllegalArgumentException("表名与字段名仅支持 1–63 位英文字母、数字和下划线，首位不能为数字");return name;}
    public static String createSql(String table,List<Map<String,Object>> fields){
        identifier(table);if(fields==null||fields.isEmpty()||fields.size()>100)throw new IllegalArgumentException("请选择 1–100 个字段");
        Set<String> names=new HashSet<>();List<String> cols=new ArrayList<>();
        for(var f:fields){
            String name=identifier(Objects.toString(f.get("name"),""));
            if(!names.add(name.toLowerCase(Locale.ROOT)))throw new IllegalArgumentException("字段名重复");
            String type=Objects.toString(f.get("type"),"VARCHAR").toUpperCase(Locale.ROOT);
            String sql=switch(type){case "VARCHAR"->"varchar(1024)";case "TEXT"->"text";case "NUMBER"->"decimal(30,10)";case "INTEGER"->"bigint";case "BOOLEAN"->"boolean";case "DATETIME"->"timestamp";default->throw new IllegalArgumentException("字段类型不支持");};
            cols.add(name+" "+sql+(Boolean.TRUE.equals(f.get("required"))?" not null":""));
        }
        return "create table "+table+" ("+String.join(", ",cols)+")";
    }
    public Map<String,Object> preview(String tenant,String id,String table,List<Map<String,Object>> fields){
        require(tenant,id);String ddl=createSql(table,fields);
        if(tables(tenant,id).stream().anyMatch(t->table.equalsIgnoreCase(String.valueOf(t.get("name")))))throw new IllegalArgumentException("目标表已存在，不会覆盖，请更换表名");
        String token=UUID.randomUUID().toString().replace("-","");Date expires=new Date(System.currentTimeMillis()+300000);
        jdbc.update("insert into sp_datasource_schema_preview(id,datasource_id,tenant_id,ddl,expires_at,consumed) values(?,?,?,?,?,'0')",token,id,tenant,ddl,expires);
        return Map.of("token",token,"ddl",ddl,"expiresAt",expires,"warning","将使用所选数据源创建一个新表；不会删除或修改已有表");
    }
    public void create(String tenant,String token){
        var previews=jdbc.queryForList("select datasource_id,ddl from sp_datasource_schema_preview where id=? and tenant_id=? and consumed='0' and expires_at>?",token,tenant,new java.util.Date());
        if(previews.isEmpty())throw new IllegalArgumentException("预览已过期或已使用");
        var preview=previews.get(0);String id=String.valueOf(preview.get("datasource_id"));require(tenant,id);
        if(jdbc.update("update sp_datasource_schema_preview set consumed='1' where id=? and tenant_id=? and consumed='0'",token,tenant)!=1)throw new IllegalArgumentException("预览已使用");
        try(Connection c=connect(id);Statement statement=c.createStatement()){
            statement.setQueryTimeout(30);statement.executeUpdate(String.valueOf(preview.get("ddl")));
        }catch(SQLException e){throw new IllegalArgumentException("建表失败；不会重试此令牌，请重新预览并检查目标库权限");}
    }
    @Scheduled(initialDelay=120000,fixedDelay=60000)
    public void checkDue(){
        jdbc.update("delete from sp_datasource_schema_preview where expires_at<?",new Date(System.currentTimeMillis()-86400000));
        for(var rule:jdbc.queryForList("select h.id,h.check_minutes from sp_datasource_health h join sp_datasource d on d.id=h.id where h.automatic='1' and h.next_check<=current_timestamp limit 30")){
            String id=String.valueOf(rule.get("id"));Date next=new Date(System.currentTimeMillis()+Math.max(1,((Number)rule.get("check_minutes")).intValue())*60000L);
            if(jdbc.update("update sp_datasource_health set next_check=? where id=? and next_check<=current_timestamp",next,id)==0)continue;
            long start=System.currentTimeMillis();boolean success=false;
            try(Connection c=connect(id)){success=c.isValid(5);}catch(Exception ignored){}
            usage.record(id,success,System.currentTimeMillis()-start);
        }
    }
}
