package com.crawler.flow.configuration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import com.crawler.flow.core.service.DataSourceExecutionScope;
import com.crawler.flow.security.AuthInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Only the server-side authenticated session can supply tenant identity to draft/import services. */
@Component
public class DataSourceTenantFilter extends OncePerRequestFilter {
    @org.springframework.beans.factory.annotation.Autowired private com.crawler.flow.security.SessionIdentity identities;
    @Override protected boolean shouldNotFilter(HttpServletRequest request){
        return AuthInterceptor.isPublicStaticResource(request.getRequestURI(),request.getMethod());
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
        identities.refresh(request);
        var session=request.getSession(false);String tenant="default";
        if(session!=null&&session.getAttribute(AuthInterceptor.SESSION_USER)!=null){
            Object value=session.getAttribute(AuthInterceptor.SESSION_TENANT);if(value!=null&&!String.valueOf(value).isBlank())tenant=String.valueOf(value);
        }
        try(var scope=DataSourceExecutionScope.request(tenant)){chain.doFilter(request,response);}
    }
}
