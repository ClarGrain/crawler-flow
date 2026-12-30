package org.crawler.flow.core.service;

import com.alibaba.fastjson2.JSON;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 每租户的能力配置，管理员和只读账号的边界不能通过矩阵放宽。 */
@Service
public class WorkspacePolicy {
    public static final List<String> ROLES = List.of("editor","operator","viewer");
    public static final List<String> ACTIONS = List.of("edit","run","schedule","remove","export","source",
            "credential","rule","resolve","quality","ai","platform","trace");
    public static final Set<String> OPERATIONS = Set.of("run","schedule","resolve");
    private final JdbcTemplate db;
    public WorkspacePolicy(JdbcTemplate db) {this.db=db;}

    public static Set<String> maximum(String role) {
        return switch(role) {
            case "admin","editor" -> Set.copyOf(ACTIONS);
            case "operator" -> Set.of("run","schedule","resolve","export","trace");
            case "viewer" -> Set.of("export");
            default -> Set.of();
        };
    }
    public static Set<String> defaults(String role) {
        return "operator".equals(role)?OPERATIONS:"viewer".equals(role)?Set.of():maximum(role);
    }
    public static Set<String> checked(String role, Collection<String> values) {
        if(!ROLES.contains(role) || values==null || !maximum(role).containsAll(values))
            throw new IllegalArgumentException("角色或权限超出可配置范围");
        return new TreeSet<>(values);
    }
    public Set<String> grants(String tenant,String role) {
        if(role==null)return Set.of();
        if(!ROLES.contains(role))return defaults(role);
        List<String> rows=db.queryForList("select grants_json from sp_role_policy where tenant_id=? and role_name=?",
                String.class,tenant,role);
        if(rows.isEmpty())return defaults(role);
        return checked(role,JSON.parseArray(rows.get(0),String.class));
    }
    public List<Map<String,Object>> matrix(String tenant){
        return ROLES.stream().map(role->Map.<String,Object>of("role",role,"allowed",maximum(role),
                "grants",grants(tenant,role),"defaults",defaults(role))).toList();
    }
    @Transactional
    public void update(String tenant,String actor,Map<String,List<String>> roles){
        if(!roles.keySet().equals(Set.copyOf(ROLES)))throw new IllegalArgumentException("请提交所有角色的权限");
        for(String role:ROLES) {
            Set<String> next=checked(role,roles.get(role));
            Set<String> before=grants(tenant,role);
            if(next.equals(before))continue;
            db.update("""
                insert into sp_role_policy(tenant_id,role_name,grants_json,updated_by,updated_at)
                values(?,?,?,?,now()) on duplicate key update grants_json=?,updated_by=?,updated_at=now()
                """,tenant,role,JSON.toJSONString(next),actor,JSON.toJSONString(next),actor);
            change(tenant,actor,"角色权限",role,Map.of("能力",List.of(new TreeSet<>(before),next)));
        }
    }
    public void change(String tenant,String actor,String action,String target,Map<String,?> changes) {
        if(changes.isEmpty())return;
        db.update("""
            insert into sp_change_log(id,tenant_id,actor,action,subject_id,changes,created_at)
            values(?,?,?,?,?,?,current_timestamp(3))
            """,UUID.randomUUID().toString().replace("-",""),tenant,actor,action,target,JSON.toJSONString(changes));
    }
    public List<Map<String,Object>> history(String tenant,String search,int page) {
        String term=search==null?"":search.trim();
        return db.queryForList("""
            select action,actor,subject_id,changes,created_at from sp_change_log
            where tenant_id=? and (locate(?,subject_id)>0 or locate(?,actor)>0 or locate(?,action)>0)
            order by created_at desc,id desc limit 40 offset ?
            """,tenant,term,term,term,Math.min(100000,Math.max(0,page-1))*40);
    }
}
