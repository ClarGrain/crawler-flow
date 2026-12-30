package org.crawler.flow.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.crawler.flow.core.service.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Refresh trusted identity before tenant scope, HTTP authorization and editor messages. */
@Component
public class SessionIdentity {
    private static final String CHECKED=SessionIdentity.class.getName()+".checked";
    private final UserService users;
    @Value("${crawler.auth.enabled:true}") private boolean enabled=true;
    public SessionIdentity(UserService users){this.users=users;}

    public void refresh(HttpServletRequest request){
        if(!enabled||request.getAttribute(CHECKED)!=null)return;
        refresh(request.getSession(false));
        request.setAttribute(CHECKED,Boolean.TRUE);
    }

    public boolean refresh(HttpSession session){
        if(!enabled)return true;
        if(session==null)return false;
        try{
            Object username=session.getAttribute(AuthInterceptor.SESSION_USER);
            if(username==null)return false;
            var current=users.sessionIdentity(String.valueOf(username),session.getAttribute(AuthInterceptor.SESSION_VERSION));
            if(current==null){session.invalidate();return false;}
            session.setAttribute(AuthInterceptor.SESSION_ROLE,current.get("role"));
            session.setAttribute(AuthInterceptor.SESSION_TENANT,current.get("tenantId"));
            return true;
        }catch(IllegalStateException expired){return false;}
    }
}
