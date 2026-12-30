package org.crawler.flow.core.executor.shape;
import java.util.*;
import java.net.*;
import java.net.http.*;
import java.io.*;
import java.nio.file.*;
import java.time.Duration;
import org.crawler.flow.ExpressionEngine;
import org.crawler.flow.context.CrawlerContext;
import org.crawler.flow.executor.ShapeExecutor;
import org.crawler.flow.model.*;
import org.crawler.flow.core.http.UrlGuard;
import org.springframework.stereotype.Component;
/** Public HTTP(S), bounded stream, no user-supplied local path. */
@Component
public class AttachmentExecutor implements ShapeExecutor {
 private static final java.util.concurrent.ScheduledExecutorService DEADLINES=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"attachment-deadlines");t.setDaemon(true);return t;});
 private final ExpressionEngine engine;
 public AttachmentExecutor(ExpressionEngine engine){this.engine=engine;}
 public String supportShape(){return "attachment";}
 public boolean isThread(){return false;}
 public Shape shape(){return NativeNodeSupport.shape("attachment","图片与附件下载");}
 public static final int MAX_BYTES=10*1024*1024;
 public static byte[] bounded(InputStream source,CrawlerContext context)throws IOException{
  ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] block=new byte[8192];int n;
  while((n=source.read(block))!=-1){context.checkRunning();context.awaitIfPaused();if(out.size()+n>MAX_BYTES)throw new IOException("附件超过 10 MB");out.write(block,0,n);}
  return out.toByteArray();
 }
 public void execute(CrawlerNode node,CrawlerContext context,Map<String,Object> vars){
        if (context.isTrial()) throw new IllegalArgumentException("安全试跑禁止 附件下载和保存，未执行此节点");
  String url=Objects.toString(engine.execute(node.getStringJsonValue("attachment-url"),vars),"");
  try{
   HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
   byte[] bytes=null;
   for(int i=0;i<=5;i++){
    context.checkRunning();context.incrementRequestCount();UrlGuard.assertPublicUrl(url);
    var response=client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build(),HttpResponse.BodyHandlers.ofInputStream());
    try(InputStream stream=response.body()){
     if(Set.of(301,302,303,307,308).contains(response.statusCode())){
      String next=response.headers().firstValue("Location").orElseThrow(()->new IOException("重定向缺少 Location"));
      url=URI.create(url).resolve(next).toString();continue;
     }
     if(response.statusCode()<200||response.statusCode()>=300)throw new IOException("附件返回 HTTP "+response.statusCode());
     if(response.headers().firstValueAsLong("Content-Length").orElse(0)>MAX_BYTES)throw new IOException("附件超过 10 MB");
     var deadline=DEADLINES.schedule(()->{try{stream.close();}catch(IOException ignored){}},20,java.util.concurrent.TimeUnit.SECONDS);
     try(var hook=context.registerCancellationHook(()->{try{stream.close();}catch(IOException ignored){}})){
      bytes=bounded(stream,context);
     }finally{deadline.cancel(false);}
     break;
    }
   }
   if(bytes==null)throw new IOException("重定向次数过多");
   Path root=Path.of("artifacts","attachments").toAbsolutePath().normalize();Files.createDirectories(root);
   String suffix=Objects.toString(node.getStringJsonValue("attachment-type"),"bin");
   if(suffix.isBlank())suffix="bin";
   if(!Set.of("bin","png","jpg","pdf","csv","xlsx","zip").contains(suffix))throw new IllegalArgumentException("不支持的附件类型");
   Path file=root.resolve(UUID.randomUUID()+"."+suffix);Files.write(file,bytes,StandardOpenOption.CREATE_NEW);
   vars.put(NativeNodeSupport.target(node.getStringJsonValue("attachment-target"),"attachmentResult"),Map.of("path",file.toString(),"bytes",bytes.length,"source",url));
  }catch(InterruptedException e){Thread.currentThread().interrupt();throw new java.util.concurrent.CancellationException("下载取消");}
  catch(IOException e){throw new IllegalStateException("附件下载失败："+e.getMessage(),e);}
 }
}
