package org.crawler.flow.controller;
import java.util.*;
import java.time.Duration;
import javax.xml.parsers.DocumentBuilderFactory;
import org.xml.sax.InputSource;
import org.crawler.flow.core.render.*;
import org.crawler.flow.core.service.SelectorTestService;
import org.crawler.flow.core.http.*;
import org.crawler.flow.model.JsonBean;
import org.springframework.web.bind.annotation.*;
/** User-triggered public sample requests without saved credentials. */
@RestController @RequestMapping("/crawler/editor")
public class EditorPreviewController {
 @org.springframework.beans.factory.annotation.Value("${crawler.auth.enabled:true}") private boolean authEnabled;
 private void writable(jakarta.servlet.http.HttpServletRequest req){
  if(authEnabled&&(req.getSession(false)==null||!List.of("admin","editor").contains(Objects.toString(req.getSession(false).getAttribute("GF_ROLE"),""))))throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"需要编辑权限");
 }
 private final RenderService renders;private final SelectorTestService selectors;
 public EditorPreviewController(RenderService renders,SelectorTestService selectors){this.renders=renders;this.selectors=selectors;}
 @PostMapping("/render-preview") public JsonBean<?> render(@RequestBody Map<String,Object> body,jakarta.servlet.http.HttpServletRequest request)throws Exception{
  writable(request);
  String url=Objects.toString(body.get("url"),"");
  if(java.net.URI.create(url).getRawUserInfo()!=null)throw new IllegalArgumentException("预览 URL 不能包含账号密码");
  UrlGuard.assertPublicUrl(url);
  if(!renders.playwrightAvailable())throw new IllegalArgumentException("Playwright 未安装，不能采样 JS 页面。请安装驱动或使用静态样本");
  var opts=new RenderOptions();opts.url=url;opts.driver="playwright";opts.requireDynamic=true;opts.waitTimeoutMs=12000;opts.settleMs=600;
  String selector=Objects.toString(body.get("waitFor"),"").trim();if(selector.length()>256)throw new IllegalArgumentException("等待选择器过长");
  opts.waitForSelector=selector.isBlank()?null:selector;
  var result=renders.render(opts);
  if(!"playwright".equals(result.driver))throw new IllegalStateException("未完成动态采样，无法使用静态结果替代");
  var cleaned=selectors.test(null,result.html,"body","css",1);
  cleaned.put("driver",result.driver);cleaned.put("status",result.statusCode);return new JsonBean<>(cleaned);
 }
 @PostMapping("/preflight") public JsonBean<?> preflight(@RequestBody Map<String,Object> body,jakarta.servlet.http.HttpServletRequest request)throws Exception{
  writable(request);
  String xml=Objects.toString(body.get("xml"),"");if(xml.length()>800000)throw new IllegalArgumentException("流程过大");
  var factory=DocumentBuilderFactory.newInstance();factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
  factory.setFeature("http://xml.org/sax/features/external-general-entities",false);factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
  factory.setXIncludeAware(false);factory.setExpandEntityReferences(false);
  var doc=factory.newDocumentBuilder().parse(new InputSource(new java.io.StringReader(xml)));var props=doc.getElementsByTagName("JsonProperty");
  List<Map<String,Object>> checks=new ArrayList<>();List<Map<String,Object>> expressions=new ArrayList<>();int requests=0;
  for(int i=0;i<props.getLength();i++){
   var p=com.alibaba.fastjson2.JSON.parseObject(props.item(i).getTextContent());
   String nodeId=props.item(i).getParentNode().getAttributes().getNamedItem("id").getNodeValue();
   for(var field:p.entrySet()){
    for(Object item:field.getValue() instanceof java.util.Collection<?> list?list:java.util.Collections.singletonList(field.getValue())){
     if(!(item instanceof String expression)||!expression.contains("$"+"{"))continue;
     try{org.crawler.flow.core.expression.ExpressionTemplate.create(expression);}
     catch(Exception error){expressions.add(Map.of("nodeId",nodeId,"field",field.getKey(),"message","表达式语法错误")); }
    }
   }
   String url=p.getString("url");if(url==null)url=p.getString("render-url");
   if(url==null||url.isBlank())continue;
   var row=new LinkedHashMap<String,Object>();row.put("nodeId",props.item(i).getParentNode().getAttributes().getNamedItem("id").getNodeValue());
   if(url.contains("$"+"{")){row.put("status","NEEDS_VARIABLES");row.put("message","含变量地址请使用上游采样调试");}
   else if(!Boolean.TRUE.equals(body.get("network"))){row.put("status","NOT_REQUESTED");row.put("message","未启用连通检查");}
   else if(requests++>=5){row.put("status","LIMIT");row.put("message","每次最多检查 5 个地址");}
   else try{
    var response=GuardedHttp.send("HEAD",url,Map.of(),null,Duration.ofSeconds(3),Duration.ofSeconds(5));
    describeHeadResponse(row,response.status());
   }
   catch(Exception e){row.put("status","FAILED");row.put("message","连接失败，请查看目标地址和访问限制");}
   checks.add(row);
  }
  return new JsonBean<>(Map.of("checks",checks,"expressions",expressions,"requests",Math.min(5,requests)));
 }
 static void describeHeadResponse(Map<String,Object> row,int status){
  row.put("httpStatus",status);row.put("probeMethod","HEAD");
  if(status==405||status==501){
   row.put("status","METHOD_UNSUPPORTED");
   row.put("message","目标服务有响应，但不支持 HEAD；实际请求未验证");
  }else if(status<400){
   row.put("status","OK");
   row.put("message","HEAD 有响应；未验证实际请求方法或登录凭据");
  }else{
   row.put("status","HTTP_ERROR");
   row.put("message","HEAD 返回 HTTP 错误；实际请求方法或登录凭据未验证");
  }
 }
}
