package com.crawler.flow.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.annotation.PostConstruct;

import org.apache.commons.lang3.StringUtils;
import com.crawler.flow.Grammerable;
import com.crawler.flow.annotation.Comment;
import com.crawler.flow.core.model.CrawlerFlow;
import com.crawler.flow.core.service.FlowVersionService;
import com.crawler.flow.core.service.CrawlerFlowService;
import com.crawler.flow.core.service.WorkspaceService;
import jakarta.servlet.http.HttpServletRequest;
import com.crawler.flow.security.AuthInterceptor;
import com.crawler.flow.executor.FunctionExecutor;
import com.crawler.flow.executor.FunctionExtension;
import com.crawler.flow.executor.ShapeExecutor;
import com.crawler.flow.model.Grammer;
import com.crawler.flow.model.JsonBean;
import com.crawler.flow.model.Shape;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 爬虫Controller
 * @author Administrator
 *
 */
@RestController
@RequestMapping("/crawler")
public class CrawlerFlowController {
	
	@Autowired
	private List<ShapeExecutor> executors;
	
	@Autowired
	private List<FunctionExecutor> functionExecutors;
	
	@Autowired
	private List<FunctionExtension> functionExtensions;
	
	@Autowired
	private List<Grammerable> grammerables;
	
	@Autowired
	private CrawlerFlowService crawlerFlowService;

	@Autowired
	private WorkspaceService workspace;

	@Autowired
	private org.springframework.jdbc.core.JdbcTemplate jdbc;
	
	@Autowired
	private FlowVersionService flowVersionService;
	
	private final List<Grammer> grammers = new ArrayList<Grammer>();
	
	@PostConstruct
	private void init(){
		for (FunctionExecutor executor : functionExecutors) {
			String function = executor.getFunctionPrefix();
			grammers.addAll(Grammer.findGrammers(executor.getClass(),function,function,true));
			Comment comment = executor.getClass().getAnnotation(Comment.class);
			Grammer grammer = new Grammer();
			if(comment!= null){
				grammer.setComment(comment.value());
			}
			grammer.setFunction(function);
			grammers.add(grammer);
		}
		
		for (FunctionExtension extension : functionExtensions) {
			String owner = extension.support().getSimpleName();
			grammers.addAll(Grammer.findGrammers(extension.getClass(),null,owner,true));
		}
		for (Grammerable grammerable : grammerables) {
			grammers.addAll(grammerable.grammers());
		}
	}
	
	/**
	 * 爬虫列表
	 * @param page 页数
	 * @param size 每页显示条数
	 * @return Page<CrawlerFlow> 所有爬虫的列表页
	 */
	@RequestMapping("/list")
	public Page<CrawlerFlow> list(@RequestParam(name = "page",defaultValue = "1")Integer page, @RequestParam(name = "limit",defaultValue = "1")Integer size,
			@RequestParam(name = "keyword", required = false) String keyword, HttpServletRequest req){
		return workspace.list(tenant(req), keyword, req.getParameter("enabled"), req.getParameter("folder"),
				req.getParameter("tag"), "1".equals(req.getParameter("pinned")),
				PageRequest.of(page - 1, size), "1".equals(req.getParameter("favorite"))?currentUser(req):null);
	}
	static String tenant(HttpServletRequest req){
        Object principal=req==null?null:req.getAttribute(com.crawler.flow.core.service.ApiKeyService.REQUEST_TENANT);
        if(principal instanceof String tenant&&!tenant.isBlank())return tenant;
        jakarta.servlet.http.HttpSession session=req==null?null:req.getSession(false);
        Object value=session==null?null:session.getAttribute(AuthInterceptor.SESSION_TENANT);
        return value==null||String.valueOf(value).isBlank()?"default":String.valueOf(value);
    }

	private void guard(String id, HttpServletRequest req){ crawlerFlowService.assertTenant(id, tenant(req)); }
    private void readGuard(String id,HttpServletRequest req){
        if(workspace.archived(tenant(req),id))return;
        guard(id,req);
    }

	/** 复制流程：名称加「副本」，新 id，enabled=0；返回新流程 id */
	@RequestMapping("/copy")
    @org.springframework.transaction.annotation.Transactional
	public String copy(String id, HttpServletRequest req){
		guard(id, req);
		CrawlerFlow copy=crawlerFlowService.copy(id);
        crawlerFlowService.assignTenant(copy.getId(),tenant(req));
        return copy.getId();
	}

	/** 导出流程 JSON：{name, cron, xml} */
	@RequestMapping("/export")
	public Map<String, Object> export(String id,HttpServletRequest req){
        guard(id,req);
		return crawlerFlowService.exportFlow(id);
	}

	/** 导入流程 JSON {name, cron, xml} 创建流程（enabled=0）；返回新流程 id */
	@PostMapping("/import")
    @org.springframework.transaction.annotation.Transactional
	public String importFlow(@RequestBody Map<String, Object> data, HttpServletRequest req){
		if(data == null){
			throw new IllegalArgumentException("导入内容不能为空");
		}
		Object sv = data.get("schemaVersion");
		if(sv != null){
			int version;
			try{ version = Integer.parseInt(String.valueOf(sv).split("\\.")[0]); }catch(Exception e){ version = 1; }
			if(version > 2){
				throw new IllegalArgumentException("schemaVersion=" + version + " 高于当前支持的 2，请升级系统后再导入");
			}
		}
		CrawlerFlow imported = crawlerFlowService.importFlow(
				data.get("name") == null ? null : data.get("name").toString(),
				data.get("cron") == null ? null : data.get("cron").toString(),
				data.get("xml") == null ? null : data.get("xml").toString());
		crawlerFlowService.assignTenant(imported.getId(), tenant(req));
		return imported.getId();
	}
	
	@RequestMapping("/save")
	public String save(CrawlerFlow crawlerFlow, String remark, HttpServletRequest req){
		crawlerFlowService.save(crawlerFlow, remark, currentUser(req), tenant(req));
		return crawlerFlow.getId();
	}
	
	/** 版本列表（版本号/时间/变更说明/操作人，不含 xml） */
	@RequestMapping("/versions")
	public java.util.List<java.util.Map<String,Object>> versions(String id,HttpServletRequest req){
        readGuard(id,req);
		return flowVersionService.list(id);
	}
	/** 查看某版本（含 xml） */
	@RequestMapping("/version")
	public java.util.Map<String,Object> version(String id, int version,HttpServletRequest req){
        readGuard(id,req);
		return flowVersionService.get(id, version);
	}
	/** 两版本 diff 摘要；to=0 表示与当前流程对比 */
	@RequestMapping("/version/diff")
	public java.util.Map<String,Object> versionDiff(String id, int from, @RequestParam(defaultValue="0") int to,HttpServletRequest req){
        readGuard(id,req);
		String xmlFrom=(String)flowVersionService.get(id, from).get("xml");
		String xmlTo=to==0?flowVersionService.currentXml(id):(String)flowVersionService.get(id, to).get("xml");
		java.util.Map<String,Object> d=FlowVersionService.diffSummary(xmlFrom, xmlTo);
		d.put("from", from); d.put("to", to);
		return d;
	}
	/** 一键回滚到某版本（回滚本身记为新版本），返回新版本号 */
	@PostMapping("/version/rollback")
	public java.util.Map<String,Object> versionRollback(String id, int version, HttpServletRequest req){
        guard(id,req);
		int newVersion=flowVersionService.rollback(id, version, currentUser(req));
		return java.util.Map.of("ok", true, "newVersion", newVersion);
	}
	static String currentUser(HttpServletRequest req){
		jakarta.servlet.http.HttpSession s=req==null?null:req.getSession(false);
		Object u=s==null?null:s.getAttribute(AuthInterceptor.SESSION_USER);
		return u==null?"":String.valueOf(u);
	}
	
	@RequestMapping("/get")
	public CrawlerFlow get(String id, HttpServletRequest req){
		guard(id, req);
		return crawlerFlowService.get(id);
	}
	
	@RequestMapping("/other")
    public List<CrawlerFlow> other(String id,HttpServletRequest req){
        String excluded=StringUtils.isBlank(id)?null:id;
        if(excluded!=null)guard(excluded,req);
        return jdbc.query("select id,name from sp_flow where coalesce(tenant_id,'default')=? and (? is null or id<>?) order by name,id",
                (rs,index)->new CrawlerFlow(rs.getString("id"),rs.getString("name")),tenant(req),excluded,excluded);
    }

	@RequestMapping("/remove")
	public void remove(String id, HttpServletRequest req){
		guard(id, req);
		workspace.archive(tenant(req), id, currentUser(req));
	}
	
	@RequestMapping("/start")
	public void start(String id, HttpServletRequest req){
		guard(id, req);
		crawlerFlowService.start(id);
	}
	
	@RequestMapping("/stop")
	public void stop(String id, HttpServletRequest req){
		guard(id, req);
		crawlerFlowService.stop(id);
	}
	
	@RequestMapping("/run")
	public JsonBean<Map<String,Object>> run(String id, HttpServletRequest req){
		guard(id, req);
		return new JsonBean<>(crawlerFlowService.submit(id));
	}
	
	@RequestMapping("/cron")
	public void cron(String id,String cron, HttpServletRequest req){
		guard(id, req);
		crawlerFlowService.resetCornExpression(id, cron);
	}
	
	@RequestMapping("/xml")
	public String xml(String id, HttpServletRequest req){
		guard(id, req);
		return crawlerFlowService.get(id).getXml();
	}
	
	@RequestMapping("/shapes")
	public List<Shape> shapes(){
		return executors.stream().filter(e-> e.shape() !=null).map(executor -> executor.shape()).collect(Collectors.toList());
	}
	@RequestMapping("/grammers")
	public JsonBean<List<Grammer>> grammers(){
		return new JsonBean<>(this.grammers);
	}

	@GetMapping("/recent5TriggerTime")
	public List<String> getRecent5TriggerTime(String cron){
		return crawlerFlowService.getRecentTriggerTime(cron,5);
	}
}
