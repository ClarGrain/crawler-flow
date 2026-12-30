package com.crawler.flow.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;

/**
 * Same-origin policy for operations using browser sessions, including legacy mutating GET routes.
 * Modern browsers provide Fetch Metadata; older clients can prove origin via Origin/Referer.
 * Non-browser session clients must set a custom header (which cross-origin forms cannot send).
 */
final class CsrfGuard {
    private CsrfGuard(){}

    static boolean allowed(HttpServletRequest req){
        String site=req.getHeader("Sec-Fetch-Site");
        if(site!=null && !"same-origin".equalsIgnoreCase(site))return false;
        String origin=req.getHeader("Origin"),referer=req.getHeader("Referer");
        if(origin!=null && !sameOrigin(req,origin))return false;
        if(referer!=null && !sameOrigin(req,referer))return false;
        return site!=null||origin!=null||referer!=null||"1".equals(req.getHeader("X-Crawler-CSRF"));
    }

    private static boolean sameOrigin(HttpServletRequest req,String source){
        try{
            URI uri=URI.create(source);
            String scheme=uri.getScheme(),host=uri.getHost();
            if(uri.getRawUserInfo()!=null||host==null||scheme==null
                    || !scheme.equalsIgnoreCase(req.getScheme())
                    || !host.equalsIgnoreCase(req.getServerName()))return false;
            int port=uri.getPort();
            if(port==-1)port="https".equalsIgnoreCase(scheme)?443:80;
            return port==req.getServerPort();
        }catch(IllegalArgumentException bad){return false;}
    }
}
