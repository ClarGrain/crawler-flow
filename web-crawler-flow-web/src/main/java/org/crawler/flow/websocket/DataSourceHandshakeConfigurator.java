package org.crawler.flow.websocket;

import jakarta.servlet.http.HttpSession;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerEndpointConfig;
import java.net.URI;
import java.util.*;

/** Carries the authenticated servlet session into the endpoint, never identity query parameters. */
public class DataSourceHandshakeConfigurator extends ServerEndpointConfig.Configurator {
    static final String HTTP_SESSION="gf.trusted.http.session";
    @Override public void modifyHandshake(ServerEndpointConfig config,HandshakeRequest request,HandshakeResponse response){
        String origin=header(request.getHeaders(),"Origin"),host=header(request.getHeaders(),"Host");
        if(origin!=null){
            URI value;
            try{value=URI.create(origin);}catch(Exception bad){throw new SecurityException("WebSocket origin 不正确");}
            if(host==null||!host.equalsIgnoreCase(value.getRawAuthority())||!("http".equalsIgnoreCase(value.getScheme())||"https".equalsIgnoreCase(value.getScheme())))
                throw new SecurityException("WebSocket 仅允许同源连接");
        }
        Object session=request.getHttpSession();
        if(session instanceof HttpSession)config.getUserProperties().put(HTTP_SESSION,session);
        else config.getUserProperties().remove(HTTP_SESSION);
    }
    private static String header(Map<String,List<String>> headers,String name){
        for(var entry:headers.entrySet())if(name.equalsIgnoreCase(entry.getKey())&&!entry.getValue().isEmpty())return entry.getValue().get(0);
        return null;
    }
}
