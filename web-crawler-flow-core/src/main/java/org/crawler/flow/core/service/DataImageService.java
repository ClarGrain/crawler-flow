package org.crawler.flow.core.service;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.ImageInputStream;
import org.crawler.flow.core.http.UrlGuard;
import org.springframework.stereotype.Service;

/** User-clicked raster preview. No browser-side target request, cookies, scripts or SVG. */
@Service
public class DataImageService {
    public byte[] load(String input){
        String current=input;
        for(int hop=0;hop<=5;hop++){
            UrlGuard.assertPublicUrl(current);
            URI uri=URI.create(current);
            if(uri.getRawUserInfo()!=null)throw new IllegalArgumentException("图片地址不能包含账号信息");
            HttpURLConnection connection=null;
            try{
                connection=(HttpURLConnection)uri.toURL().openConnection(Proxy.NO_PROXY);
                connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(5000);connection.setReadTimeout(8000);
                connection.setRequestProperty("Accept","image/png,image/jpeg,image/gif");
                connection.setRequestProperty("User-Agent","CrawlerFlow-ImagePreview/1.0");
                int status=connection.getResponseCode();
                if(status>=300&&status<400){
                    String target=connection.getHeaderField("Location");if(target==null)throw new IllegalArgumentException("图片重定向缺少地址");
                    current=uri.resolve(target).toString();continue;
                }
                if(status!=200)throw new IllegalArgumentException("图片服务器返回 HTTP "+status);
                String type=Objects.toString(connection.getContentType(),"").split(";")[0].toLowerCase(Locale.ROOT);
                if(!Set.of("image/png","image/jpeg","image/gif").contains(type))throw new IllegalArgumentException("只预览 PNG、JPEG 或 GIF，SVG 和网页内容不会加载");
                if(connection.getContentLengthLong()>3*1024*1024)throw new IllegalArgumentException("图片超过 3MB 限制");
                byte[] body;
                try(InputStream stream=connection.getInputStream()){body=stream.readNBytes(3*1024*1024+1);}
                if(body.length>3*1024*1024)throw new IllegalArgumentException("图片超过 3MB 限制");
                return sanitize(body);
            }catch(IOException e){throw new IllegalArgumentException("图片读取失败，请检查公网地址和响应格式");}
            finally{if(connection!=null)connection.disconnect();}
        }
        throw new IllegalArgumentException("图片重定向次数过多");
    }
    static byte[] sanitize(byte[] body){
        try(ImageInputStream input=ImageIO.createImageInputStream(new ByteArrayInputStream(body))){
            var readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext())throw new IllegalArgumentException("无法识别图片格式");
            var reader=readers.next();
            try{
                reader.setInput(input,true,true);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                if(w<1||h<1||w>4096||h>4096||(long)w*h>8000000)throw new IllegalArgumentException("图片尺寸超过 4096 边长或 800 万像素限制");
                BufferedImage image=reader.read(0);var out=new ByteArrayOutputStream();
                ImageIO.write(image,"png",out);return out.toByteArray();
            }finally{reader.dispose();}
        }catch(IOException e){throw new IllegalArgumentException("无效图片数据");}
    }
}
