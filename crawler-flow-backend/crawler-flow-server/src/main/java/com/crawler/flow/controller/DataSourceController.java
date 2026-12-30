package com.crawler.flow.controller;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;

import org.apache.commons.lang3.StringUtils;
import com.crawler.flow.core.model.DataSource;
import com.crawler.flow.core.service.DataSourceService;
import com.crawler.flow.core.utils.DataSourceUtils;
import com.crawler.flow.model.JsonBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/datasource")
public class DataSourceController {

	@Autowired
	private DataSourceService dataSourceService;
    @Autowired private jakarta.servlet.http.HttpServletRequest request;
    @Autowired private com.crawler.flow.core.service.DataSourceGovernanceService governance;
    @org.springframework.beans.factory.annotation.Value("${crawler.auth.enabled:true}") private boolean authEnabled;
    private String tenant(){return CrawlerFlowController.tenant(request);}
    private void require(String id){governance.require(tenant(),id);}
    private void editor(){
        Object role=request==null||request.getSession(false)==null?null:request.getSession(false).getAttribute(com.crawler.flow.security.AuthInterceptor.SESSION_ROLE);
        if(authEnabled&&!java.util.Set.of("admin","editor").contains(String.valueOf(role)))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"需要编辑权限");
    }
    @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<JsonBean<?>> denied(org.springframework.web.server.ResponseStatusException e){return org.springframework.http.ResponseEntity.status(e.getStatusCode()).body(new JsonBean<>(0,e.getReason()));}
	@Autowired
	private com.crawler.flow.core.service.DataSourceUsageService usage;

	@org.springframework.web.bind.annotation.GetMapping("/usage")
	public JsonBean<?> usage(String id,jakarta.servlet.http.HttpServletRequest req){require(id);return new JsonBean<>(usage.describe(id,CrawlerFlowController.tenant(req)));}

	@org.springframework.web.bind.annotation.PostMapping("/test-saved")
	public JsonBean<Void> testSaved(String id){editor();require(id);return test(dataSourceService.get(id));}

	@RequestMapping("/list")
	public Page<DataSource> list(@RequestParam(name = "page",defaultValue = "1")Integer page, @RequestParam(name = "limit",defaultValue = "1")Integer size){
		return dataSourceService.scoped(tenant(),PageRequest.of(Math.max(0,page - 1),Math.max(1,Math.min(200,size)),Sort.by(Direction.DESC,"createDate"))).map(DataSourceService::masked);
	}

	@RequestMapping("/all")
	public List<DataSource> all(){
		return dataSourceService.scopedAll(tenant()).stream().map(DataSourceService::masked).toList();
	}

	@RequestMapping("/save")
	@org.springframework.transaction.annotation.Transactional
    public String save(DataSource dataSource){
        editor();
        boolean created=StringUtils.isBlank(dataSource.getId());
        if(!created){require(dataSource.getId());if(StringUtils.isBlank(dataSource.getPassword()))dataSource.setPassword(dataSourceService.get(dataSource.getId()).getPassword());}
		if(StringUtils.isNotBlank(dataSource.getId())){
			DataSourceUtils.remove(dataSource.getId());
		}
		String id=dataSourceService.save(dataSource).getId();
        if(created)dataSourceService.own(tenant(),id);
        return id;
	}

	@RequestMapping("/get")
	public DataSource get(String id){
		require(id);return DataSourceService.masked(dataSourceService.get(id));
	}

	@RequestMapping("/remove")
	public void remove(String id){
        editor();require(id);
		dataSourceService.remove(id);
		DataSourceUtils.remove(id);
	}

    @org.springframework.web.bind.annotation.GetMapping("/schema/tables")
    public JsonBean<?> tables(String id){editor();return new JsonBean<>(governance.tables(tenant(),id));}
    @org.springframework.web.bind.annotation.GetMapping("/schema/columns")
    public JsonBean<?> columns(String id,String table){editor();return new JsonBean<>(governance.columns(tenant(),id,table));}
    @org.springframework.web.bind.annotation.PostMapping("/schema/preview")
    public JsonBean<?> preview(@org.springframework.web.bind.annotation.RequestBody java.util.Map<String,Object> body){
        editor();
        if(!(body.get("fields") instanceof java.util.List<?> values))throw new IllegalArgumentException("请提供字段映射");
        java.util.List<java.util.Map<String,Object>> fields=new java.util.ArrayList<>();
        for(Object row:values){if(!(row instanceof java.util.Map<?,?> map))throw new IllegalArgumentException("字段映射格式错误");var value=new java.util.LinkedHashMap<String,Object>();map.forEach((k,v)->value.put(String.valueOf(k),v));fields.add(value);}
        return new JsonBean<>(governance.preview(tenant(),String.valueOf(body.get("id")),String.valueOf(body.get("table")),fields));
    }
    @org.springframework.web.bind.annotation.PostMapping("/schema/create")
    public JsonBean<?> create(@org.springframework.web.bind.annotation.RequestBody java.util.Map<String,Object> body){editor();governance.create(tenant(),String.valueOf(body.get("token")));return new JsonBean<>(true);}
    @org.springframework.web.bind.annotation.PostMapping("/health-policy")
    public JsonBean<?> healthPolicy(@org.springframework.web.bind.annotation.RequestBody java.util.Map<String,Object> body){
        editor();int minutes;try{minutes=Integer.parseInt(String.valueOf(body.getOrDefault("minutes",15)));}catch(Exception e){throw new IllegalArgumentException("周期必须是整数");}
        governance.healthPolicy(tenant(),String.valueOf(body.get("id")),Boolean.TRUE.equals(body.get("enabled")),minutes);return new JsonBean<>(true);
    }

	@RequestMapping("/test")
	public JsonBean<Void> test(DataSource dataSource){
        editor();
        if(StringUtils.isNotBlank(dataSource.getId())){
            require(dataSource.getId());
            if(StringUtils.isBlank(dataSource.getPassword()))dataSource.setPassword(dataSourceService.get(dataSource.getId()).getPassword());
        }
		if(StringUtils.isBlank(dataSource.getDriverClassName())){
			return new JsonBean<>(0, "DriverClassName不能为空！");
		}
		if(StringUtils.isBlank(dataSource.getJdbcUrl())){
			return new JsonBean<>(0, "jdbcUrl不能为空！");
		}
		long started=System.currentTimeMillis();
		boolean success=false;
		Connection connection = null;
		try {
			Class.forName(dataSource.getDriverClassName());
			String url = dataSource.getJdbcUrl();
			String username = dataSource.getUsername();
			String password = dataSource.getPassword();
			if(StringUtils.isNotBlank(username)){
				connection = DriverManager.getConnection(url,username,password);
			}else{
				connection = DriverManager.getConnection(url);
			}
			success=true;
			return new JsonBean<>(1, "测试连接成功");
		} catch (ClassNotFoundException e) {
			return new JsonBean<>(0, "找不到驱动包：" + dataSource.getDriverClassName());
		} catch (Exception e){
			return new JsonBean<>(0, "连接失败，"+ e.getMessage());
		} finally{
			usage.record(dataSource.getId(),success,System.currentTimeMillis()-started);
			if(connection != null){
				try {
					connection.close();
				} catch (Exception e) {
				}
			}
		}
	}



}
