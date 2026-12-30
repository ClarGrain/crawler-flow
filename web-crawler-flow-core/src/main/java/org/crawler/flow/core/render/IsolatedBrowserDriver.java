package org.crawler.flow.core.render;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.crawler.flow.core.http.GuardedHttp;
import org.crawler.flow.core.http.UrlGuard;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 可选的 Python Playwright 适配器。仅支持公开页面，不向浏览器传递应用密钥、代理或站点凭据。 */
@Component
public class IsolatedBrowserDriver implements RenderDriver {
    private final String python;
    private final String channel;
    private final Semaphore slots=new Semaphore(2);

    public IsolatedBrowserDriver(@Value("${crawler.render.preview-python:}") String python,
                                 @Value("${crawler.render.preview-channel:chrome}") String channel) {
        this.python=python;
        this.channel=channel;
    }
    public String name(){return "isolated";}
    public boolean available(){
        return !python.isBlank() && Path.of(python).isAbsolute() && Files.isExecutable(Path.of(python));
    }
    static boolean sameOrigin(URI base,URI other){
        return other.isAbsolute() && other.getHost()!=null && other.getRawUserInfo()==null
                && base.getHost().equalsIgnoreCase(other.getHost()) && base.getScheme().equalsIgnoreCase(other.getScheme())
                && base.getPort()==other.getPort();
    }

    @Override public RenderResult render(RenderOptions o) throws Exception {
        UrlGuard.assertPublicUrl(o.url);
        if(!available()||URI.create(o.url).getRawUserInfo()!=null||!o.headers.isEmpty() || o.proxy!=null&&!o.proxy.isBlank())
            throw new IllegalArgumentException("独立预览仅支持已配置浏览器的无凭据公开页面");
        if(!slots.tryAcquire())throw new IllegalStateException("浏览器正在使用，请稍后重试");
        try{return launch(o);}finally{slots.release();}
    }
    private RenderResult launch(RenderOptions opts) throws Exception {
        var document=GuardedHttp.get(opts.url,Map.of("User-Agent","Mozilla/5.0 (compatible; CrawlerFlow/1.0)"),
                Duration.ofSeconds(6),Duration.ofSeconds(18));
        if(document.status()<200||document.status()>=300 || document.body().isBlank() || document.body().length()>3000000)
            throw new IllegalArgumentException("页面不可用或内容超出限制（HTTP "+document.status()+"）");
        UrlGuard.assertPublicUrl(document.finalUrl());
        var home=Files.createTempDirectory("gf-preview-");
        Process process=null;
        try{
            String script=new ClassPathResource("render/sample.py").getContentAsString(StandardCharsets.UTF_8);
            var cmd=new ProcessBuilder(python,"-I","-B","-c",script);
            var env=cmd.environment();
            // 只继承运行依赖的搜索路径，不继承 JVM 中的数据库和登录环境变量。
            String path=env.getOrDefault("PATH","/usr/local/bin:/usr/bin:/bin");
            env.clear();env.put("PATH",path);env.put("HOME",home.toString());env.put("TMPDIR",home.toString());
            env.put("LANG","en_US.UTF-8");
            cmd.directory(home.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
            final Process child=cmd.start();
            process=child;
            CompletableFuture.delayedExecutor(85,TimeUnit.SECONDS).execute(()->terminate(child));
            try(var hook=opts.context==null?null:opts.context.registerCancellationHook(()->terminate(child));
                var input=child.inputReader(StandardCharsets.UTF_8);
                var output=child.outputWriter(StandardCharsets.UTF_8)){
                send(output,Map.of("url",document.finalUrl(),"document",document.body(),"status",document.status(),"channel",channel,"timeout",Math.max(1000,Math.min(opts.waitTimeoutMs,15000)),
                    "selector",Objects.toString(opts.waitForSelector,""),"settle",Math.min(3000,Math.max(0,opts.settleMs)),
                    "scroll",Math.min(10,Math.max(0,opts.scrollTimes))));
                int requests=0,total=0;
                String line;
                while((line=input.readLine())!=null){
                    if(opts.context!=null)opts.context.checkRunning();
                    JSONObject data=JSON.parseObject(line);
                    if(data.containsKey("html"))return new RenderResult(data.getString("html"),document.finalUrl(),data.getIntValue("status"),"playwright",Map.of());
                    if(data.containsKey("error"))throw new IllegalArgumentException("动态页面采样失败，请检查浏览器、网址或等待条件（"+data.getString("error")+"）");
                    String url=data.getString("get");
                    if(url==null || url.length()>4096 || ++requests>60 || total>8000000){
                        send(output,Map.of());continue;
                    }
                    try{
                        URI base=URI.create(document.finalUrl());
                        if(!sameOrigin(base,URI.create(url)))throw new IllegalArgumentException("仅允许同源请求");
                        var result=GuardedHttp.get(url,Map.of("User-Agent","Mozilla/5.0 (compatible; CrawlerFlow/1.0)"),
                                Duration.ofSeconds(4),Duration.ofSeconds(7));
                        if(!sameOrigin(base,URI.create(result.finalUrl()))||result.body()==null||result.body().length()>3000000)
                            throw new IllegalArgumentException("跨域或超出页面上限");
                        total+=result.body().length();
                        String type=result.headers().entrySet().stream().filter(e->"content-type".equalsIgnoreCase(e.getKey()))
                            .flatMap(e->e.getValue().stream()).findFirst().orElse("text/html").split(";")[0];
                        send(output,Map.of("body",result.body(),"status",result.status(),"type",type+"; charset=utf-8"));
                    }catch(IllegalArgumentException|IOException e){send(output,Map.of());}
                }
                throw new IllegalStateException("浏览器取样超时或驱动无法启动，请检查 Playwright 与 Chrome");
            }
        }finally{
            if(process!=null)terminate(process);
            try(var paths=Files.walk(home)){
                paths.sorted(Comparator.reverseOrder()).forEach(item->{try{Files.deleteIfExists(item);}catch(IOException ignored){}});
            }
        }
    }
    private static void send(BufferedWriter out, Map<String,?> message) throws IOException {
        out.write(JSON.toJSONString(message));out.newLine();out.flush();
    }
    private static void terminate(Process process){
        if(!process.isAlive())return;
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroyForcibly();
    }
}
