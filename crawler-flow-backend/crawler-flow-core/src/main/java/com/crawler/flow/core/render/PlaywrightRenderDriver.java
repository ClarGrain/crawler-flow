package com.crawler.flow.core.render;
import java.lang.reflect.*;
import java.util.*;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
/**
 * Playwright 真浏览器驱动（反射调用，不引入编译依赖）。
 * 启用方式：classpath 加入 com.microsoft.playwright:playwright 并安装浏览器，
 * 配置 crawler.render.driver=playwright（或节点 render-driver=playwright）。
 * 未装依赖时 available()=false，RenderService 自动回退 http 并告警，不假装已渲染。
 */
@Component
public class PlaywrightRenderDriver implements RenderDriver {
    public String name(){return "playwright";}
    public boolean available(){
        try{Class.forName("com.microsoft.playwright.Playwright");return true;}
        catch(Throwable e){return false;}
    }
    public RenderResult render(RenderOptions o) throws Exception {
        if(!available()) throw new IllegalStateException("Playwright 未安装：请加入 playwright 依赖并执行 playwright install chromium");
        Class<?> pwCls=Class.forName("com.microsoft.playwright.Playwright");
        Object pw=pwCls.getMethod("create").invoke(null);
        // 取消/超时钩子：关闭 Playwright 驱动与浏览器进程，阻塞的 navigate/wait 立即报错真停
        java.util.concurrent.atomic.AtomicReference<Object> browserRef=new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
        Runnable closeAll=() -> {
            if(!closed.compareAndSet(false,true)) return;
            Object browser=browserRef.get();
            if(browser!=null){ try{browser.getClass().getMethod("close").invoke(browser);}catch(Throwable ignore){} }
            try{pwCls.getMethod("close").invoke(pw);}catch(Throwable ignore){}
        };
        AutoCloseable hook=o.context==null?null:o.context.registerCancellationHook(closeAll);
        try{
            Object chromium=pwCls.getMethod("chromium").invoke(pw);
            Class<?> launchCls=Class.forName("com.microsoft.playwright.BrowserType$LaunchOptions");
            Object launch=launchCls.getDeclaredConstructor().newInstance();
            launchCls.getMethod("setHeadless",Boolean.class).invoke(launch,o.headless);
            if(StringUtils.isNotBlank(o.executablePath))
                launchCls.getMethod("setExecutablePath",java.nio.file.Path.class).invoke(launch,java.nio.file.Path.of(o.executablePath));
            Object browser=chromium.getClass().getMethod("launch",launchCls).invoke(chromium,launch);
            browserRef.set(browser);
            if(o.context!=null) o.context.checkRunning();
            try{
                Object page=browser.getClass().getMethod("newPage").invoke(browser);
                installSsrfRouteGuard(page); // SSRF：浏览器内每请求（含重定向/子资源）逐个校验
                Class<?> pageCls=page.getClass();
                if(StringUtils.isNotBlank(o.userAgent)){
                    // UA 需在 context 层设置；此处尽力而为，失败不阻断
                    try{pageCls.getMethod("setExtraHTTPHeaders",Map.class).invoke(page,Map.of("User-Agent",o.userAgent));}catch(Exception ignore){}
                }
                if(!o.headers.isEmpty()) pageCls.getMethod("setExtraHTTPHeaders",Map.class).invoke(page,o.headers);
                Object resp=pageCls.getMethod("navigate",String.class).invoke(page,o.url);
                int status=200;
                if(resp!=null){try{status=(Integer)resp.getClass().getMethod("status").invoke(resp);}catch(Exception ignore){}}
                if(StringUtils.isNotBlank(o.waitForSelector)){
                    Class<?> waitCls=Class.forName("com.microsoft.playwright.Page$WaitForSelectorOptions");
                    Object wait=waitCls.getDeclaredConstructor().newInstance();
                    waitCls.getMethod("setTimeout",double.class).invoke(wait,(double)o.waitTimeoutMs);
                    pageCls.getMethod("waitForSelector",String.class,waitCls).invoke(page,o.waitForSelector,wait);
                }
                for(int i=0;i<o.scrollTimes;i++){
                    pageCls.getMethod("evaluate",String.class).invoke(page,"window.scrollTo(0, document.body.scrollHeight)");
                    Thread.sleep(600);
                }
                if(o.settleMs>0) Thread.sleep(o.settleMs);
                String html=(String)pageCls.getMethod("content").invoke(page);
                String finalUrl=(String)pageCls.getMethod("url").invoke(page);
                return new RenderResult(html,finalUrl,status,name(),Map.of());
            } finally { closeAll.run(); }
        } finally {
            closeAll.run();
            if(hook!=null){ try{hook.close();}catch(Exception ignore){} }
        }
    }

    /**
     * Playwright route 拦截：page.route 全量拦截 对每个请求（含重定向与子资源）
     * 过 UrlGuard，私网/元数据直接 abort；data:/blob:/about: 等非网络 scheme 放行。
     * handler 接口用动态代理实现（反射驱动无编译依赖）；注册失败 fail-closed 抛错，
     * 不静默无护栏渲染。注：DNS rebinding TOCTOU 仍在（校验与浏览器解析两次），
     * 与 UrlGuard 已知边界一致。
     */
    static void installSsrfRouteGuard(Object page) throws Exception {
        Class<?> handlerCls=Class.forName("com.microsoft.playwright.RouteHandler");
        Object handler=java.lang.reflect.Proxy.newProxyInstance(handlerCls.getClassLoader(),
            new Class<?>[]{handlerCls}, (proxy,method,args)->{
                if(!"handle".equals(method.getName())||args==null||args.length==0) return null;
                Object route=args[0];
                try{
                    Object request=route.getClass().getMethod("request").invoke(route);
                    String reqUrl=(String)request.getClass().getMethod("url").invoke(request);
                    if(reqUrl!=null&&(reqUrl.startsWith("http://")||reqUrl.startsWith("https://"))){
                        com.crawler.flow.core.http.UrlGuard.assertPublicUrl(reqUrl);
                    }
                    route.getClass().getMethod("resume").invoke(route);
                }catch(Throwable blocked){
                    try{route.getClass().getMethod("abort").invoke(route);}catch(Throwable ignore){}
                }
                return null;
            });
        page.getClass().getMethod("route",String.class,handlerCls).invoke(page,"**/*",handler);
    }
}
